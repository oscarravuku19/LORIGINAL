package com.loriginal.lft.analytics.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.List;

/**
 * Request to trigger a market analysis computation for an instrument + timeframe.
 * Java fetches candles from the DB, sends them to Python, and persists results.
 */
public record AnalysisRequest(

        @NotBlank(message = "symbol is required.")
        String symbol,

        @NotBlank(message = "timeframe is required.")
        String timeframe,

        /** Start of candle window. If null, uses most recent {@code limit} candles. */
        Instant from,

        /** End of candle window. Defaults to now. */
        Instant to,

        /** Max candles to analyse. Default 500, max 5000. */
        Integer limit,

        /** EMA periods. Defaults to [20, 50, 200]. */
        List<Integer> emaPeriods,

        /** RSI period. Default 14. */
        Integer rsiPeriod,

        /** ATR period. Default 14. */
        Integer atrPeriod,

        /** ADX period. Default 14. */
        Integer adxPeriod,

        /** Swing detection lookback (candles each side). Default 5. */
        Integer swingLookback
) {}
