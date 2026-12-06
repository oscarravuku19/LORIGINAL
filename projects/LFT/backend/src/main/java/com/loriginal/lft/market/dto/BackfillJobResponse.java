package com.loriginal.lft.market.dto;

import com.loriginal.lft.market.entity.BackfillJob;

import java.time.Instant;
import java.util.UUID;

public record BackfillJobResponse(
        UUID id,
        String brokerName,
        String brokerSymbol,
        String canonicalSymbol,
        String timeframe,
        Instant requestedFrom,
        Instant requestedTo,
        int batchSize,
        String status,
        Instant startedAt,
        Instant completedAt,
        Instant cursorTime,
        int totalFetched,
        int totalPersisted,
        int batchesCompleted,
        String errorMessage,
        Instant createdAt
) {
    public static BackfillJobResponse from(BackfillJob j) {
        return new BackfillJobResponse(
                j.getId(),
                j.getBrokerInstrument().getBrokerName(),
                j.getBrokerInstrument().getBrokerSymbol(),
                j.getBrokerInstrument().getInstrument().getSymbol(),
                j.getTimeframe(),
                j.getRequestedFrom(),
                j.getRequestedTo(),
                j.getBatchSize(),
                j.getStatus().name(),
                j.getStartedAt(),
                j.getCompletedAt(),
                j.getCursorTime(),
                j.getTotalFetched(),
                j.getTotalPersisted(),
                j.getBatchesCompleted(),
                j.getErrorMessage(),
                j.getCreatedAt()
        );
    }
}
