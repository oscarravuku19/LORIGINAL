package com.loriginal.lft.risk;

import com.loriginal.lft.broker.BrokerAccount;
import com.loriginal.lft.broker.BrokerPosition;
import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.risk.api.RiskContext;
import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.RiskDecision.RiskCheck;
import com.loriginal.lft.risk.api.RiskEngine;
import com.loriginal.lft.risk.api.TradeIntent;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.loriginal.lft.risk.RiskMath.fmt;

/**
 * Pure risk engine: no I/O, no clock (time comes from {@link RiskContext#now()}), deterministic.
 *
 * <p>Checks run in this order; every evaluable check is recorded with the numbers it was decided on, so a
 * REJECTED decision lists all failures, not just the first. A check whose inputs are unusable (for example
 * the spec is incomplete) is not run, and the check that found the problem is already failed.</p>
 *
 * <ol>
 *   <li>kill-switch</li><li>account</li><li>instrument-spec</li><li>symbol-trade-mode</li>
 *   <li>stops-present</li><li>stops-side</li><li>stops-level</li><li>entry-deviation</li>
 *   <li>reward-risk</li><li>spread</li><li>session</li><li>position-sizing</li>
 *   <li>open-position-stops</li><li>position-count</li><li>instrument-count</li>
 *   <li>aggregate-open-risk</li><li>currency-exposure</li><li>daily-loss</li>
 *   <li>floating-drawdown</li><li>peak-drawdown</li>
 * </ol>
 *
 * <p>Conventions: entry = live ask (BUY) or bid (SELL). The intent is expected to be PREPARED by
 * {@link TradeIntentPreparer} (take-profit derived from that entry); this engine re-validates it independently and
 * never adjusts it. Open-position risk is measured from the position open price to its stop.</p>
 *
 * <p>Sizing: risk budget = equity x riskPerTradePercent / 100; loss per lot = stop distance / tick_size x
 * tick_value_loss (the {@code trade_tick_value} fallback only when it validates, see
 * {@link RiskMath#tickValueFallbackProblem}); volume = floor(budget / loss per lot / step) x step, capped at
 * volume_max, then reduced until its rounded-up risk is within the budget. If even volume_min exceeds the budget
 * the trade is rejected; the volume is never rounded up.</p>
 *
 * <p>Currency exposure is direction-aware (see {@link CurrencyExposure}). Unknown inputs are explicit
 * ({@link RiskValue}): a check whose input is UNKNOWN / UNAVAILABLE / INVALID fails with "cannot evaluate", it never
 * uses zero in its place.</p>
 */
@Component
public class DefaultRiskEngine implements RiskEngine {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final RiskParameters p;

    public DefaultRiskEngine(RiskParameters parameters) {
        this.p = parameters;
    }

    public RiskParameters parameters() {
        return p;
    }

    @Override
    public RiskDecision evaluate(TradeIntent intent, RiskContext ctx) {
        return new Run(intent, ctx).execute();
    }

    private final class Run {
        private final TradeIntent in;
        private final RiskContext ctx;
        private final List<RiskCheck> checks = new ArrayList<>();
        private final boolean buy;

        private BrokerAccount acct;
        private SymbolSpec spec;
        private boolean accountOk;
        private boolean specOk;
        private BigDecimal entry;
        private BigDecimal stopDistance;
        private BigDecimal rewardRisk;
        private BigDecimal volume;
        private BigDecimal riskAmount;
        private BigDecimal riskPercent;

        Run(TradeIntent in, RiskContext ctx) {
            this.in = in;
            this.ctx = ctx;
            this.buy = in.side() == TradeIntent.Side.BUY;
        }

