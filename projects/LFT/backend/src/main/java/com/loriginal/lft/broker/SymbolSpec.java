package com.loriginal.lft.broker;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;

/**
 * Broker instrument specification from Python {@code GET /symbols/{symbol}/spec} (MT5 symbol_info + symbol_info_tick).
 *
 * <p>MT5 reports {@code trade_tick_value*} in the ACCOUNT currency per {@code trade_tick_size} price move
 * for one lot. Any field may be null when MT5 did not provide it; consumers must reject such specs
 * rather than guess.</p>
 *
 * @param tradeMode    SYMBOL_TRADE_MODE as text: DISABLED, LONGONLY, SHORTONLY, CLOSEONLY, FULL
 * @param fillingMode  raw SYMBOL_FILLING_MODE bit flags (1 = FOK, 2 = IOC); text label remains available separately in Python
 * @param spreadPoints current spread in points
 * @param tickTimeMsc  last tick time, raw broker server wall-clock milliseconds (convert with BrokerTimeConverter)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SymbolSpec(
        @JsonProperty("symbol") String symbol,
        @JsonProperty("digits") Integer digits,
        @JsonProperty("point") BigDecimal point,
        @JsonProperty("trade_tick_size") BigDecimal tradeTickSize,
        @JsonProperty("trade_tick_value") BigDecimal tradeTickValue,
        @JsonProperty("trade_tick_value_profit") BigDecimal tradeTickValueProfit,
        @JsonProperty("trade_tick_value_loss") BigDecimal tradeTickValueLoss,
        @JsonProperty("trade_contract_size") BigDecimal tradeContractSize,
        @JsonProperty("volume_min") BigDecimal volumeMin,
        @JsonProperty("volume_max") BigDecimal volumeMax,
        @JsonProperty("volume_step") BigDecimal volumeStep,
        @JsonProperty("currency_base") String currencyBase,
        @JsonProperty("currency_profit") String currencyProfit,
        @JsonProperty("currency_margin") String currencyMargin,
        @JsonProperty("stops_level") Integer stopsLevel,
        @JsonProperty("freeze_level") Integer freezeLevel,
        @JsonProperty("spread_points") Integer spreadPoints,
        @JsonProperty("trade_mode") String tradeMode,
        @JsonProperty("filling_mode_flags") Integer fillingMode,
        @JsonProperty("bid") BigDecimal bid,
        @JsonProperty("ask") BigDecimal ask,
        @JsonProperty("tick_time_msc") Long tickTimeMsc
) {
}
