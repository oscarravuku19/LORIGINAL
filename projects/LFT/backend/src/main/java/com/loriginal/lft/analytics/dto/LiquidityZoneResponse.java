package com.loriginal.lft.analytics.dto;

import com.loriginal.lft.analytics.entity.LiquidityZone;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record LiquidityZoneResponse(
        UUID id, String symbol, String timeframe, String zoneType,
        BigDecimal levelPrice, BigDecimal zoneLow, BigDecimal zoneHigh,
        BigDecimal tolerance, int touchCount, Instant firstSeenAt, Instant lastSeenAt
) {
    public static LiquidityZoneResponse from(LiquidityZone zone) {
        return new LiquidityZoneResponse(
                zone.getId(), zone.getInstrument().getSymbol(), zone.getTimeframe(),
                zone.getZoneType(), zone.getLevelPrice(), zone.getZoneLow(), zone.getZoneHigh(),
                zone.getTolerance(), zone.getTouchCount(), zone.getFirstSeenAt(), zone.getLastSeenAt());
    }
}
