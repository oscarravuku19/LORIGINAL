package com.loriginal.lft.strategies.scan;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Scanner settings, bound from {@code lft.strategy.scan.*}.
 *
 * @param symbols                default broker symbols scanned when a request names none
 * @param staleGraceSeconds      a timeframe is STALE when its latest completed bar closed more than
 *                               (timeframe duration + this grace) ago
 * @param futureToleranceSeconds bars whose UTC open time is further than this in the future are INVALID
 * @param maxSymbolsPerScan      upper bound on one request
 */
@ConfigurationProperties(prefix = "lft.strategy.scan")
public record StrategyScanProperties(
        @DefaultValue({"EURUSD", "GBPUSD", "USDJPY", "USDCHF", "USDCAD", "AUDUSD", "NZDUSD", "XAUUSD"}) List<String> symbols,
        @DefaultValue("300") long staleGraceSeconds,
        @DefaultValue("60") long futureToleranceSeconds,
        @DefaultValue("30") int maxSymbolsPerScan
) {
    public StrategyScanProperties {
        symbols = List.copyOf(symbols);
        if (staleGraceSeconds < 0 || futureToleranceSeconds < 0 || maxSymbolsPerScan < 1) {
            throw new IllegalArgumentException("lft.strategy.scan: invalid settings");
        }
    }

    public static StrategyScanProperties defaults() {
        return new StrategyScanProperties(
                List.of("EURUSD", "GBPUSD", "USDJPY", "USDCHF", "USDCAD", "AUDUSD", "NZDUSD", "XAUUSD"), 300, 60, 30);
    }
}
