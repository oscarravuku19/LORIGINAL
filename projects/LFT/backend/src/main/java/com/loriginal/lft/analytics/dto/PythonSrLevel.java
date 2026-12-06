package com.loriginal.lft.analytics.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;

public record PythonSrLevel(
        @JsonProperty("level_type")      String levelType,       // SUPPORT or RESISTANCE
        @JsonProperty("price_zone_low")  BigDecimal priceZoneLow,
        @JsonProperty("price_zone_high") BigDecimal priceZoneHigh,
        @JsonProperty("touch_count")     int touchCount,
        @JsonProperty("first_seen_at")   Instant firstSeenAt,
        @JsonProperty("last_seen_at")    Instant lastSeenAt
) {}
