package com.loriginal.lft.strategies;

import com.loriginal.lft.strategies.engine.Bar;
import com.loriginal.lft.strategies.engine.DataQuality;
import com.loriginal.lft.strategies.engine.DataStatus;
import com.loriginal.lft.strategies.engine.MarketSnapshot;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic SYNTHETIC candle fixtures for strategy tests. Not market data.
 *
 * <p>BUY fixture (EURUSD-like, 5 dp): H4 close 1.10500 above a rising EMA50 (1.0800 + 0.0001·i) above
 * EMA200 1.07000. H1 EMA20 1.10000, ATR 0.00100, RSI 48 → 55. Bars sit above the EMA except a pullback bar
 * two bars back (low 1.10010) and a bullish confirmation bar (open 1.10100, close 1.10250).
 * The SELL fixture mirrors it.</p>
 */
public final class StrategyFixtures {

    public static final Instant H1_LAST_OPEN = Instant.parse("2026-12-07T09:00:00Z");
    public static final Instant NOW = Instant.parse("2026-12-07T10:00:30Z");
    public static final int H4_BARS = 210;
    public static final int H1_BARS = 40;

    private StrategyFixtures() {
    }

    public static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    public static Bar bar(Instant open, long seconds, String o, String h, String l, String c) {
        return new Bar(open, open.plusSeconds(seconds), open.getEpochSecond() + 7200, d(o), d(h), d(l), d(c), 100);
    }

    public static DataQuality valid(int bars, Instant lastOpen, long seconds) {
        return new DataQuality(DataStatus.VALID, bars, 1, lastOpen, lastOpen.plusSeconds(seconds), NOW, List.of());
    }

    /** H4 snapshot. {@code bullish}: rising EMA50 over EMA200, close above; otherwise the mirror. */
    public static MarketSnapshot h4(boolean bullish, String lastClose) {
        List<Bar> bars = new ArrayList<>();
        List<BigDecimal> ema50 = new ArrayList<>(), ema200 = new ArrayList<>();
        Instant lastOpen = Instant.parse("2026-12-07T06:00:00Z");
        for (int i = 0; i < H4_BARS; i++) {
            Instant open = lastOpen.minusSeconds(14_400L * (H4_BARS - 1 - i));
            String c = i == H4_BARS - 1 ? lastClose : (bullish ? "1.10000" : "1.18000");
            bars.add(bar(open, 14_400, c, c, c, c));
            BigDecimal step = d("0.0001").multiply(BigDecimal.valueOf(i));
            ema50.add(i < 49 ? null : (bullish ? d("1.0800").add(step) : d("1.2000").subtract(step)));
            ema200.add(i < 199 ? null : (bullish ? d("1.07000") : d("1.21000")));
        }
        Map<String, List<BigDecimal>> ind = new HashMap<>();
        ind.put("EMA_50", ema50);
        ind.put("EMA_200", ema200);
        return new MarketSnapshot("EURUSD", "H4", bars, ind, valid(H4_BARS, lastOpen, 14_400));
    }

    /** Mutable H1 fixture so tests can change one aspect at a time. */
    public static final class H1 {
        public final List<String[]> ohlc = new ArrayList<>();
        public String ema = "1.10000";
        public String atr = "0.00100";
        public String rsiPrev = "48";
        public String rsiLast = "55";
        public boolean rsiLastNull = false;
        /** Bars back at which the EMA series is null (data-quality tests). */
        public final List<Integer> emaNullBacks = new ArrayList<>();

        public static H1 buy() {
            H1 f = new H1();
            for (int i = 0; i < H1_BARS; i++) f.ohlc.add(new String[]{"1.10200", "1.10300", "1.10150", "1.10250"});
            f.ohlc.set(H1_BARS - 3, new String[]{"1.10150", "1.10200", "1.10010", "1.10080"}); // pullback touch
            f.ohlc.set(H1_BARS - 1, new String[]{"1.10100", "1.10280", "1.10060", "1.10250"}); // bullish confirmation
            return f;
        }

        public static H1 sell() {
            H1 f = new H1();
            for (int i = 0; i < H1_BARS; i++) f.ohlc.add(new String[]{"1.09800", "1.09850", "1.09700", "1.09750"});
            f.ohlc.set(H1_BARS - 3, new String[]{"1.09880", "1.09990", "1.09850", "1.09950"}); // pullback touch
            f.ohlc.set(H1_BARS - 1, new String[]{"1.09900", "1.09940", "1.09720", "1.09750"}); // bearish confirmation
            f.rsiPrev = "52";
            f.rsiLast = "45";
            return f;
        }

        public H1 last(String o, String h, String l, String c) {
            ohlc.set(H1_BARS - 1, new String[]{o, h, l, c});
            return this;
        }

        public H1 pullback(String o, String h, String l, String c) {
            ohlc.set(H1_BARS - 3, new String[]{o, h, l, c});
            return this;
        }

        /** Overwrite the bar {@code back} bars before the latest completed bar. */
        public H1 at(int back, String o, String h, String l, String c) {
            ohlc.set(H1_BARS - 1 - back, new String[]{o, h, l, c});
            return this;
        }

        public MarketSnapshot snapshot() {
            return snapshot(valid(H1_BARS, H1_LAST_OPEN, 3600));
        }

        public MarketSnapshot snapshot(DataQuality q) {
            List<Bar> bars = new ArrayList<>();
            List<BigDecimal> e = new ArrayList<>(), r = new ArrayList<>(), a = new ArrayList<>();
            for (int i = 0; i < H1_BARS; i++) {
                String[] x = ohlc.get(i);
                bars.add(bar(H1_LAST_OPEN.minusSeconds(3600L * (H1_BARS - 1 - i)), 3600, x[0], x[1], x[2], x[3]));
                int back = H1_BARS - 1 - i;
                e.add(emaNullBacks.contains(back) ? null : d(ema));
                a.add(d(atr));
                r.add(i == H1_BARS - 1 ? (rsiLastNull ? null : d(rsiLast)) : i == H1_BARS - 2 ? d(rsiPrev) : d("50"));
            }
            Map<String, List<BigDecimal>> ind = new HashMap<>();
            ind.put("EMA_20", e);
            ind.put("RSI_14", r);
            ind.put("ATR_14", a);
            return new MarketSnapshot("EURUSD", "H1", bars, ind, q);
        }
    }
}
