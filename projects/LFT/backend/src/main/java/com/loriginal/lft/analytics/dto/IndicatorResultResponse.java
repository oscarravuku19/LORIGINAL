package com.loriginal.lft.analytics.dto;

import com.loriginal.lft.analytics.entity.IndicatorResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record IndicatorResultResponse(
        UUID id,
        String symbol,
        String timeframe,
        Instant candleTime,
        String indicatorName,
        int indicatorPeriod,
        BigDecimal value
) {
    public static IndicatorResultResponse from(IndicatorResult r) {
        return new IndicatorResultResponse(
                r.getId(),
                r.getInstrument().getSymbol(),
                r.getTimeframe(),
                r.getCandleTime(),
                r.getIndicatorName(),
                r.getIndicatorPeriod(),
                r.getValue()
        );
    }
}
