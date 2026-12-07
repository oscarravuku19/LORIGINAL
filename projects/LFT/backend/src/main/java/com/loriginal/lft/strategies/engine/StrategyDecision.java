package com.loriginal.lft.strategies.engine;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Explainable outcome of one strategy evaluation for one instrument.
 *
 * <p>A {@link Status#CANDIDATE} is an analysis result only: it is NOT an order, has not been
 * risk-checked, and nothing in LFT executes it. Prices are references derived from the latest
 * completed bar, not executable quotes.</p>
 *
 * @param signalTimeframe timeframe whose completed bar triggered the evaluation (e.g. "H1")
 * @param trend           higher-timeframe trend the strategy derived (UNKNOWN when data is not valid)
 * @param entryReference  close of the latest completed signal bar (null unless CANDIDATE)
 * @param indicators      indicator values used, keyed e.g. "H4.EMA_50"
 * @param candles         latest completed candle per timeframe used
 * @param dataQuality     data-quality verdict per timeframe
 * @param checks          every rule evaluated, in order, with pass/fail and the exact values
 * @param reasons         short summary: why accepted, or every failed rule
 */
public record StrategyDecision(
        String strategyId,
        String strategyVersion,
        String symbol,
        String signalTimeframe,
        Status status,
        Direction direction,
        Trend trend,
        BigDecimal entryReference,
        BigDecimal stopLoss,
        BigDecimal takeProfit,
        BigDecimal riskReward,
        Map<String, BigDecimal> indicators,
        Map<String, CandleRef> candles,
        Map<String, DataQuality> dataQuality,
        List<Check> checks,
        List<String> reasons,
        Instant evaluatedAt
) {
    public StrategyDecision {
        // Insertion order is kept so the explanation reads in evaluation order.
        indicators = Collections.unmodifiableMap(new LinkedHashMap<>(indicators));
        candles = Collections.unmodifiableMap(new LinkedHashMap<>(candles));
        dataQuality = Collections.unmodifiableMap(new LinkedHashMap<>(dataQuality));
        checks = List.copyOf(checks);
        reasons = List.copyOf(reasons);
    }

    public enum Status {
        /** All rules passed: an explainable trade candidate (analysis only). */
        CANDIDATE,
        /** Data was valid but at least one rule failed. */
        NO_TRADE,
        /** Data was unavailable, stale, insufficient or invalid; no rule was evaluated. */
        DATA_NOT_VALID,
        /** The evaluation itself failed unexpectedly (a defect); never treated as a signal. */
        ERROR
    }

    public enum Direction { BUY, SELL, NONE }

    public enum Trend { BULLISH, BEARISH, NEUTRAL, UNKNOWN }

    /** One rule: name, outcome and the values it was decided on. */
    public record Check(String name, boolean passed, String detail) {
    }

    /** Latest completed candle used from one timeframe. */
    public record CandleRef(Instant openTimeUtc, Instant closeTimeUtc, long serverTimeRaw,
                            BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close) {
        public static CandleRef of(Bar b) {
            return new CandleRef(b.openTimeUtc(), b.closeTimeUtc(), b.serverTimeRaw(), b.open(), b.high(), b.low(), b.close());
        }
    }
}
