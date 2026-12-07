package com.loriginal.lft.risk;

import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.risk.api.RiskDecision.RiskCheck;
import com.loriginal.lft.risk.api.TradeIntent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static com.loriginal.lft.risk.RiskMath.fmt;

/**
 * Quote-aware trade preparation: turns a strategy intent (levels computed from a reference price) into the intent
 * the risk engine validates, using the executable quote. Pure; no I/O, no clock.
 *
 * <h2>Rules</h2>
 * <ol>
 *   <li>The quote must be usable: bid and ask positive, ask &gt;= bid, tick size positive, and (when a quote age limit
 *       is given) the quote time known and not older than the limit.</li>
 *   <li>Entry = ask for BUY, bid for SELL.</li>
 *   <li>The structural stop-loss from the strategy is kept; it is only aligned to the tick size AWAY from the entry
 *       (BUY floor, SELL ceiling), which can only widen it. It must lie on the protective side of the live quote.</li>
 *   <li>Entry deviation: |entry - entryReference| must not exceed {@code maxEntryDeviationFractionOfStop} x the live
 *       stop distance (the same definition the risk engine uses). A quote that moved too far is REJECTED; the trade
 *       is not re-anchored to the new price.</li>
 *   <li>Live stop distance |entry - SL| must be positive and not wider than the strategy's {@code maxStopDistance}
 *       (missing = rejected: it cannot be re-validated).</li>
 *   <li>Target multiple k = max(strategy rewardRiskTarget, risk minRewardRisk). TP = entry +/- k x stop distance,
 *       aligned to the tick size AWAY from the entry (BUY ceiling, SELL floor), so rounding can only increase R:R.</li>
 * </ol>
 *
 * <p>The result is checked again, independently, by {@link DefaultRiskEngine}. Nothing is changed after approval.</p>
 */
public final class TradeIntentPreparer {

    public static final String CHECK = "trade-preparation";

    private final RiskParameters p;

    public TradeIntentPreparer(RiskParameters parameters) {
        this.p = parameters;
    }

    /**
     * @param ready           true when {@code intent} may be submitted to the risk engine
     * @param intent          the prepared intent (null when not ready)
     * @param entry           executable entry used (null when the quote is unusable)
     * @param stopDistance    |entry - SL| (null when not computed)
     * @param targetRewardRisk k used for the take-profit (null when not computed)
     * @param rewardRisk      achieved |TP - entry| / stop distance after rounding (null when not computed)
     * @param check           audit record ({@value #CHECK})
     */
    public record Preparation(boolean ready, TradeIntent intent, BigDecimal entry, BigDecimal stopDistance,
                              BigDecimal targetRewardRisk, BigDecimal rewardRisk, RiskCheck check) {
    }

    /** Prepare without a quote-age limit (backtest: the quote is the simulated next-bar price). */
    public Preparation prepare(TradeIntent raw, SymbolSpec spec) {
        return prepare(raw, spec, null, null, null);
    }

