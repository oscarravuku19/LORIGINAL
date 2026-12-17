package com.loriginal.lft.analytics.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;

public record PythonLiquidityZone(
        @JsonProperty("zone_type") String zoneType,
        @JsonProperty("level_price") BigDecimal levelPrice,
        @JsonProperty("zone_low") BigDecimal zoneLow,
        @JsonProperty("zone_high") BigDecimal zoneHigh,
        @JsonProperty("tolerance") BigDecimal tolerance,
        @JsonProperty("touch_count") int touchCount,
        @JsonProperty("first_seen_at") Instant firstSeenAt,
        @JsonProperty("last_seen_at") Instant lastSeenAt
) {}
