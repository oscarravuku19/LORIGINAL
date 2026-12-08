package com.loriginal.lft.analytics.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;

public record PythonFairValueGap(
        @JsonProperty("direction") String direction,
        @JsonProperty("lower_price") BigDecimal lowerPrice,
        @JsonProperty("upper_price") BigDecimal upperPrice,
        @JsonProperty("gap_size") BigDecimal gapSize,
        @JsonProperty("first_candle_time") Instant firstCandleTime,
        @JsonProperty("formation_time") Instant formationTime,
        @JsonProperty("mitigation_time") Instant mitigationTime,
        @JsonProperty("status") String status
) {}