    /**
     * @param quoteTimeUtc time of the quote (null = unknown)
     * @param now          evaluation time; with {@code maxQuoteAge} enables the quote-age rule
     * @param maxQuoteAge  maximum quote age; null = rule not applied
     */
    public Preparation prepare(TradeIntent raw, SymbolSpec spec, Instant quoteTimeUtc, Instant now, Duration maxQuoteAge) {
        List<String> problems = new ArrayList<>();
        if (raw == null) {
            return rejected(null, null, null, null, null, List.of("no trade intent"));
        }
        boolean buy = raw.side() == TradeIntent.Side.BUY;
        if (raw.stopLoss() == null || raw.stopLoss().signum() <= 0) problems.add("stop-loss missing or not positive (" + fmt(raw.stopLoss()) + ")");
        if (raw.entryReference() == null || raw.entryReference().signum() <= 0) {
            problems.add("entry reference missing or not positive (" + fmt(raw.entryReference()) + ")");
        }
        if (spec == null) {
            problems.add("no instrument spec/quote for " + raw.symbol());
        } else {
            if (spec.tradeTickSize() == null || spec.tradeTickSize().signum() <= 0) {
                problems.add("trade_tick_size missing or not positive (" + fmt(spec.tradeTickSize()) + ")");
            }
            if (spec.bid() == null || spec.bid().signum() <= 0 || spec.ask() == null || spec.ask().signum() <= 0) {
                problems.add("quote missing or not positive (bid=" + fmt(spec.bid()) + " ask=" + fmt(spec.ask()) + ")");
            } else if (spec.ask().compareTo(spec.bid()) < 0) {
                problems.add("crossed quote (bid=" + fmt(spec.bid()) + " ask=" + fmt(spec.ask()) + ")");
            }
        }
        if (maxQuoteAge != null && now != null) {
            if (quoteTimeUtc == null) {
                problems.add("quote time unknown (cannot prove the quote is current)");
            } else if (quoteTimeUtc.isBefore(now.minus(maxQuoteAge))) {
                problems.add("quote is stale: " + quoteTimeUtc + " is older than " + maxQuoteAge.toSeconds() + " s before " + now);
            } else if (quoteTimeUtc.isAfter(now.plus(maxQuoteAge))) {
                problems.add("quote time " + quoteTimeUtc + " is in the future relative to " + now + " (clock or conversion problem)");
            }
        }
        if (!problems.isEmpty()) {
            return rejected(raw, null, null, null, null, problems);
        }

        BigDecimal tick = spec.tradeTickSize();
        BigDecimal entry = buy ? spec.ask() : spec.bid();
        BigDecimal sl = align(raw.stopLoss(), tick, buy ? RoundingMode.FLOOR : RoundingMode.CEILING);
        boolean sideOk = buy ? sl.compareTo(spec.bid()) < 0 && sl.compareTo(entry) < 0
                             : sl.compareTo(spec.ask()) > 0 && sl.compareTo(entry) > 0;
        if (!sideOk) {
            return rejected(raw, entry, null, null, null, List.of((buy ? "BUY" : "SELL") + " stop-loss " + fmt(sl)
                    + " is not on the protective side of the live quote bid=" + fmt(spec.bid()) + " ask=" + fmt(spec.ask())));
        }
        BigDecimal dist = entry.subtract(sl).abs();

        BigDecimal dev = entry.subtract(raw.entryReference()).abs();
        BigDecimal maxDev = dist.multiply(p.maxEntryDeviationFractionOfStop());
        String devText = "|entry " + fmt(entry) + " - reference " + fmt(raw.entryReference()) + "|=" + fmt(dev) + " max " + fmt(maxDev)
                + " (" + fmt(p.maxEntryDeviationFractionOfStop()) + " x stop distance " + fmt(dist) + ")";
        if (dev.compareTo(maxDev) > 0) {
            problems.add("entry deviation: quote moved too far from the signal, " + devText + "; not re-anchored");
        }
        if (raw.maxStopDistance() == null || raw.maxStopDistance().signum() <= 0) {
            problems.add("maximum stop distance not supplied by the strategy (" + fmt(raw.maxStopDistance())
                    + "); the stop cannot be re-validated against the live entry");
        } else if (dist.compareTo(raw.maxStopDistance()) > 0) {
            problems.add("live stop distance " + fmt(dist) + " exceeds the strategy maximum " + fmt(raw.maxStopDistance()));
        }
        if (!problems.isEmpty()) {
            return rejected(raw, entry, dist, null, null, problems);
        }

        BigDecimal strategyRr = raw.rewardRiskTarget() != null && raw.rewardRiskTarget().signum() > 0 ? raw.rewardRiskTarget() : null;
        BigDecimal k = strategyRr == null ? p.minRewardRisk() : strategyRr.max(p.minRewardRisk());
        BigDecimal rawTp = buy ? entry.add(dist.multiply(k)) : entry.subtract(dist.multiply(k));
        BigDecimal tp = align(rawTp, tick, buy ? RoundingMode.CEILING : RoundingMode.FLOOR);
        if (tp.signum() <= 0) {
            return rejected(raw, entry, dist, k, null, List.of("take-profit " + fmt(tp) + " is not a positive price"));
        }
        BigDecimal reward = tp.subtract(entry).abs();
        if (reward.compareTo(p.minRewardRisk().multiply(dist)) < 0) {
            // cannot happen with away-from-entry rounding; kept as an explicit invariant
            return rejected(raw, entry, dist, k, null, List.of("rounded take-profit " + fmt(tp) + " gives R:R below the minimum "
                    + fmt(p.minRewardRisk())));
        }
        BigDecimal rr = reward.divide(dist, 4, RoundingMode.DOWN);
        TradeIntent prepared = raw.withLevels(sl, tp);
        String detail = raw.side() + " entry " + fmt(entry) + (buy ? " (ask)" : " (bid)") + ", structural SL " + fmt(raw.stopLoss())
                + (sl.compareTo(raw.stopLoss()) != 0 ? " aligned to " + fmt(sl) : "") + ", stop distance " + fmt(dist)
                + " (max " + fmt(raw.maxStopDistance()) + "), k=max(strategy " + fmt(strategyRr) + ", min " + fmt(p.minRewardRisk())
                + ")=" + fmt(k) + ", TP " + fmt(tp) + " (strategy reference TP " + fmt(raw.takeProfit()) + "), R:R " + fmt(rr)
                + "; " + devText;
        return new Preparation(true, prepared, entry, dist, k, rr, new RiskCheck(CHECK, true, detail));
    }

    private static Preparation rejected(TradeIntent raw, BigDecimal entry, BigDecimal dist, BigDecimal k, BigDecimal rr,
                                        List<String> problems) {
        String sym = raw == null ? "" : raw.symbol() + " " + raw.side() + ": ";
        return new Preparation(false, null, entry, dist, k, rr, new RiskCheck(CHECK, false, sym + String.join("; ", problems)));
    }

    /** Align {@code price} to a multiple of {@code tick} using {@code mode}. */
    static BigDecimal align(BigDecimal price, BigDecimal tick, RoundingMode mode) {
        return price.divide(tick, 0, mode).multiply(tick);
    }
}
