package com.loriginal.lft.backtest;

/** Where the simulated spread comes from. */
public enum SpreadMode {
    /** The {@code spread} field of each historical bar (MT5 spread in points). */
    BAR,
    /** One constant spread (points) for every bar. */
    FIXED
}
