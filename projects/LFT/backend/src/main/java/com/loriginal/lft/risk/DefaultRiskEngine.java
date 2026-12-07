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
 * <p>Conventions: entry = live ask (BUY) or bid (SELL). Open-position risk is measured from the position open
 * price to its stop. Currency exposure adds a trade's risk to both currency legs of the pair regardless of
 * direction (a deliberately conservative simplification).</p>
 */
@Component
public class DefaultRiskEngine implements RiskEngine {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final RiskParameters p;

    public DefaultRiskEngine(RiskParameters parameters) {
        this.p = parameters;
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
                    checks, reasons, p.asMap(), ctx.now());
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
                    ? " (trade_tick_value_loss absent: used trade_tick_value)" : "";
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
            String head = "equity=" + fmt(equity) + " risk%=" + fmt(p.riskPerTradePercent()) + " targetRisk=" + fmt(targetRisk)
                    + " stopDistance=" + fmt(stopDistance) + " riskPerLot=" + fmt(perLot)
                    + " rawLots=" + fmt(targetRisk.divide(perLot, 8, RoundingMode.DOWN)) + " step=" + fmt(step);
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

            // Open risk of existing positions, per currency.
            BigDecimal existing = BigDecimal.ZERO;
            Map<String, BigDecimal> perCurrency = new LinkedHashMap<>();
            List<String> unvalued = new ArrayList<>();
            for (BrokerPosition pos : open) {
                SymbolSpec ps = pos.symbol() == null ? null : ctx.specs().get(pos.symbol());
                BigDecimal r = RiskMath.positionOpenRisk(pos, ps);
                if (r == null) {
                    unvalued.add(pos.symbol() + "#" + pos.ticket());
                    continue;
                }
                existing = existing.add(r);
                perCurrency.merge(ps.currencyBase().toUpperCase(), r, BigDecimal::add);
                perCurrency.merge(ps.currencyProfit().toUpperCase(), r, BigDecimal::add);
            }
            BigDecimal newRisk = riskAmount == null ? BigDecimal.ZERO : riskAmount;
            String newNote = riskAmount == null ? " (new trade not sized: counted as 0)" : "";
            BigDecimal equity = acct != null && acct.equity() != null && acct.equity().signum() > 0 ? acct.equity() : null;

            if (!unvalued.isEmpty()) {
                add("aggregate-open-risk", false, "cannot value open risk (no stop or unusable spec): " + unvalued);
            } else if (equity == null) {
                add("aggregate-open-risk", false, "equity unavailable");
            } else {
                BigDecimal total = existing.add(newRisk);
                BigDecimal max = equity.multiply(p.maxAggregateOpenRiskPercent()).movePointLeft(2);
                add("aggregate-open-risk", total.compareTo(max) <= 0, "existing=" + fmt(existing) + " new=" + fmt(newRisk)
                        + newNote + " total=" + fmt(total) + " max=" + fmt(max) + " (" + fmt(p.maxAggregateOpenRiskPercent())
                        + "% of equity " + fmt(equity) + ")");
            }

            if (specOk && unvalued.isEmpty() && equity != null) {
                BigDecimal max = equity.multiply(p.maxCurrencyOpenRiskPercent()).movePointLeft(2);
                List<String> legs = new ArrayList<>(List.of(spec.currencyBase().toUpperCase(), spec.currencyProfit().toUpperCase()));
                boolean ok = true;
                StringBuilder sb = new StringBuilder();
                for (String c : legs.stream().distinct().toList()) {
                    BigDecimal total = perCurrency.getOrDefault(c, BigDecimal.ZERO).add(newRisk);
                    ok &= total.compareTo(max) <= 0;
                    sb.append(c).append(": existing=").append(fmt(perCurrency.getOrDefault(c, BigDecimal.ZERO)))
                            .append(" +new=").append(fmt(newRisk)).append(" total=").append(fmt(total)).append("; ");
                }
                add("currency-exposure", ok, sb + "max per currency=" + fmt(max) + " (" + fmt(p.maxCurrencyOpenRiskPercent())
                        + "% of equity)" + newNote);
            }

            dailyLoss(open, newRisk, newNote);
        }

        private void dailyLoss(List<BrokerPosition> open, BigDecimal newRisk, String newNote) {
            if (ctx.dayStartBalance() == null || ctx.dayStartBalance().signum() <= 0 || ctx.realizedPnlToday() == null) {
                add("daily-loss", false, "dayStartBalance/realizedPnlToday unavailable (" + fmt(ctx.dayStartBalance())
                        + "/" + fmt(ctx.realizedPnlToday()) + ")");
                return;
            }
            BigDecimal floating = BigDecimal.ZERO;
            for (BrokerPosition pos : open) {
                if (pos.profit() == null) {
                    add("daily-loss", false, "floating P/L unavailable for " + pos.symbol() + "#" + pos.ticket());
                    return;
                }
                floating = floating.add(pos.profit()).add(pos.swap() == null ? BigDecimal.ZERO : pos.swap());
            }
            BigDecimal net = ctx.realizedPnlToday().add(floating);
            BigDecimal loss = net.signum() < 0 ? net.negate() : BigDecimal.ZERO;
            BigDecimal limit = ctx.dayStartBalance().multiply(p.dailyLossLimitPercent()).movePointLeft(2);
            boolean ok = loss.compareTo(limit) < 0 && loss.add(newRisk).compareTo(limit) <= 0;
            add("daily-loss", ok, "realized=" + fmt(ctx.realizedPnlToday()) + " floating=" + fmt(floating) + " loss="
                    + fmt(loss) + " + new risk " + fmt(newRisk) + newNote + " = " + fmt(loss.add(newRisk)) + " limit="
                    + fmt(limit) + " (" + fmt(p.dailyLossLimitPercent()) + "% of day-start balance "
                    + fmt(ctx.dayStartBalance()) + ")");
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
