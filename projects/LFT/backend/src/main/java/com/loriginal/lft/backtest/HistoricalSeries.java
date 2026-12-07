package com.loriginal.lft.backtest;

import com.loriginal.lft.strategies.engine.Bar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Completed historical bars of one symbol/timeframe, ascending, with the per-bar spread (points).
 *
 * @param spreadPoints  same size as {@code bars}; an element is null when the broker supplied no spread
 * @param droppedNotClosed bars returned by MT5 but excluded because they were not closed before the requested end
 */
public record HistoricalSeries(String symbol, String timeframe, List<Bar> bars, List<Integer> spreadPoints,
                               int droppedNotClosed, int pages) {

    public HistoricalSeries {
        bars = List.copyOf(bars);
        spreadPoints = Collections.unmodifiableList(new ArrayList<>(spreadPoints));
        if (spreadPoints.size() != bars.size()) {
            throw new IllegalArgumentException("spreadPoints must have one element per bar");
        }
    }
}
