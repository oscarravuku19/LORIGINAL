package com.loriginal.lft.market.dto;

/**
 * Result of a candle ingestion request.
 */
public record IngestResult(
        int candlesFetched,
        int candlesValid,
        int candlesPersisted,
        String message
) {}
