package com.loriginal.lft.analytics.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;

public record PythonStructureEvent(
        @JsonProperty("event_type") String eventType,
        @JsonProperty("direction") String direction,
        @JsonProperty("level_price") BigDecimal levelPrice,
        @JsonProperty("pivot_time") Instant pivotTime,
        @JsonProperty("confirmation_time") Instant confirmationTime,
        @JsonProperty("break_time") Instant breakTime,
        @JsonProperty("close_price") BigDecimal closePrice,
        @JsonProperty("description") String description
) {}