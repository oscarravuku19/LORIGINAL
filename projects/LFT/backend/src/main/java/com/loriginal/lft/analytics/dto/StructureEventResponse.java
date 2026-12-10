package com.loriginal.lft.analytics.dto;

import com.loriginal.lft.analytics.entity.StructureEvent;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record StructureEventResponse(
        UUID id,
        String symbol,
        String timeframe,
        String eventType,
        String direction,
        BigDecimal levelPrice,
        Instant pivotTime,
        Instant confirmationTime,
        Instant breakTime,
        BigDecimal closePrice,
        String description
) {
    public static StructureEventResponse from(StructureEvent event) {
        return new StructureEventResponse(
                event.getId(),
                event.getInstrument().getSymbol(),
                event.getTimeframe(),
                event.getEventType(),
                event.getDirection(),
                event.getLevelPrice(),
                event.getPivotTime(),
                event.getConfirmationTime(),
                event.getBreakTime(),
                event.getClosePrice(),
                event.getDescription()
        );
    }
}