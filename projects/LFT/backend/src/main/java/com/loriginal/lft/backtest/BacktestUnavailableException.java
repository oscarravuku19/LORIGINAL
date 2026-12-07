package com.loriginal.lft.backtest;

/** A required collaborator (broker spec source, risk engine) is not available, so the run cannot start. */
public class BacktestUnavailableException extends RuntimeException {

    public BacktestUnavailableException(String message) {
        super(message);
    }

    public BacktestUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
