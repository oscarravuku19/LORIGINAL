package com.loriginal.lft.analytics.dto;

import com.loriginal.lft.analytics.entity.SwingPoint;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record SwingPointResponse(
        UUID id,
        String symbol,
        String timeframe,
        Instant candleTime,
        String swingType,
        BigDecimal price,
        int lookback,
        boolean confirmed
) {
    public static SwingPointResponse from(SwingPoint s) {
        return new SwingPointResponse(
                s.getId(),
                s.getInstrument().getSymbol(),
                s.getTimeframe(),
                s.getCandleTime(),
                s.getSwingType(),
                s.getPrice(),
                s.getLookback(),
                s.isConfirmed()
        );
    }
}
