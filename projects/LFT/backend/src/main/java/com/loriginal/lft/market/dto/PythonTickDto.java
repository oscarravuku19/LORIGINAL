package com.loriginal.lft.market.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.loriginal.lft.market.time.BrokerTimeConverter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Latest tick as returned by the Python service ({@code GET /ticks/{symbol}}, S2 contract).
 *
 * <p>{@code time} is the LEGACY wall-clock encoding (whole seconds, "Z", not UTC).
 * {@code server_time_raw} (seconds) and {@code time_msc} (milliseconds) are the raw broker
 * server wall-clock values. Python only sends {@code time_msc} when it agrees with
 * {@code server_time_raw}; otherwise it is null and only second precision is known.</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PythonTickDto(
        @JsonProperty("time")            Instant time,
        @JsonProperty("bid")             BigDecimal bid,
        @JsonProperty("ask")             BigDecimal ask,
        @JsonProperty("last")            BigDecimal last,
        @JsonProperty("spread_points")   Integer spreadPoints,
        @JsonProperty("digits")          Integer digits,
        @JsonProperty("time_msc")        Long timeMsc,
        @JsonProperty("server_time_raw") Long serverTimeRaw,
        @JsonProperty("time_basis")      String timeBasis
) {

    /**
     * True UTC time of this tick with millisecond precision when available (C6).
     *
     * @throws IllegalStateException if the raw time is missing, the basis is unexpected,
     *                               or {@code time_msc} disagrees with {@code server_time_raw}
     * @throws BrokerTimeConverter.BrokerTimeException if the server time is in a DST gap/overlap
     */
    public Instant utcTime(BrokerTimeConverter converter) {
        if (serverTimeRaw == null) {
            throw new IllegalStateException("Tick has no server_time_raw (pre-S2 Python service?).");
        }
        if (!PythonCandleDto.TIME_BASIS_SERVER_WALL.equals(timeBasis)) {
            throw new IllegalStateException("Unexpected tick time_basis: " + timeBasis);
        }
        if (timeMsc == null) {
            return converter.toUtc(serverTimeRaw);
        }
        if (Math.floorDiv(timeMsc, 1000L) != serverTimeRaw) {
            throw new IllegalStateException("Tick time_msc " + timeMsc + " disagrees with server_time_raw " + serverTimeRaw);
        }
        return converter.toUtcMillis(timeMsc);
    }
}
