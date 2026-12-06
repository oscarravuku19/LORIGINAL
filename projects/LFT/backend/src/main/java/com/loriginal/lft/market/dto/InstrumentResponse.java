package com.loriginal.lft.market.dto;

import com.loriginal.lft.market.entity.Instrument;
import com.loriginal.lft.market.entity.InstrumentCategory;

import java.time.Instant;
import java.util.UUID;

public record InstrumentResponse(
        UUID id,
        String symbol,
        String displayName,
        String baseCurrency,
        String quoteCurrency,
        InstrumentCategory category,
        boolean active,
        Instant createdAt
) {
    public static InstrumentResponse from(Instrument i) {
        return new InstrumentResponse(
                i.getId(), i.getSymbol(), i.getDisplayName(),
                i.getBaseCurrency(), i.getQuoteCurrency(),
                i.getCategory(), i.isActive(), i.getCreatedAt());
    }
}
