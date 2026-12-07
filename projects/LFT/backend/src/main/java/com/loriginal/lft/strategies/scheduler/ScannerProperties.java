package com.loriginal.lft.strategies.scheduler;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Automatic scanner settings ({@code lft.scanner.*}).
 *
 * @param autoEnabled  run on the schedule (default false: only manual scans until enabled explicitly)
 * @param cron         Spring cron in UTC; default 20 s after every hour, i.e. after each H1 bar completes
 * @param strategyId   strategy to run
 * @param symbols      instruments; empty = the strategy scan defaults (lft.strategy.scan.symbols)
 * @param evaluateRisk submit new candidates to the risk gateway immediately (never executes)
 */
@ConfigurationProperties(prefix = "lft.scanner")
public record ScannerProperties(
        @DefaultValue("false") boolean autoEnabled,
        @DefaultValue("20 0 * * * *") String cron,
        @DefaultValue("trend-pullback-v1") String strategyId,
        @DefaultValue({}) List<String> symbols,
        @DefaultValue("true") boolean evaluateRisk
) {
    public ScannerProperties {
        symbols = symbols == null ? List.of() : List.copyOf(symbols);
    }
}
