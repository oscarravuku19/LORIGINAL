package com.loriginal.lft.analytics.dto;

import com.loriginal.lft.analytics.entity.FairValueGap;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record FairValueGapResponse(
        UUID id,
        String symbol,
        String timeframe,
        String direction,
        BigDecimal lowerPrice,
        BigDecimal upperPrice,
        BigDecimal gapSize,
        Instant firstCandleTime,
        Instant formationTime,
        Instant mitigationTime,
        String status
) {
    public static FairValueGapResponse from(FairValueGap gap) {
        return new FairValueGapResponse(
                gap.getId(),
                gap.getInstrument().getSymbol(),
                gap.getTimeframe(),
                gap.getDirection(),
                gap.getLowerPrice(),
                gap.getUpperPrice(),
                gap.getGapSize(),
                gap.getFirstCandleTime(),
                gap.getFormationTime(),
                gap.getMitigationTime(),
                gap.getStatus()
        );
    }
}
