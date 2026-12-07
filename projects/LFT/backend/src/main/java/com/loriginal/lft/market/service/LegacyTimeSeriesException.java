package com.loriginal.lft.market.service;

/**
 * The requested series still holds {@code LEGACY_SERVER_WALL} candles (open_time = broker server
 * wall clock, not UTC). Writing UTC-converted candles into it, or filtering it by UTC times, would
 * mix two timestamp conventions, so the operation is refused until the S5 correction is approved.
 */
public class LegacyTimeSeriesException extends IllegalStateException {

    public LegacyTimeSeriesException(String message) {
        super(message);
    }
}
