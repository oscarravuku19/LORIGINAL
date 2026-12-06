package com.loriginal.lft.analytics.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;

public record PythonSwingPoint(
        @JsonProperty("open_time")   Instant openTime,
        @JsonProperty("swing_type")  String swingType,   // HIGH or LOW
        @JsonProperty("price")       BigDecimal price,
        @JsonProperty("lookback")    int lookback,
        @JsonProperty("confirmed")   boolean confirmed
) {}