        RiskDecision execute() {
            acct = ctx.account();
            spec = ctx.specs().get(in.symbol());

            killSwitch();
            accountOk = account();
            specOk = instrumentSpec();
            if (specOk) {
                tradeMode();
                entry = buy ? spec.ask() : spec.bid();
            }
            boolean present = stopsPresent();
            boolean side = present && specOk && stopsSide();
            boolean geometry = side && stopsLevelAndGeometry();
            if (geometry) {
                entryDeviation();
                rewardRiskCheck();
                spread();
            }
            session();
            if (geometry && accountOk) {
                sizing();
            }
            openPositionChecks();
            drawdownChecks();

            boolean approved = checks.stream().allMatch(RiskCheck::passed);
            List<String> reasons = new ArrayList<>();
            if (approved) {
                reasons.add("All " + checks.size() + " risk checks passed.");
            } else {
                checks.stream().filter(c -> !c.passed()).forEach(c -> reasons.add(c.name() + ": " + c.detail()));
            }
            return new RiskDecision(
                    approved ? RiskDecision.Outcome.APPROVED : RiskDecision.Outcome.REJECTED,
                    in.symbol(), in.side(), volume, riskAmount, riskPercent, rewardRisk,
                    acct != null ? acct.currency() : null,
                    checks, reasons, p.asMap(), ctx.now(), entry, in.stopLoss(), in.takeProfit());
        }

        private boolean add(String name, boolean passed, String detail) {
            checks.add(new RiskCheck(name, passed, detail));
            return passed;
        }

        // 1
        private void killSwitch() {
            add("kill-switch", !ctx.killSwitchEngaged(),
                    ctx.killSwitchEngaged() ? "kill switch is engaged" : "kill switch released");
        }

        // 2
        private boolean account() {
            List<String> problems = new ArrayList<>();
            if (acct == null) {
                return add("account", false, "no broker account state");
            }
            if (p.requireDemoAccount() && !"DEMO".equalsIgnoreCase(acct.tradeMode())) {
                problems.add("trade_mode=" + acct.tradeMode() + " (DEMO required)");
            }
            if (!acct.tradeAllowed()) {
                problems.add("trade_allowed=false");
            }
            if (RiskMath.blank(acct.currency())) {
                problems.add("account currency missing");
            } else if (!p.allowedAccountCurrencies().isEmpty()
                    && !p.allowedAccountCurrencies().contains(acct.currency().trim().toUpperCase())) {
                problems.add("currency " + acct.currency() + " not in " + p.allowedAccountCurrencies());
            }
            if (acct.equity() == null || acct.equity().signum() <= 0) {
                problems.add("equity missing or not positive (" + acct.equity() + ")");
            }
            if (problems.isEmpty()) {
                return add("account", true, "login=" + acct.login() + " mode=" + acct.tradeMode() + " currency="
                        + acct.currency() + " equity=" + fmt(acct.equity()) + " balance=" + fmt(acct.balance()));
            }
            return add("account", false, String.join("; ", problems));
        }

