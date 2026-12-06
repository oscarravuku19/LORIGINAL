package com.loriginal.lft.analytics.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;

public record PythonMarketClassification(
        @JsonProperty("open_time")         Instant openTime,
        @JsonProperty("trend_direction")   String trendDirection,   // BULLISH, BEARISH, SIDEWAYS
        @JsonProperty("trend_strength")    String trendStrength,    // STRONG, MODERATE, WEAK
        @JsonProperty("volatility_regime") String volatilityRegime, // HIGH, MEDIUM, LOW
        @JsonProperty("adx_value")         BigDecimal adxValue,
        @JsonProperty("atr_value")         BigDecimal atrValue,
        @JsonProperty("atr_percent")       BigDecimal atrPercent
) {}
