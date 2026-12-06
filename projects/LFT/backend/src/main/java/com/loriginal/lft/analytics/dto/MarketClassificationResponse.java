package com.loriginal.lft.analytics.dto;

import com.loriginal.lft.analytics.entity.MarketClassification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record MarketClassificationResponse(
        UUID id,
        String symbol,
        String timeframe,
        Instant candleTime,
        String trendDirection,
        String trendStrength,
        String volatilityRegime,
        BigDecimal adxValue,
        BigDecimal atrValue,
        BigDecimal atrPercent
) {
    public static MarketClassificationResponse from(MarketClassification c) {
        return new MarketClassificationResponse(
                c.getId(),
                c.getInstrument().getSymbol(),
                c.getTimeframe(),
                c.getCandleTime(),
                c.getTrendDirection(),
                c.getTrendStrength(),
                c.getVolatilityRegime(),
                c.getAdxValue(),
                c.getAtrValue(),
                c.getAtrPercent()
        );
    }
}