        // 3
        private boolean instrumentSpec() {
            if (spec == null) {
                return add("instrument-spec", false, "no spec for " + in.symbol());
            }
            List<String> problems = new ArrayList<>();
            if (spec.digits() == null || spec.digits() < 0) {
                problems.add("digits missing");
            }
            if (spec.point() == null || spec.point().signum() <= 0) {
                problems.add("point missing or not positive");
            }
            String risk = RiskMath.riskSpecProblem(spec);
            if (risk != null) {
                problems.add(risk);
            } else {
                String fallback = RiskMath.tickValueFallbackProblem(spec, acct == null ? null : acct.currency());
                if (fallback != null) {
                    problems.add(fallback);
                }
            }
            if (spec.volumeMin() == null || spec.volumeMin().signum() <= 0) {
                problems.add("volume_min missing or not positive");
            }
            if (spec.volumeMax() == null || spec.volumeMax().signum() <= 0
                    || (spec.volumeMin() != null && spec.volumeMax().compareTo(spec.volumeMin()) < 0)) {
                problems.add("volume_max missing, not positive or below volume_min");
            }
            if (spec.volumeStep() == null || spec.volumeStep().signum() <= 0) {
                problems.add("volume_step missing or not positive");
            }
            if (spec.bid() == null || spec.bid().signum() <= 0 || spec.ask() == null || spec.ask().signum() <= 0) {
                problems.add("bid/ask missing or not positive (" + spec.bid() + "/" + spec.ask() + ")");
            } else if (spec.ask().compareTo(spec.bid()) < 0) {
                problems.add("crossed quote bid=" + fmt(spec.bid()) + " ask=" + fmt(spec.ask()));
            }
            if (spec.stopsLevel() == null || spec.stopsLevel() < 0) {
                problems.add("stops_level missing");
            }
            if (!problems.isEmpty()) {
                return add("instrument-spec", false, in.symbol() + ": " + String.join("; ", problems));
            }
            String fallback = RiskMath.usesTickValueFallback(spec)
                    ? " (trade_tick_value_loss absent: used the validated trade_tick_value)" : "";
            return add("instrument-spec", true, in.symbol() + ": tick_size=" + fmt(spec.tradeTickSize())
                    + " tick_value_loss=" + fmt(RiskMath.tickValueLoss(spec)) + fallback + " volume=" + fmt(spec.volumeMin())
                    + ".." + fmt(spec.volumeMax()) + " step=" + fmt(spec.volumeStep()) + " bid=" + fmt(spec.bid())
                    + " ask=" + fmt(spec.ask()) + " stops_level=" + spec.stopsLevel());
        }

        // 4
        private void tradeMode() {
            String m = spec.tradeMode() == null ? "" : spec.tradeMode().toUpperCase();
            boolean ok = "FULL".equals(m) || (buy && "LONGONLY".equals(m)) || (!buy && "SHORTONLY".equals(m));
            add("symbol-trade-mode", ok, "trade_mode=" + spec.tradeMode() + " side=" + in.side());
        }

        // 5
        private boolean stopsPresent() {
            BigDecimal sl = in.stopLoss();
            BigDecimal tp = in.takeProfit();
            boolean ok = sl != null && sl.signum() > 0 && tp != null && tp.signum() > 0;
            return add("stops-present", ok, "stopLoss=" + fmt(sl) + " takeProfit=" + fmt(tp)
                    + (ok ? "" : " (both are mandatory and must be positive)"));
        }

        // 6
        private boolean stopsSide() {
            BigDecimal sl = in.stopLoss();
            BigDecimal tp = in.takeProfit();
            boolean ok = buy
                    ? sl.compareTo(spec.bid()) < 0 && tp.compareTo(spec.ask()) > 0
                    : sl.compareTo(spec.ask()) > 0 && tp.compareTo(spec.bid()) < 0;
            return add("stops-side", ok, buy
                    ? "BUY needs SL < bid and TP > ask: SL=" + fmt(sl) + " bid=" + fmt(spec.bid())
                            + " TP=" + fmt(tp) + " ask=" + fmt(spec.ask())
                    : "SELL needs SL > ask and TP < bid: SL=" + fmt(sl) + " ask=" + fmt(spec.ask())
                            + " TP=" + fmt(tp) + " bid=" + fmt(spec.bid()));
        }

        // 7: also derives the geometry (stop distance) used by the later checks
        private boolean stopsLevelAndGeometry() {
            BigDecimal sl = in.stopLoss();
            BigDecimal tp = in.takeProfit();
            BigDecimal min = spec.point().multiply(BigDecimal.valueOf(spec.stopsLevel()));
            BigDecimal slDist = buy ? spec.bid().subtract(sl) : sl.subtract(spec.ask());
            BigDecimal tpDist = buy ? tp.subtract(spec.ask()) : spec.bid().subtract(tp);
            boolean ok = slDist.compareTo(min) >= 0 && tpDist.compareTo(min) >= 0;
            add("stops-level", ok, "stops_level=" + spec.stopsLevel() + " points (" + fmt(min) + "): SL distance="
                    + fmt(slDist) + " TP distance=" + fmt(tpDist));
            stopDistance = entry.subtract(sl).abs();
            return stopDistance.signum() > 0;
        }

