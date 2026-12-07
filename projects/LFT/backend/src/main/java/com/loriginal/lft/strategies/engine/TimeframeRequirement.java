package com.loriginal.lft.strategies.engine;

/**
 * What a strategy needs from one timeframe.
 *
 * @param timeframe   label, e.g. "H4"
 * @param barsToFetch completed bars to request (indicator warm-up included)
 * @param minBars     fewer completed bars than this is INSUFFICIENT
 * @param indicators  indicators to compute on this timeframe
 */
public record TimeframeRequirement(String timeframe, int barsToFetch, int minBars, IndicatorSpec indicators) {
    public TimeframeRequirement {
        if (minBars < 1 || barsToFetch < minBars) {
            throw new IllegalArgumentException("barsToFetch (" + barsToFetch + ") must be >= minBars (" + minBars + ") >= 1");
        }
    }
}
