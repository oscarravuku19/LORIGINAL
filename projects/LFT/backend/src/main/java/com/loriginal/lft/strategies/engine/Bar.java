package com.loriginal.lft.strategies.engine;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * One COMPLETED candle as seen by a strategy.
 *
 * @param openTimeUtc   true UTC open time (converted from the broker raw time)
 * @param closeTimeUtc  true UTC close time (open + timeframe duration)
 * @param serverTimeRaw MT5 raw broker server time, kept for traceability
 */
public record Bar(
        Instant openTimeUtc,
        Instant closeTimeUtc,
        long serverTimeRaw,
        BigDecimal open,
        BigDecimal high,
        BigDecimal low,
        BigDecimal close,
        long tickVolume
) {
    public Bar {
        Objects.requireNonNull(openTimeUtc, "openTimeUtc");
        Objects.requireNonNull(closeTimeUtc, "closeTimeUtc");
        Objects.requireNonNull(open, "open");
        Objects.requireNonNull(high, "high");
        Objects.requireNonNull(low, "low");
        Objects.requireNonNull(close, "close");
    }

    public boolean bullish() {
        return close.compareTo(open) > 0;
    }

    public boolean bearish() {
        return close.compareTo(open) < 0;
    }
}
