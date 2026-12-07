package com.loriginal.lft.strategies.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * Indicators a strategy needs on one timeframe. Values are computed by the existing Python
 * analysis engine ({@code POST /analysis/compute}); keys are {@code EMA_50}, {@code RSI_14}, {@code ATR_14}.
 */
public record IndicatorSpec(List<Integer> emaPeriods, Integer rsiPeriod, Integer atrPeriod) {

    public IndicatorSpec {
        emaPeriods = List.copyOf(emaPeriods);
    }

    public static String ema(int period) { return "EMA_" + period; }
    public static String rsi(int period) { return "RSI_" + period; }
    public static String atr(int period) { return "ATR_" + period; }

    /** All indicator keys this spec produces. */
    public List<String> keys() {
        List<String> k = new ArrayList<>();
        emaPeriods.forEach(p -> k.add(ema(p)));
        if (rsiPeriod != null) k.add(rsi(rsiPeriod));
        if (atrPeriod != null) k.add(atr(atrPeriod));
        return k;
    }
}
