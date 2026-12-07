package com.loriginal.lft.backtest;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.math.BigDecimal;

/**
 * Backtest defaults and limits, bound from {@code lft.backtest.*}. Every value has a default (application.properties
 * is not edited). Request fields override the {@code default*} values.
 *
 * @param defaultSlippagePoints          adverse slippage (points) on entry, stop-loss and market exits
 * @param defaultCommissionPerLotPerSide commission in account currency per lot and side (charged at close for both sides)
 * @param staleGraceSeconds              a timeframe is STALE at decision time when its latest completed bar closed more than
 *                                       (timeframe + this grace) before the decision (same rule as the live scanner)
 * @param maxStoredRuns                  in-memory runs kept (oldest evicted)
 */
@ConfigurationProperties(prefix = "lft.backtest")
public record BacktestProperties(
        @DefaultValue("10000") BigDecimal defaultInitialBalance,
        @DefaultValue("USD") String defaultAccountCurrency,
        @DefaultValue("BAR") SpreadMode defaultSpreadMode,
        @DefaultValue("1") BigDecimal defaultSlippagePoints,
        @DefaultValue("0") BigDecimal defaultCommissionPerLotPerSide,
        @DefaultValue("300") long staleGraceSeconds,
        @DefaultValue("8") int maxSymbols,
        @DefaultValue("1500") int maxWindowDays,
        @DefaultValue("50") int maxStoredRuns
) {
    public BacktestProperties {
        if (defaultInitialBalance == null || defaultInitialBalance.signum() <= 0) {
            throw new IllegalArgumentException("lft.backtest.defaultInitialBalance must be > 0");
        }
        if (defaultSlippagePoints == null || defaultSlippagePoints.signum() < 0
                || defaultCommissionPerLotPerSide == null || defaultCommissionPerLotPerSide.signum() < 0) {
            throw new IllegalArgumentException("lft.backtest: slippage and commission must be >= 0");
        }
        if (staleGraceSeconds < 0 || maxSymbols < 1 || maxWindowDays < 1 || maxStoredRuns < 1) {
            throw new IllegalArgumentException("lft.backtest: invalid limits");
        }
    }

    public static BacktestProperties defaults() {
        return new BacktestProperties(new BigDecimal("10000"), "USD", SpreadMode.BAR, BigDecimal.ONE, BigDecimal.ZERO,
                300, 8, 1500, 50);
    }
}
