package com.loriginal.lft.analytics.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** Request body sent to Python POST /analysis/compute. */
public record PythonAnalysisRequest(
        @JsonProperty("symbol")        String symbol,
        @JsonProperty("timeframe")     String timeframe,
        @JsonProperty("bars")          List<PythonOhlcvBar> bars,
        @JsonProperty("ema_periods")   List<Integer> emaPeriods,
        @JsonProperty("rsi_period")    int rsiPeriod,
        @JsonProperty("atr_period")    int atrPeriod,
        @JsonProperty("adx_period")    int adxPeriod,
        @JsonProperty("swing_lookback") int swingLookback
) {}
