package com.loriginal.lft.market.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;

/**
 * Instrument metadata as returned by the Python market-data service.
 */
public record PythonInstrumentDto(
        String symbol,
        @JsonProperty("description") String description,
        @JsonProperty("currency_base") String currencyBase,
        @JsonProperty("currency_profit") String currencyProfit,
        @JsonProperty("digits") int digits,
        @JsonProperty("volume_min") BigDecimal volumeMin,
        @JsonProperty("volume_max") BigDecimal volumeMax,
        @JsonProperty("volume_step") BigDecimal volumeStep,
        @JsonProperty("trade_contract_size") BigDecimal contractSize
) {}
