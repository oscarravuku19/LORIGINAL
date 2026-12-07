package com.loriginal.lft.backtest;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Fully resolved, validated parameters and costs of one run (recorded in the report).
 *
 * @param slippagePoints          adverse slippage in points on entry, stop-loss fills and market exits (not on take-profit)
 * @param commissionPerLotPerSide account currency per lot per side; both sides are charged when the trade closes
 * @param maxHoldingBars          close at the bar close after this many signal-timeframe bars (entry bar counts as 1); null = no limit
 */
public record BacktestParams(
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
        long staleGraceSeconds,
        Map<String, SwapRate> swapPerLotPerNight
) {
    /**
     * Assumed swap per lot per rollover night in the ACCOUNT currency (negative = charged). Applied at every
     * 21:00 UTC weekday rollover crossed while the position is open; the Wednesday rollover counts 3 nights.
     */
    public record SwapRate(BigDecimal longPerLot, BigDecimal shortPerLot) {
        public SwapRate {
            if (longPerLot == null || shortPerLot == null) throw new IllegalArgumentException("swap rates must not be null");
        }
    }

    /** Parameters without a swap model (swap reported as NOT MODELLED). */
    public BacktestParams(String strategyId, List<String> symbols, Instant fromUtc, Instant toUtc, BigDecimal initialBalance,
                          String accountCurrency, SpreadMode spreadMode, Integer fixedSpreadPoints, BigDecimal slippagePoints,
                          BigDecimal commissionPerLotPerSide, Integer maxHoldingBars, long staleGraceSeconds) {
        this(strategyId, symbols, fromUtc, toUtc, initialBalance, accountCurrency, spreadMode, fixedSpreadPoints, slippagePoints,
                commissionPerLotPerSide, maxHoldingBars, staleGraceSeconds, Map.of());
    }

    public BacktestParams {
        swapPerLotPerNight = swapPerLotPerNight == null ? Map.of() : Map.copyOf(swapPerLotPerNight);
        if (strategyId == null || strategyId.isBlank()) throw new IllegalArgumentException("strategyId is required");
        if (symbols == null || symbols.isEmpty()) throw new IllegalArgumentException("at least one symbol is required");
        symbols = List.copyOf(symbols);
        if (fromUtc == null || toUtc == null || !fromUtc.isBefore(toUtc)) {
            throw new IllegalArgumentException("fromUtc must be before toUtc");
        }
        if (initialBalance == null || initialBalance.signum() <= 0) throw new IllegalArgumentException("initialBalance must be > 0");
        if (accountCurrency == null || !accountCurrency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("accountCurrency must be a 3-letter upper-case code");
        }
        if (spreadMode == null) throw new IllegalArgumentException("spreadMode is required");
        if (spreadMode == SpreadMode.FIXED && (fixedSpreadPoints == null || fixedSpreadPoints < 0)) {
            throw new IllegalArgumentException("spreadMode FIXED requires fixedSpreadPoints >= 0");
        }
        if (fixedSpreadPoints != null && fixedSpreadPoints < 0) throw new IllegalArgumentException("fixedSpreadPoints must be >= 0");
        if (slippagePoints == null || slippagePoints.signum() < 0) throw new IllegalArgumentException("slippagePoints must be >= 0");
        if (commissionPerLotPerSide == null || commissionPerLotPerSide.signum() < 0) {
            throw new IllegalArgumentException("commissionPerLotPerSide must be >= 0");
        }
        if (maxHoldingBars != null && maxHoldingBars < 1) throw new IllegalArgumentException("maxHoldingBars must be >= 1");
        if (staleGraceSeconds < 0) throw new IllegalArgumentException("staleGraceSeconds must be >= 0");
    }
}
