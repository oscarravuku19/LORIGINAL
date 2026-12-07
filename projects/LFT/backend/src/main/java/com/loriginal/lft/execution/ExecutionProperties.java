package com.loriginal.lft.execution;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Demo execution permission ({@code lft.execution.*}). Separate from strategy and risk approval.
 *
 * @param demoOrdersEnabled master switch for the Java side (default FALSE). The Python service has its own
 *                          independent switch (LFT_EXECUTION_ENABLED); both must be on for an order to be sent.
 * @param allowedAccounts   "login@server" entries; empty = nothing allowed
 * @param token             shared secret sent as X-LFT-Execution-Token (bind from env LFT_EXECUTION_TOKEN); never logged
 */
@ConfigurationProperties(prefix = "lft.execution")
public record ExecutionProperties(
        @DefaultValue("false") boolean demoOrdersEnabled,
        @DefaultValue({}) List<String> allowedAccounts,
        @DefaultValue("") String token,
        @DefaultValue("10") int deviationPoints,
        @DefaultValue("770001") long magic,
        @DefaultValue("60") long uncertainResolveAfterSeconds
) {
    public ExecutionProperties {
        allowedAccounts = allowedAccounts == null ? List.of() : List.copyOf(allowedAccounts);
    }

    @Override
    public String toString() {
        return "ExecutionProperties[demoOrdersEnabled=" + demoOrdersEnabled + ", allowedAccounts=" + allowedAccounts
                + ", tokenConfigured=" + !token.isBlank() + "]";
    }
}
