package com.loriginal.lft.analytics.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;

/** Single OHLCV bar sent to Python for analysis. */
public record PythonOhlcvBar(
        @JsonProperty("open_time") Instant openTime,
        @JsonProperty("open")      BigDecimal open,
        @JsonProperty("high")      BigDecimal high,
        @JsonProperty("low")       BigDecimal low,
        @JsonProperty("close")     BigDecimal close,
        @JsonProperty("tick_volume") long tickVolume
) {}
