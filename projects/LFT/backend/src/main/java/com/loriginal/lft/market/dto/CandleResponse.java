package com.loriginal.lft.market.dto;

import com.loriginal.lft.market.entity.Candle;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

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
        Integer spread
) {
    public static CandleResponse from(Candle c) {
        return new CandleResponse(
                c.getId(),
                c.getInstrument().getSymbol(),
                c.getTimeframe(),
                c.getOpenTime(),
                c.getOpenPrice(), c.getHighPrice(),
                c.getLowPrice(), c.getClosePrice(),
                c.getTickVolume(), c.getRealVolume(), c.getSpread());
    }
}
