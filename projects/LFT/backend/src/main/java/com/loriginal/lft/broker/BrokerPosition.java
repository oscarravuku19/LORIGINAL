package com.loriginal.lft.broker;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;

/**
 * Open MT5 position from Python {@code GET /positions}.
 *
 * @param type     BUY or SELL
 * @param sl       stop-loss price, null/0 when none (MT5 reports 0.0)
 * @param timeRaw  open time, raw broker server seconds
 * @param comment  MT5 comment; LFT orders carry their client order id here
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BrokerPosition(
        @JsonProperty("ticket") long ticket,
        @JsonProperty("identifier") long identifier,
        @JsonProperty("symbol") String symbol,
        @JsonProperty("type") String type,
        @JsonProperty("volume") BigDecimal volume,
        @JsonProperty("price_open") BigDecimal priceOpen,
        @JsonProperty("sl") BigDecimal sl,
        @JsonProperty("tp") BigDecimal tp,
        @JsonProperty("price_current") BigDecimal priceCurrent,
        @JsonProperty("profit") BigDecimal profit,
        @JsonProperty("swap") BigDecimal swap,
        @JsonProperty("time_raw") long timeRaw,
        @JsonProperty("time_msc") Long timeMsc,
        @JsonProperty("magic") long magic,
        @JsonProperty("comment") String comment
) {
    public boolean hasStopLoss() {
        return sl != null && sl.signum() > 0;
    }

    public boolean hasTakeProfit() {
        return tp != null && tp.signum() > 0;
    }
}