        // 8
        private void entryDeviation() {
            BigDecimal ref = in.entryReference();
            if (ref == null || ref.signum() <= 0) {
                add("entry-deviation", false, "entryReference missing (" + fmt(ref) + ")");
                return;
            }
            BigDecimal dev = entry.subtract(ref).abs();
            BigDecimal max = stopDistance.multiply(p.maxEntryDeviationFractionOfStop());
            add("entry-deviation", dev.compareTo(max) <= 0, "|live entry " + fmt(entry) + " - reference " + fmt(ref)
                    + "|=" + fmt(dev) + " max=" + fmt(max) + " (" + fmt(p.maxEntryDeviationFractionOfStop())
                    + " x stop distance " + fmt(stopDistance) + ")");
        }

        // 9
        private void rewardRiskCheck() {
            BigDecimal reward = in.takeProfit().subtract(entry).abs();
            rewardRisk = reward.divide(stopDistance, 4, RoundingMode.DOWN);
            boolean ok = reward.compareTo(p.minRewardRisk().multiply(stopDistance)) >= 0;
            add("reward-risk", ok, "reward=" + fmt(reward) + " risk=" + fmt(stopDistance) + " R:R=" + fmt(rewardRisk)
                    + " min=" + fmt(p.minRewardRisk()) + " (entry " + fmt(entry) + ")");
        }

        // 10
        private void spread() {
            BigDecimal spread = spec.ask().subtract(spec.bid());
            BigDecimal max = stopDistance.multiply(p.maxSpreadFractionOfStop());
            add("spread", spread.compareTo(max) <= 0, "spread=" + fmt(spread) + " max=" + fmt(max) + " ("
                    + fmt(p.maxSpreadFractionOfStop()) + " x stop distance " + fmt(stopDistance) + ")");
        }

        // 11
        private void session() {
            ZonedDateTime t = ctx.now().atZone(ZoneOffset.UTC);
            LocalTime time = t.toLocalTime();
            List<String> hits = new ArrayList<>();
            for (String w : p.blockedSessionsUtc()) {
                if (RiskParameters.parseWindow(w).contains(time)) {
                    hits.add("session " + w);
                }
            }
            if (p.weekendBlockEnabled() && inWeekend(t)) {
                hits.add("weekend (Fri 21:00 - Sun 22:00 UTC)");
            }
            add("session", hits.isEmpty(), "now=" + ctx.now() + (hits.isEmpty() ? " not in a blocked window"
                    : " blocked by " + String.join(", ", hits)));
        }

        private boolean inWeekend(ZonedDateTime t) {
            DayOfWeek d = t.getDayOfWeek();
            LocalTime tm = t.toLocalTime();
            return switch (d) {
                case FRIDAY -> !tm.isBefore(LocalTime.of(21, 0));
                case SATURDAY -> true;
                case SUNDAY -> tm.isBefore(LocalTime.of(22, 0));
                default -> false;
            };
        }

