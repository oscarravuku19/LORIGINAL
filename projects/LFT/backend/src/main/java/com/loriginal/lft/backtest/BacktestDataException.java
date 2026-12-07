package com.loriginal.lft.backtest;

/**
 * The run was aborted because the historical data cannot be trusted or is missing (invalid bar, DST gap/overlap,
 * market-data service error, empty history, indicator failure). The message states the exact reason. Synthetic
 * data is never substituted.
 */
public class BacktestDataException extends RuntimeException {

    public BacktestDataException(String message) {
        super(message);
    }

    public BacktestDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
