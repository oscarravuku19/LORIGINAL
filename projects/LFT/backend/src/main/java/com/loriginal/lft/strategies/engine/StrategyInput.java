package com.loriginal.lft.strategies.engine;

import java.time.Instant;
import java.util.Map;

/** Everything a strategy may look at for one instrument: one snapshot per required timeframe. */
public record StrategyInput(String symbol, Map<String, MarketSnapshot> snapshots, Instant evaluatedAt) {
    public StrategyInput {
        snapshots = Map.copyOf(snapshots);
    }

    public MarketSnapshot get(String timeframe) {
        return snapshots.get(timeframe);
    }
}
