package com.loriginal.lft.market.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Persisted per-bar historical tick spread aggregate returned by the Python service. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PythonHistoricalSpreadDto(
        String symbol,
        String timeframe,
        @JsonProperty("bar_open_raw") Long barOpenRaw,
        @JsonProperty("first_tick_time_msc") Long firstTickTimeMsc,
        @JsonProperty("first_tick_spread_points") Integer firstTickSpreadPoints,
        @JsonProperty("point_size") String pointSize,
        Integer digits,
        @JsonProperty("tick_count") Long tickCount,
        String source
) {}
