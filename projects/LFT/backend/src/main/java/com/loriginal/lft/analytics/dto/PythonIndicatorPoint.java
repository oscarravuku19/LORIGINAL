package com.loriginal.lft.analytics.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;

public record PythonIndicatorPoint(
        @JsonProperty("open_time") Instant openTime,
        @JsonProperty("indicator") String indicator,
        @JsonProperty("period")    int period,
        @JsonProperty("value")     BigDecimal value
) {}
