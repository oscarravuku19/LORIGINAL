package com.loriginal.lft.backtest;

import java.time.Instant;

/** Read-only source of completed historical bars. Never returns synthetic data. */
public interface HistoricalBarSource {

    /**
     * Completed bars whose close time is {@code <= toUtc} and whose open time is {@code >= fromUtc}
     * (half-open window on the open time: {@code [fromUtc, toUtc)} for bar opens).
     *
     * @throws BacktestDataException on any data problem; the message gives the exact reason
     */
    HistoricalSeries load(String symbol, String timeframe, Instant fromUtc, Instant toUtc);
}
