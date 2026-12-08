package com.loriginal.lft.backtest;

import com.loriginal.lft.strategies.engine.Bar;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Completed historical bars and their spread observations, ascending.
 *
 * @param firstTickTimeUtc timestamp of the first recorded tick in each bar, converted
 *                          through the broker-time converter; null when no aggregate exists
 * @param firstTickSpreadPoints spread at that first tick; null when unavailable
 */
public record HistoricalSeries(String symbol, String timeframe, List<Bar> bars, List<Integer> spreadPoints,
                               List<Instant> firstTickTimeUtc, List<Integer> firstTickSpreadPoints,
                               int droppedNotClosed, int pages) {

    public HistoricalSeries {
        bars = List.copyOf(bars);
        spreadPoints = Collections.unmodifiableList(new ArrayList<>(spreadPoints));
        firstTickTimeUtc = Collections.unmodifiableList(new ArrayList<>(firstTickTimeUtc));
        firstTickSpreadPoints = Collections.unmodifiableList(new ArrayList<>(firstTickSpreadPoints));
        if (spreadPoints.size() != bars.size()
                || firstTickTimeUtc.size() != bars.size()
                || firstTickSpreadPoints.size() != bars.size()) {
            throw new IllegalArgumentException("all per-bar data lists must have one element per bar");
        }
    }

    /** Backward-compatible constructor for synthetic fixtures without tick-level observations. */
    public HistoricalSeries(String symbol, String timeframe, List<Bar> bars, List<Integer> spreadPoints,
                             int droppedNotClosed, int pages) {
        this(symbol, timeframe, bars, spreadPoints,
                new ArrayList<>(Collections.nCopies(bars.size(), null)),
                new ArrayList<>(Collections.nCopies(bars.size(), null)),
                droppedNotClosed, pages);
    }
}
