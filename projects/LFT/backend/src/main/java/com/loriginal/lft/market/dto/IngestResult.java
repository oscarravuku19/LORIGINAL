package com.loriginal.lft.market.dto;

/**
 * Result of a candle ingestion request.
 *
 * <p>The first three fields and {@code message} keep their pre-S4 meaning. S4 adds:</p>
 * <ul>
 *   <li>{@code duplicates}: bars already stored with identical values (not rewritten).</li>
 *   <li>{@code conflicts}: bars already stored with DIFFERENT values. Never overwritten; logged as errors.</li>
 *   <li>{@code skippedCurrentBar}: MT5's current (possibly forming) bar, or bars whose completion could
 *       not be confirmed. Not persisted; picked up by a later ingestion once complete.</li>
 *   <li>{@code rejected}: bars that failed validation.</li>
 * </ul>
 */
public record IngestResult(
        int candlesFetched,
        int candlesValid,
        int candlesPersisted,
        String message,
        int duplicates,
        int conflicts,
        int skippedCurrentBar,
        int rejected
) {
    /** Result when nothing was fetched or processed. */
    public static IngestResult empty(String message) {
        return new IngestResult(0, 0, 0, message, 0, 0, 0, 0);
    }
}
