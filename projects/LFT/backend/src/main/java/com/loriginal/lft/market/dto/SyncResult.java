package com.loriginal.lft.market.dto;

public record SyncResult(
        int instrumentsDiscovered,
        int brokerMappingsCreated,
        int brokerMappingsUpdated,
        String message
) {}
