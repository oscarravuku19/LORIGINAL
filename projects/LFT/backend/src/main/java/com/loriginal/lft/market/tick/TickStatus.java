package com.loriginal.lft.market.tick;

/** Quality of the latest tick of one symbol. */
public enum TickStatus {
    /** Valid and no older than the configured maximum age. */
    FRESH,
    /** Valid but older than the maximum age (market closed or feed stopped). */
    STALE,
    /** The Python/MT5 service could not deliver a tick (outage, HTTP error, unknown symbol). */
    UNAVAILABLE,
    /** A tick was delivered but violates the contract or is implausible (never used for trading). */
    INVALID
}
