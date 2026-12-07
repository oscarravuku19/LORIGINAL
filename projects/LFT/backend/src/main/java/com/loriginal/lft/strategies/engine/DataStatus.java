package com.loriginal.lft.strategies.engine;

/**
 * Quality of the market data behind one instrument × timeframe. Only {@link #VALID} data may be
 * evaluated; every other status yields {@code DATA_NOT_VALID} and never a signal.
 */
public enum DataStatus {
    /** Completed bars, consistent timestamps, fresh, enough history, indicators present. */
    VALID,
    /** The market-data or indicator service failed, or returned no bars (e.g. unknown symbol). */
    UNAVAILABLE,
    /** The latest completed bar is older than the timeframe plus the configured grace period. */
    STALE,
    /** Fewer completed bars than required, or a required indicator is missing at the latest bar. */
    INSUFFICIENT,
    /** Timestamp or price data violates the contract (raw time, alignment, order, DST, future, OHLC). */
    INVALID
}
