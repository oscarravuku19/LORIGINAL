package com.loriginal.lft.broker;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;

/**
 * MT5 history deal from Python {@code GET /history/deals?server_from=&server_to=}.
 *
 * @param type    BUY, SELL, BALANCE, CREDIT, CHARGE, CORRECTION, BONUS, COMMISSION, ... (MT5 DEAL_TYPE as text)
 * @param entry   IN, OUT, INOUT, OUT_BY (MT5 DEAL_ENTRY as text)
 * @param timeRaw deal time, raw broker server seconds
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BrokerDeal(
        @JsonProperty("ticket") long ticket,
        @JsonProperty("order") long order,
        @JsonProperty("position_id") long positionId,
        @JsonProperty("symbol") String symbol,
        @JsonProperty("type") String type,
        @JsonProperty("entry") String entry,
        @JsonProperty("volume") BigDecimal volume,
        @JsonProperty("price") BigDecimal price,
        @JsonProperty("profit") BigDecimal profit,
        @JsonProperty("commission") BigDecimal commission,
        @JsonProperty("swap") BigDecimal swap,
        @JsonProperty("fee") BigDecimal fee,
        @JsonProperty("time_raw") long timeRaw,
        @JsonProperty("time_msc") Long timeMsc,
        @JsonProperty("magic") long magic,
        @JsonProperty("comment") String comment
) {
}