        // 12
        private void sizing() {
            BigDecimal equity = acct.equity();
            BigDecimal targetRisk = equity.multiply(p.riskPerTradePercent()).movePointLeft(2);
            BigDecimal step = spec.volumeStep();
            BigDecimal perLot = RiskMath.moneyPerLot(stopDistance, spec);
            BigDecimal denominator = stopDistance.multiply(RiskMath.tickValueLoss(spec)).multiply(step);
            BigDecimal steps = targetRisk.multiply(spec.tradeTickSize()).divide(denominator, 0, RoundingMode.DOWN);
            BigDecimal vol = steps.multiply(step);
            BigDecimal cap = spec.volumeMax().divide(step, 0, RoundingMode.DOWN).multiply(step);
            boolean capped = vol.compareTo(cap) > 0;
            if (capped) {
                vol = cap;
            }
            // perLot is rounded UP; never let the rounded risk exceed the budget
            while (vol.signum() > 0 && perLot.multiply(vol).setScale(4, RoundingMode.UP).compareTo(targetRisk) > 0) {
                vol = vol.subtract(step);
            }
            BigDecimal minLotRisk = perLot.multiply(spec.volumeMin()).setScale(4, RoundingMode.UP);
            String head = "equity=" + fmt(equity) + " risk%=" + fmt(p.riskPerTradePercent()) + " targetRisk=" + fmt(targetRisk)
                    + " stopDistance=" + fmt(stopDistance) + " riskPerLot=" + fmt(perLot)
                    + " rawLots=" + fmt(targetRisk.divide(perLot, 8, RoundingMode.DOWN)) + " step=" + fmt(step);
            if (minLotRisk.compareTo(targetRisk) > 0) {
                add("position-sizing", false, head + " -> minimum lot " + fmt(spec.volumeMin()) + " would risk " + fmt(minLotRisk)
                        + " > risk budget " + fmt(targetRisk) + " (not rounded up)");
                return;
            }
            if (vol.compareTo(spec.volumeMin()) < 0 || vol.signum() <= 0) {
                add("position-sizing", false, head + " -> volume " + fmt(vol) + " below volume_min "
                        + fmt(spec.volumeMin()) + " (not rounded up)");
                return;
            }
            volume = vol;
            riskAmount = perLot.multiply(vol).setScale(4, RoundingMode.UP);
            riskPercent = riskAmount.multiply(HUNDRED).divide(equity, 4, RoundingMode.HALF_UP);
            add("position-sizing", true, head + " -> volume=" + fmt(vol) + (capped ? " (capped at volume_max "
                    + fmt(spec.volumeMax()) + ")" : " (rounded down)") + " risk=" + fmt(riskAmount) + " "
                    + acct.currency() + " (" + fmt(riskPercent) + "% of equity)");
        }

