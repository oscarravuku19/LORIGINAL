package com.loriginal.lft.market.service;

/**
 * The Python market-data service failed, was unreachable, or returned data that violates the
 * S2 timestamp contract. Ingestion stops and nothing from the failed request is persisted.
 */
public class MarketDataException extends RuntimeException {

    public MarketDataException(String message) {
        super(message);
    }

    public MarketDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
