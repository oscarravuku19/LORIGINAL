package com.loriginal.lft.market.tick;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Latest tick of one symbol with its quality verdict.
 *
 * @param timeUtc       true UTC time (millisecond precision when Python supplied {@code time_msc}); null when unknown/invalid
 * @param serverTimeRaw raw broker server wall-clock seconds as delivered
 * @param timeMsc       raw broker server wall-clock milliseconds as delivered (null: only second precision known)
 * @param ageMs         now minus {@code timeUtc} in ms (null when {@code timeUtc} is null)
 */
public record TickResponse(
        String symbol,
        BigDecimal bid,
        BigDecimal ask,
        Integer spreadPoints,
        Integer digits,
        Instant timeUtc,
        Long serverTimeRaw,
        Long timeMsc,
        Long ageMs,
        TickStatus status,
        String reason
) {
    static TickResponse unavailable(String symbol, String reason) {
        return new TickResponse(symbol, null, null, null, null, null, null, null, null, TickStatus.UNAVAILABLE, reason);
    }
}
