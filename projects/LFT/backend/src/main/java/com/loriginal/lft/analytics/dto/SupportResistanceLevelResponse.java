package com.loriginal.lft.analytics.dto;

import com.loriginal.lft.analytics.entity.SupportResistanceLevel;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record SupportResistanceLevelResponse(
        UUID id,
        String symbol,
        String timeframe,
        String levelType,
        BigDecimal priceZoneLow,
        BigDecimal priceZoneHigh,
        int touchCount,
        Instant firstSeenAt,
        Instant lastSeenAt,
        boolean active
) {
    public static SupportResistanceLevelResponse from(SupportResistanceLevel l) {
        return new SupportResistanceLevelResponse(
                l.getId(),
                l.getInstrument().getSymbol(),
                l.getTimeframe(),
                l.getLevelType(),
                l.getPriceZoneLow(),
                l.getPriceZoneHigh(),
                l.getTouchCount(),
                l.getFirstSeenAt(),
                l.getLastSeenAt(),
                l.isActive()
        );
    }
}
