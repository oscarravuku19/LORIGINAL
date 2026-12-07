package com.loriginal.lft.market.entity;

/**
 * Timestamp convention of a stored candle (column {@code market.candles.time_status}, V9).
 *
 * <ul>
 *   <li>{@link #LEGACY_SERVER_WALL}: written before S4. {@code open_time} is the MT5 broker server
 *       wall clock stored as if it were UTC. It is NOT true UTC. Corrected only by S5.</li>
 *   <li>{@link #UTC_CONVERTED}: written by S4. {@code open_time} is true UTC, converted from
 *       {@code server_time_raw} with the rule in {@code tz_rule_id}.</li>
 * </ul>
 *
 * <p>A series (broker instrument × timeframe) must never contain both: ingestion refuses to write
 * converted rows into a series that still holds legacy rows.</p>
 */
public enum TimeStatus {
    LEGACY_SERVER_WALL,
    UTC_CONVERTED
}
