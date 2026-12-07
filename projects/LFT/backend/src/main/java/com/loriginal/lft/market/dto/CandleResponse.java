package com.loriginal.lft.market.dto;

import com.loriginal.lft.market.entity.Candle;
import com.loriginal.lft.market.entity.TimeStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Stored candle as returned by the Java API.
 *
 * <p>S4 adds {@code serverTimeRaw} and {@code timeStatus} at the end (additive; existing fields
 * unchanged). {@code openTime} is true UTC only when {@code timeStatus} is {@code UTC_CONVERTED};
 * for {@code LEGACY_SERVER_WALL} it is the broker server wall clock labelled UTC.</p>
 */
public record CandleResponse(
        UUID id,
        String symbol,
        String timeframe,
        Instant openTime,
        BigDecimal open,
        BigDecimal high,
        BigDecimal low,
        BigDecimal close,
        long tickVolume,
        Long realVolume,
        Integer spread,
        Long serverTimeRaw,
        TimeStatus timeStatus
) {
    public static CandleResponse from(Candle c) {
        return new CandleResponse(
                c.getId(),
                c.getInstrument().getSymbol(),
                c.getTimeframe(),
                c.getOpenTime(),
                c.getOpenPrice(), c.getHighPrice(),
                c.getLowPrice(), c.getClosePrice(),
                c.getTickVolume(), c.getRealVolume(), c.getSpread(),
                c.getServerTimeRaw(), c.getTimeStatus());
    }
}
