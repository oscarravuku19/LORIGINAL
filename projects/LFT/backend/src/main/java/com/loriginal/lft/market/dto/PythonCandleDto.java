package com.loriginal.lft.market.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Candle as returned by the Python market-data service.
 *
 * <p>The Python service serialises field names in snake_case
 * (e.g. {@code open_time}, {@code tick_volume}). Every field that
 * differs from its Java camelCase name must carry {@code @JsonProperty}.</p>
 */
public record PythonCandleDto(
        @JsonProperty("open_time")  Instant openTime,
        @JsonProperty("open")       BigDecimal open,
        @JsonProperty("high")       BigDecimal high,
        @JsonProperty("low")        BigDecimal low,
        @JsonProperty("close")      BigDecimal close,
        @JsonProperty("tick_volume") long tickVolume,
        @JsonProperty("real_volume") Long realVolume,
        @JsonProperty("spread")     Integer spread
) {}