        // 13-19
        private void openPositionChecks() {
            List<BrokerPosition> open = ctx.openPositions();

            List<BrokerPosition> noSl = open.stream().filter(x -> !x.hasStopLoss()).toList();
            add("open-position-stops", noSl.isEmpty(), noSl.isEmpty()
                    ? open.size() + " open positions, all have a stop loss"
                    : "open positions without stop loss (unbounded risk): " + noSl.stream()
                            .map(x -> x.symbol() + "#" + x.ticket()).collect(Collectors.joining(", ")));

            add("position-count", open.size() < p.maxOpenPositions(),
                    "open=" + open.size() + " max=" + p.maxOpenPositions());

            long sameSymbol = open.stream().filter(x -> in.symbol().equals(x.symbol())).count();
            add("instrument-count", sameSymbol < p.maxPositionsPerInstrument(),
                    in.symbol() + " open=" + sameSymbol + " max=" + p.maxPositionsPerInstrument());

            // Open risk and currency legs of existing positions (account currency).
            BigDecimal existing = BigDecimal.ZERO;
            List<String> unvalued = new ArrayList<>();
            List<String> unexposed = new ArrayList<>();
            List<CurrencyExposure.Leg> existingLegs = new ArrayList<>();
            for (BrokerPosition pos : open) {
                SymbolSpec ps = pos.symbol() == null ? null : ctx.specs().get(pos.symbol());
                String ref = pos.symbol() + "#" + pos.ticket();
                BigDecimal r = RiskMath.positionOpenRisk(pos, ps);
                if (r == null) {
                    unvalued.add(ref);
                    continue;
                }
                existing = existing.add(r);
                BigDecimal price = pos.priceCurrent() != null && pos.priceCurrent().signum() > 0 ? pos.priceCurrent() : pos.priceOpen();
                try {
                    existingLegs.addAll(CurrencyExposure.legs(ref, "BUY".equalsIgnoreCase(pos.type()), pos.volume(), price, r, ps));
                } catch (CurrencyExposure.UnvaluableException e) {
                    unexposed.add(e.getMessage());
                }
            }
            RiskValue newRisk = riskAmount != null ? RiskValue.of(riskAmount)
                    : RiskValue.unknown("new trade not sized; see the failed checks before position-sizing");
            RiskValue equity = acct == null || acct.equity() == null ? RiskValue.unavailable("equity not provided")
                    : acct.equity().signum() <= 0 ? RiskValue.invalid("equity " + fmt(acct.equity()) + " not positive")
                    : RiskValue.of(acct.equity());

            if (!unvalued.isEmpty()) {
                add("aggregate-open-risk", false, "cannot evaluate: open risk UNKNOWN for " + unvalued + " (no stop or unusable spec)");
            } else if (!equity.usable()) {
                add("aggregate-open-risk", false, "cannot evaluate: equity " + equity);
            } else {
                BigDecimal max = equity.amount().multiply(p.maxAggregateOpenRiskPercent()).movePointLeft(2);
                String limits = " max=" + fmt(max) + " (" + fmt(p.maxAggregateOpenRiskPercent()) + "% of equity " + fmt(equity.amount()) + ")";
                if (!newRisk.usable()) {
                    add("aggregate-open-risk", false, "cannot evaluate: new-trade risk " + newRisk + "; existing=" + fmt(existing) + limits);
                } else {
                    BigDecimal total = existing.add(newRisk.amount());
                    add("aggregate-open-risk", total.compareTo(max) <= 0, "existing=" + fmt(existing) + " new=" + newRisk
                            + " total=" + fmt(total) + limits);
                }
            }

            currencyExposure(existingLegs, unvalued, unexposed, newRisk, equity);
            dailyLoss(open, newRisk);
        }

        private void currencyExposure(List<CurrencyExposure.Leg> existingLegs, List<String> unvalued, List<String> unexposed,
                                      RiskValue newRisk, RiskValue equity) {
            String name = "currency-exposure";
            if (!specOk) {
                add(name, false, "cannot evaluate: instrument spec for " + in.symbol() + " unusable (see instrument-spec)");
                return;
            }
            if (!unvalued.isEmpty() || !unexposed.isEmpty()) {
                List<String> why = new ArrayList<>();
                if (!unvalued.isEmpty()) why.add("open risk UNKNOWN for " + unvalued);
                why.addAll(unexposed);
                add(name, false, "cannot evaluate: " + String.join("; ", why));
                return;
            }
            if (!equity.usable()) {
                add(name, false, "cannot evaluate: equity " + equity);
                return;
            }
            if (!newRisk.usable() || volume == null || entry == null) {
                add(name, false, "cannot evaluate: new-trade risk " + newRisk + " / volume " + fmt(volume));
                return;
            }
            List<CurrencyExposure.Leg> newLegs;
            try {
                newLegs = CurrencyExposure.legs("new " + in.symbol(), buy, volume, entry, newRisk.amount(), spec);
            } catch (CurrencyExposure.UnvaluableException e) {
                add(name, false, "cannot evaluate: " + e.getMessage());
                return;
            }
            BigDecimal max = equity.amount().multiply(p.maxCurrencyOpenRiskPercent()).movePointLeft(2);
            CurrencyExposure.Result r = CurrencyExposure.evaluate(existingLegs, newLegs, max);
            add(name, r.passed(), r.detail() + " max same-direction risk per currency=" + fmt(max) + " ("
                    + fmt(p.maxCurrencyOpenRiskPercent()) + "% of equity); notional in " + acct.currency());
        }

