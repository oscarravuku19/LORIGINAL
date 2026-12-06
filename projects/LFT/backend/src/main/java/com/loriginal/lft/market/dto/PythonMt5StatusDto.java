package com.loriginal.lft.market.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * MT5 connection status as returned by the Python service.
 */
public record PythonMt5StatusDto(
        boolean connected,
        String message,
        @JsonProperty("server") String server,
        @JsonProperty("account_login") Long accountLogin
) {}
