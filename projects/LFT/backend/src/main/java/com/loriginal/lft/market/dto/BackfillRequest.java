package com.loriginal.lft.market.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;

/**
 * Request body for starting a historical backfill job.
 */
public record BackfillRequest(

        @NotBlank(message = "brokerName is required.")
        String brokerName,

        @NotBlank(message = "brokerSymbol is required.")
        String brokerSymbol,

        @NotBlank(message = "timeframe is required.")
        String timeframe,

        /** Backfill start date (inclusive). */
        @NotNull(message = "from is required.")
        Instant from,

        /** Backfill end date (inclusive). Defaults to now if null. */
        Instant to,

        /**
         * Candles per batch request to the Python service.
         * Defaults to 1000. Max 5000.
         * Keep low on a laptop to avoid memory pressure.
         */
        @Min(value = 100, message = "batchSize must be at least 100.")
        @Max(value = 5000, message = "batchSize cannot exceed 5000.")
        Integer batchSize
) {}
