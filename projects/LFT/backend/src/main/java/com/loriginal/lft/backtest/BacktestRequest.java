package com.loriginal.lft.backtest;

import com.loriginal.lft.broker.SymbolSpec;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * API request. Optional fields fall back to {@link BacktestProperties} defaults
 * (initialBalance 10000, accountCurrency USD, spreadMode BAR, slippagePoints 1, commissionPerLotPerSide 0).
 *
 * @param specs optional instrument specs by symbol; when absent the broker spec is read at run time
 */
public record BacktestRequest(
        String strategyId,
        List<String> symbols,
        Instant fromUtc,
        Instant toUtc,
        BigDecimal initialBalance,
        String accountCurrency,
        SpreadMode spreadMode,
        Integer fixedSpreadPoints,
        BigDecimal slippagePoints,
        BigDecimal commissionPerLotPerSide,
        Integer maxHoldingBars,
        Map<String, SymbolSpec> specs
) {
}
