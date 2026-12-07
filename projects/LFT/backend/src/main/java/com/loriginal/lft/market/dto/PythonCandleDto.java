package com.loriginal.lft.market.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Candle as returned by the Python market-data service (S2 contract).
 *
 * <p>The Python service serialises field names in snake_case
 * (e.g. {@code open_time}, {@code tick_volume}). Every field that
 * differs from its Java camelCase name must carry {@code @JsonProperty}.</p>
 *
 * <ul>
 *   <li>{@code server_time_raw}: MT5 bar time, raw broker server wall-clock seconds. Authoritative.</li>
 *   <li>{@code open_time}: LEGACY encoding of the same wall clock with a "Z". <b>Not UTC.</b>
 *       Only used to cross-check {@code server_time_raw}; never stored as a UTC time.</li>
 *   <li>{@code time_basis}: must be {@value #TIME_BASIS_SERVER_WALL}.</li>
 *   <li>{@code is_current_bar}: true for MT5's current (possibly forming) bar; null if unknown.</li>
 * </ul>
 *
 * <p>{@code ignoreUnknown} keeps this DTO independent of the HTTP client's Jackson defaults.</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PythonCandleDto(
        @JsonProperty("open_time")  Instant openTime,
        @JsonProperty("open")       BigDecimal open,
        @JsonProperty("high")       BigDecimal high,
        @JsonProperty("low")        BigDecimal low,
        @JsonProperty("close")      BigDecimal close,
        @JsonProperty("tick_volume") long tickVolume,
        @JsonProperty("real_volume") Long realVolume,
        @JsonProperty("spread")     Integer spread,
        @JsonProperty("server_time_raw") Long serverTimeRaw,
        @JsonProperty("time_basis")      String timeBasis,
        @JsonProperty("is_current_bar")  Boolean isCurrentBar
) {
    /** The only {@code time_basis} the S2 Python service emits. */
    public static final String TIME_BASIS_SERVER_WALL = "BROKER_SERVER_WALL_CLOCK";
}
