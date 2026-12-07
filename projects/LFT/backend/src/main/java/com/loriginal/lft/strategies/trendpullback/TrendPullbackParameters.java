package com.loriginal.lft.strategies.trendpullback;

import com.loriginal.lft.strategies.data.LiveMarketSnapshotProvider;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Parameters of {@link TrendPullbackStrategy}, bound from {@code lft.strategy.trend-pullback.*}.
 * Every value has a default; invalid combinations fail at startup.
 *
 * <p>ATR multiples are applied to the signal-timeframe ATR. RSI bounds are inclusive.</p>
 */
@ConfigurationProperties(prefix = "lft.strategy.trend-pullback")
public record TrendPullbackParameters(
        @DefaultValue("H4") String trendTimeframe,
        @DefaultValue("H1") String signalTimeframe,
        @DefaultValue("50") int trendFastEma,
        @DefaultValue("200") int trendSlowEma,
        /** The fast EMA must have moved in the trend direction over this many completed trend bars. */
        @DefaultValue("5") int trendSlopeBars,
        @DefaultValue("20") int pullbackEma,
        /** The pullback must touch the EMA within the latest N completed signal bars (incl. the confirmation bar). */
        @DefaultValue("5") int pullbackLookbackBars,
        /** A bar "touches" the EMA if its low (BUY) / high (SELL) is within this many ATRs of it. */
        @DefaultValue("0.25") BigDecimal pullbackToleranceAtr,
        @DefaultValue("14") int rsiPeriod,
        @DefaultValue("40") BigDecimal rsiBuyMin,
        @DefaultValue("70") BigDecimal rsiBuyMax,
        @DefaultValue("30") BigDecimal rsiSellMin,
        @DefaultValue("60") BigDecimal rsiSellMax,
        /** BUY needs RSI rising, SELL needs RSI falling, on the confirmation bar. */
        @DefaultValue("true") boolean requireRsiMomentum,
        @DefaultValue("14") int atrPeriod,
        /** Stop beyond the pullback extreme by this many ATRs. */
        @DefaultValue("0.25") BigDecimal stopBufferAtr,
        /** Stops tighter than this are widened to it. */
        @DefaultValue("1.0") BigDecimal minStopAtr,
        /** Setups needing a wider stop are rejected. */
        @DefaultValue("3.0") BigDecimal maxStopAtr,
        /** Take-profit distance = this × stop distance. */
        @DefaultValue("2.0") BigDecimal rewardRiskRatio,
        /** Completed trend-timeframe bars to fetch (EMA warm-up included). */
        @DefaultValue("300") int trendBarsToFetch,
        /** Completed signal-timeframe bars to fetch (RSI/ATR warm-up included). */
        @DefaultValue("200") int signalBarsToFetch
) {

    public TrendPullbackParameters {
        Long trendSeconds = trendTimeframe == null ? null : LiveMarketSnapshotProvider.TF_SECONDS.get(trendTimeframe);
        Long signalSeconds = signalTimeframe == null ? null : LiveMarketSnapshotProvider.TF_SECONDS.get(signalTimeframe);
        require(trendSeconds != null, "trendTimeframe '" + trendTimeframe + "' is not a supported timeframe "
                + LiveMarketSnapshotProvider.TF_SECONDS.keySet());
        require(signalSeconds != null, "signalTimeframe '" + signalTimeframe + "' is not a supported timeframe "
                + LiveMarketSnapshotProvider.TF_SECONDS.keySet());
        require(trendSeconds > signalSeconds, "trendTimeframe must be a higher timeframe than signalTimeframe");
        require(trendFastEma >= 2 && trendFastEma < trendSlowEma, "trendFastEma must be >= 2 and < trendSlowEma");
        require(trendSlopeBars >= 1, "trendSlopeBars must be >= 1");
        require(pullbackEma >= 2, "pullbackEma must be >= 2");
        // the confirmation bar is the latest bar; the pullback episode must end in an earlier bar of the window
        require(pullbackLookbackBars >= 2 && pullbackLookbackBars <= 50, "pullbackLookbackBars must be within 2..50");
        require(rsiPeriod >= 2 && atrPeriod >= 1, "rsiPeriod must be >= 2 and atrPeriod >= 1");
        require(nonNegative(pullbackToleranceAtr) && nonNegative(stopBufferAtr), "ATR tolerances must be >= 0");
        require(positive(minStopAtr) && maxStopAtr != null && maxStopAtr.compareTo(minStopAtr) >= 0, "need 0 < minStopAtr <= maxStopAtr");
        require(positive(rewardRiskRatio), "rewardRiskRatio must be > 0");
        require(inRsi(rsiBuyMin) && inRsi(rsiBuyMax) && rsiBuyMin.compareTo(rsiBuyMax) <= 0, "invalid BUY RSI range");
        require(inRsi(rsiSellMin) && inRsi(rsiSellMax) && rsiSellMin.compareTo(rsiSellMax) <= 0, "invalid SELL RSI range");
        require(trendBarsToFetch >= minTrendBars(trendSlowEma, trendSlopeBars), "trendBarsToFetch too small for trendSlowEma + trendSlopeBars");
        require(signalBarsToFetch >= minSignalBars(pullbackEma, rsiPeriod, atrPeriod, pullbackLookbackBars),
                "signalBarsToFetch too small for the signal indicators");
        require(trendBarsToFetch <= 5000 && signalBarsToFetch <= 5000, "bars to fetch must be <= 5000");
    }

    /** The documented defaults (same values as the {@code @DefaultValue}s). */
    public static TrendPullbackParameters defaults() {
        return new TrendPullbackParameters("H4", "H1", 50, 200, 5, 20, 5, new BigDecimal("0.25"), 14,
                new BigDecimal("40"), new BigDecimal("70"), new BigDecimal("30"), new BigDecimal("60"), true,
                14, new BigDecimal("0.25"), new BigDecimal("1.0"), new BigDecimal("3.0"), new BigDecimal("2.0"), 300, 200);
    }

    /** Minimum completed trend bars: slow EMA defined at the bar used for the slope comparison. */
    static int minTrendBars(int slowEma, int slopeBars) {
        return slowEma + slopeBars;
    }

    /** Minimum completed signal bars: every indicator defined over the whole pullback window plus one. */
    static int minSignalBars(int pullbackEma, int rsiPeriod, int atrPeriod, int lookback) {
        return Math.max(pullbackEma, Math.max(rsiPeriod + 1, atrPeriod + 1)) + lookback;
    }

    Map<String, Object> asMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("trendTimeframe", trendTimeframe);
        m.put("signalTimeframe", signalTimeframe);
        m.put("trendFastEma", trendFastEma);
        m.put("trendSlowEma", trendSlowEma);
        m.put("trendSlopeBars", trendSlopeBars);
        m.put("pullbackEma", pullbackEma);
        m.put("pullbackLookbackBars", pullbackLookbackBars);
        m.put("pullbackToleranceAtr", pullbackToleranceAtr);
        m.put("rsiPeriod", rsiPeriod);
        m.put("rsiBuyRange", rsiBuyMin + ".." + rsiBuyMax);
        m.put("rsiSellRange", rsiSellMin + ".." + rsiSellMax);
        m.put("requireRsiMomentum", requireRsiMomentum);
        m.put("atrPeriod", atrPeriod);
        m.put("stopBufferAtr", stopBufferAtr);
        m.put("minStopAtr", minStopAtr);
        m.put("maxStopAtr", maxStopAtr);
        m.put("rewardRiskRatio", rewardRiskRatio);
        m.put("trendBarsToFetch", trendBarsToFetch);
        m.put("signalBarsToFetch", signalBarsToFetch);
        return m;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException("lft.strategy.trend-pullback: " + message);
    }

    private static boolean positive(BigDecimal v) { return v != null && v.signum() > 0; }
    private static boolean nonNegative(BigDecimal v) { return v != null && v.signum() >= 0; }
    private static boolean inRsi(BigDecimal v) { return v != null && v.signum() >= 0 && v.compareTo(BigDecimal.valueOf(100)) <= 0; }
}
