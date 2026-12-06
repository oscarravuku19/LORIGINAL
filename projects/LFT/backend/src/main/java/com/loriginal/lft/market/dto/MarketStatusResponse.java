package com.loriginal.lft.market.dto;

import java.time.Instant;

public record MarketStatusResponse(
        boolean pythonServiceAvailable,
        boolean mt5Connected,
        String mt5StatusMessage,
        int availableInstruments,
        Instant lastSyncedAt,
        Instant checkedAt
) {}
