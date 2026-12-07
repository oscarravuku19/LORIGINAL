package com.loriginal.lft.strategies.engine;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Completed bars of one instrument × timeframe, the indicator series aligned with them
 * ({@code indicators.get("EMA_50").get(i)} belongs to {@code bars.get(i)}; null = not yet defined),
 * and the data-quality verdict.
 */
public record MarketSnapshot(
        String symbol,
        String timeframe,
        List<Bar> bars,
        Map<String, List<BigDecimal>> indicators,
        DataQuality quality
) {
    public MarketSnapshot {
        bars = List.copyOf(bars);
        // Indicator series legitimately contain nulls (warm-up), so List.copyOf cannot be used.
        Map<String, List<BigDecimal>> copy = new HashMap<>();
        indicators.forEach((k, v) -> copy.put(k, Collections.unmodifiableList(new ArrayList<>(v))));
        indicators = Collections.unmodifiableMap(copy);
    }

    public static MarketSnapshot notValid(String symbol, String timeframe, DataQuality quality) {
        return new MarketSnapshot(symbol, timeframe, List.of(), Map.of(), quality);
    }

    public Bar last() {
        return bars.getLast();
    }

    /** Indicator value at {@code index} bars back from the latest (0 = latest); null if undefined. */
    public BigDecimal value(String key, int back) {
        List<BigDecimal> s = indicators.get(key);
        int i = bars.size() - 1 - back;
        if (s == null || i < 0 || i >= s.size()) return null;
        return s.get(i);
    }
}
