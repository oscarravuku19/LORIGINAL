package com.loriginal.lft.strategies.engine;

import java.time.Instant;
import java.util.List;

/**
 * Data-quality verdict for one instrument × timeframe.
 *
 * @param completedBars     number of completed bars delivered to the strategy
 * @param excludedCurrent   bars dropped because they were MT5's current / not yet closed bar
 * @param lastOpenUtc       open time of the latest completed bar (null if none)
 * @param lastCloseUtc      close time of the latest completed bar (null if none)
 * @param checkedAt         "now" used for the freshness check
 * @param reasons           human-readable explanation; empty only when VALID
 */
public record DataQuality(
        DataStatus status,
        int completedBars,
        int excludedCurrent,
        Instant lastOpenUtc,
        Instant lastCloseUtc,
        Instant checkedAt,
        List<String> reasons
) {
    public DataQuality {
        reasons = List.copyOf(reasons);
    }

    public boolean valid() {
        return status == DataStatus.VALID;
    }

    public static DataQuality of(DataStatus status, Instant checkedAt, String reason) {
        return new DataQuality(status, 0, 0, null, null, checkedAt, List.of(reason));
    }
}
