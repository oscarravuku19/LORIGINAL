package com.loriginal.lft.market.dto;

import jakarta.validation.constraints.NotBlank;

public record SyncRequest(
        /** Broker name to sync. Required. */
        @NotBlank(message = "brokerName is required.")
        String brokerName
) {}
