package com.loriginal.lft.broker;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;

/**
 * MT5 account state from Python {@code GET /account} (shared contract, see documents/INTEGRATION_CONTRACT.md).
 *
 * @param tradeMode MT5 ACCOUNT_TRADE_MODE as text: DEMO, CONTEST or REAL
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BrokerAccount(
        @JsonProperty("login") long login,
        @JsonProperty("server") String server,
        @JsonProperty("company") String company,
        @JsonProperty("currency") String currency,
        @JsonProperty("balance") BigDecimal balance,
        @JsonProperty("equity") BigDecimal equity,
        @JsonProperty("margin") BigDecimal margin,
        @JsonProperty("margin_free") BigDecimal marginFree,
        @JsonProperty("margin_level") BigDecimal marginLevel,
        @JsonProperty("leverage") int leverage,
        @JsonProperty("trade_mode") String tradeMode,
        @JsonProperty("trade_allowed") boolean tradeAllowed,
        @JsonProperty("trade_expert") boolean tradeExpert
) {
}