        private void dailyLoss(List<BrokerPosition> open, RiskValue newRisk) {
            List<String> missing = new ArrayList<>();
            BigDecimal dsb = ctx.dayStartBalance();
            if (dsb == null) missing.add("day-start balance UNAVAILABLE");
            else if (dsb.signum() <= 0) missing.add("day-start balance INVALID (" + fmt(dsb) + ")");
            if (ctx.realizedPnlToday() == null) missing.add("realized P/L today UNAVAILABLE");
            BigDecimal floating = BigDecimal.ZERO;
            for (BrokerPosition pos : open) {
                String ref = pos.symbol() + "#" + pos.ticket();
                if (pos.profit() == null) missing.add("floating P/L UNAVAILABLE for " + ref);
                if (pos.swap() == null) missing.add("swap UNAVAILABLE for " + ref);
                if (pos.profit() != null && pos.swap() != null) floating = floating.add(pos.profit()).add(pos.swap());
            }
            if (!missing.isEmpty()) {
                add("daily-loss", false, "cannot evaluate: " + String.join("; ", missing));
                return;
            }
            BigDecimal net = ctx.realizedPnlToday().add(floating);
            BigDecimal loss = net.signum() < 0 ? net.negate() : BigDecimal.ZERO;
            BigDecimal limit = dsb.multiply(p.dailyLossLimitPercent()).movePointLeft(2);
            String base = "realized (incl. commission/swap/fees)=" + fmt(ctx.realizedPnlToday()) + " floating (profit+swap)="
                    + fmt(floating) + " loss=" + fmt(loss);
            String lim = " limit=" + fmt(limit) + " (" + fmt(p.dailyLossLimitPercent()) + "% of UTC day-start balance " + fmt(dsb) + ")";
            if (!newRisk.usable()) {
                add("daily-loss", false, "cannot evaluate the new trade: new-trade risk " + newRisk + "; " + base + lim
                        + (loss.compareTo(limit) >= 0 ? " (limit already reached)" : ""));
                return;
            }
            boolean ok = loss.compareTo(limit) < 0 && loss.add(newRisk.amount()).compareTo(limit) <= 0;
            add("daily-loss", ok, base + " + new risk " + newRisk + " = " + fmt(loss.add(newRisk.amount())) + lim);
        }

        // 20-21
        private void drawdownChecks() {
            if (acct == null || acct.equity() == null || acct.balance() == null || acct.balance().signum() <= 0) {
                add("floating-drawdown", false, "balance/equity unavailable");
            } else {
                BigDecimal dd = acct.balance().subtract(acct.equity());
                BigDecimal pct = dd.multiply(HUNDRED).divide(acct.balance(), 4, RoundingMode.HALF_UP);
                boolean ok = dd.multiply(HUNDRED).compareTo(p.maxFloatingDrawdownPercent().multiply(acct.balance())) <= 0;
                add("floating-drawdown", ok, "balance=" + fmt(acct.balance()) + " equity=" + fmt(acct.equity())
                        + " drawdown=" + fmt(pct) + "% max=" + fmt(p.maxFloatingDrawdownPercent()) + "%");
            }
            BigDecimal peak = ctx.peakEquity();
            if (peak == null) {
                add("peak-drawdown", true, "peak equity unknown: not evaluated");
            } else if (acct == null || acct.equity() == null || peak.signum() <= 0) {
                add("peak-drawdown", false, "peak/equity unusable (" + fmt(peak) + ")");
            } else {
                BigDecimal dd = peak.subtract(acct.equity());
                BigDecimal pct = dd.multiply(HUNDRED).divide(peak, 4, RoundingMode.HALF_UP);
                boolean ok = dd.multiply(HUNDRED).compareTo(p.maxPeakDrawdownPercent().multiply(peak)) <= 0;
                add("peak-drawdown", ok, "peak=" + fmt(peak) + " equity=" + fmt(acct.equity()) + " drawdown=" + fmt(pct)
                        + "% max=" + fmt(p.maxPeakDrawdownPercent()) + "%");
            }
        }
    }
}
