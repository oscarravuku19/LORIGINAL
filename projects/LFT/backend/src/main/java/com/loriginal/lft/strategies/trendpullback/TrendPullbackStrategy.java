package com.loriginal.lft.strategies.trendpullback;

import com.loriginal.lft.strategies.engine.Bar;
import com.loriginal.lft.strategies.engine.DataQuality;
import com.loriginal.lft.strategies.engine.IndicatorSpec;
import com.loriginal.lft.strategies.engine.MarketSnapshot;
import com.loriginal.lft.strategies.engine.Strategy;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.StrategyDecision.CandleRef;
import com.loriginal.lft.strategies.engine.StrategyDecision.Check;
import com.loriginal.lft.strategies.engine.StrategyDecision.Direction;
import com.loriginal.lft.strategies.engine.StrategyDecision.Status;
import com.loriginal.lft.strategies.engine.StrategyDecision.Trend;
import com.loriginal.lft.strategies.engine.StrategyInput;
import com.loriginal.lft.strategies.engine.TimeframeRequirement;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Strategy Engine V1: higher-timeframe trend, signal-timeframe pullback and confirmation.
 *
 * <h2>Rules (defaults in brackets, all configurable via {@link TrendPullbackParameters})</h2>
 * <ol>
 *   <li><b>Data</b>: both timeframes VALID (completed bars only, fresh, consistent timestamps) and every
 *       required indicator defined. Otherwise DATA_NOT_VALID and no rule is evaluated.</li>
 *   <li><b>Trend</b> [H4]: BULLISH if close &gt; EMA fast [50] &gt; EMA slow [200] and EMA fast rose over the
 *       last [5] bars; BEARISH mirrored. Otherwise NO_TRADE.</li>
 *   <li><b>Pullback</b> [H1]: the most recent pullback EPISODE (contiguous bars whose low (BUY) / high (SELL) came
 *       within [0.25] ATR of the pullback EMA [20]) ends within the [4] bars before the confirmation bar and starts
 *       inside the [5]-bar window. The stop is placed beyond the extreme of that episode and the bars after it only;
 *       older, unrelated lows/highs are ignored. Exact definition: {@code findEpisode}.</li>
 *   <li><b>Confirmation</b>: the latest completed bar is bullish (BUY) / bearish (SELL) and closed beyond the
 *       pullback EMA.</li>
 *   <li><b>RSI</b> [14]: BUY within [40..70] and rising; SELL within [30..60] and falling.</li>
 *   <li><b>Risk</b> (ATR [14]): stop beyond the pullback extreme by [0.25] ATR, widened to at least [1.0] ATR,
 *       rejected if wider than [3.0] ATR; take-profit at [2.0] × the stop distance.</li>
 * </ol>
 *
 * <p>Deterministic and side-effect free. The output is an analysis candidate, not an order. This rule set has
 * not been back-tested or validated for live trading; no claim of profitability is made.</p>
 */
@Component
public class TrendPullbackStrategy implements Strategy {

    public static final String ID = "trend-pullback-v1";
    /** Indicator key of the strategy reward:risk multiple (read by {@code TradeIntents}). */
    public static final String RISK_REWARD_RISK_TARGET = "risk.reward_risk_target";
    /** Indicator key of the widest acceptable stop distance in price units ({@code maxStopAtr x ATR}). */
    public static final String RISK_MAX_STOP_DISTANCE = "risk.max_stop_distance";
    private static final MathContext MC = MathContext.DECIMAL64;

    private final TrendPullbackParameters p;

    public TrendPullbackStrategy(TrendPullbackParameters parameters) {
        this.p = parameters;
    }

    @Override public String id() { return ID; }
    @Override public String name() { return "H4 trend / H1 pullback"; }
    /** 1.1.0: pullback episode rule (structural extreme from the most recent episode only) and preparer hints. */
    @Override public String version() { return "1.1.0"; }
    @Override public String signalTimeframe() { return p.signalTimeframe(); }

    @Override
    public String description() {
        return "Trades in the direction of the " + p.trendTimeframe() + " EMA" + p.trendFastEma() + "/EMA" + p.trendSlowEma()
                + " trend after a " + p.signalTimeframe() + " pullback to EMA" + p.pullbackEma()
                + " confirmed by the candle and RSI" + p.rsiPeriod() + "; stop and target from ATR" + p.atrPeriod()
                + ". Analysis only: not back-tested, not validated for live trading.";
    }

    @Override
    public List<TimeframeRequirement> requirements() {
        return List.of(
                new TimeframeRequirement(p.trendTimeframe(), p.trendBarsToFetch(),
                        TrendPullbackParameters.minTrendBars(p.trendSlowEma(), p.trendSlopeBars()),
                        new IndicatorSpec(List.of(p.trendFastEma(), p.trendSlowEma()), null, null)),
                new TimeframeRequirement(p.signalTimeframe(), p.signalBarsToFetch(),
                        TrendPullbackParameters.minSignalBars(p.pullbackEma(), p.rsiPeriod(), p.atrPeriod(), p.pullbackLookbackBars()),
                        new IndicatorSpec(List.of(p.pullbackEma()), p.rsiPeriod(), p.atrPeriod())));
    }

    @Override
    public Map<String, Object> parameters() {
        return p.asMap();
    }

    // ── Evaluation ───────────────────────────────────────────────────────────

    @Override
    public StrategyDecision evaluate(StrategyInput input) {
        String ttf = p.trendTimeframe(), stf = p.signalTimeframe();
        MarketSnapshot t = input.get(ttf);
        MarketSnapshot s = input.get(stf);

        Map<String, DataQuality> quality = new LinkedHashMap<>();
        if (t != null) quality.put(ttf, t.quality());
        if (s != null) quality.put(stf, s.quality());

        // 1. Data quality gate
        List<String> dataProblems = new ArrayList<>();
        for (String tf : List.of(ttf, stf)) {
            MarketSnapshot m = input.get(tf);
            if (m == null) {
                dataProblems.add(tf + " UNAVAILABLE: no snapshot provided");
            } else if (!m.quality().valid()) {
                dataProblems.add(tf + " " + m.quality().status() + ": " + String.join("; ", m.quality().reasons()));
            }
        }
        if (dataProblems.isEmpty()) {
            dataProblems.addAll(missingIndicators(t, s));
        }
        if (!dataProblems.isEmpty()) {
            List<Check> checks = List.of(new Check("data-quality", false, String.join(" | ", dataProblems)));
            return decision(input, Status.DATA_NOT_VALID, Direction.NONE, Trend.UNKNOWN, null, null, null, null,
                    Map.of(), candles(t, s), quality, checks, dataProblems);
        }

        List<Check> checks = new ArrayList<>();
        checks.add(new Check("data-quality", true, ttf + " " + t.bars().size() + " and " + stf + " " + s.bars().size()
                + " completed bars, fresh, timestamps consistent"));
        Map<String, BigDecimal> ind = new LinkedHashMap<>();

        // 2. Trend
        String fastKey = IndicatorSpec.ema(p.trendFastEma()), slowKey = IndicatorSpec.ema(p.trendSlowEma());
        BigDecimal tClose = t.last().close();
        BigDecimal fast = t.value(fastKey, 0), slow = t.value(slowKey, 0);
        BigDecimal slope = fast.subtract(t.value(fastKey, p.trendSlopeBars()), MC);
        ind.put(ttf + ".close", tClose);
        ind.put(ttf + "." + fastKey, fast);
        ind.put(ttf + "." + slowKey, slow);
        ind.put(ttf + "." + fastKey + "_slope_" + p.trendSlopeBars(), slope);

        Trend trend;
        if (tClose.compareTo(fast) > 0 && fast.compareTo(slow) > 0 && slope.signum() > 0) {
            trend = Trend.BULLISH;
        } else if (tClose.compareTo(fast) < 0 && fast.compareTo(slow) < 0 && slope.signum() < 0) {
            trend = Trend.BEARISH;
        } else {
            trend = Trend.NEUTRAL;
        }
        String trendDetail = ttf + " close " + f(tClose) + ", " + fastKey + " " + f(fast) + ", " + slowKey + " " + f(slow)
                + ", " + fastKey + " change over " + p.trendSlopeBars() + " bars " + f(slope) + " -> " + trend;
        checks.add(new Check("trend", trend != Trend.NEUTRAL, trendDetail));

        BigDecimal sClose = s.last().close();
        String pbKey = IndicatorSpec.ema(p.pullbackEma()), rsiKey = IndicatorSpec.rsi(p.rsiPeriod()), atrKey = IndicatorSpec.atr(p.atrPeriod());
        BigDecimal pbEma = s.value(pbKey, 0), rsi = s.value(rsiKey, 0), rsiPrev = s.value(rsiKey, 1), atr = s.value(atrKey, 0);
        ind.put(stf + ".close", sClose);
        ind.put(stf + "." + pbKey, pbEma);
        ind.put(stf + "." + rsiKey, rsi);
        ind.put(stf + "." + rsiKey + "_prev", rsiPrev);
        ind.put(stf + "." + atrKey, atr);

        if (trend == Trend.NEUTRAL) {
            return noTrade(input, trend, ind, t, s, quality, checks);
        }
        boolean buy = trend == Trend.BULLISH;
        Direction dir = buy ? Direction.BUY : Direction.SELL;

        if (atr.signum() <= 0) {
            checks.add(new Check("volatility", false, stf + " " + atrKey + " is " + f(atr) + "; cannot size a stop"));
            return noTrade(input, trend, ind, t, s, quality, checks);
        }

        // 3. Most recent pullback episode before the confirmation bar (see findEpisode)
        BigDecimal tol = p.pullbackToleranceAtr().multiply(atr, MC);
        Episode ep = findEpisode(s, pbKey, buy, tol, p.pullbackLookbackBars());
        BigDecimal extreme = ep.extreme();
        checks.add(new Check("pullback", ep.problem() == null, ep.problem() == null
                ? stf + " episode " + ep.first().openTimeUtc() + " .. " + ep.last().openTimeUtc() + " (" + ep.bars() + " bar(s) with "
                  + (buy ? "low" : "high") + " within " + f(tol) + " = " + f(p.pullbackToleranceAtr()) + " ATR of " + pbKey
                  + "); structural " + (buy ? "low " : "high ") + f(extreme) + " from the episode to the confirmation bar only"
                : ep.problem()));

        // 4. Confirmation candle
        Bar last = s.last();
        boolean body = buy ? last.bullish() : last.bearish();
        boolean beyond = buy ? sClose.compareTo(pbEma) > 0 : sClose.compareTo(pbEma) < 0;
        checks.add(new Check("confirmation", body && beyond, stf + " bar " + last.openTimeUtc() + " open " + f(last.open())
                + " close " + f(sClose) + (body ? (buy ? " bullish" : " bearish") : (buy ? " not bullish" : " not bearish"))
                + ", close " + (beyond ? (buy ? "above " : "below ") : (buy ? "not above " : "not below ")) + pbKey + " " + f(pbEma)));

        // 5. RSI
        BigDecimal lo = buy ? p.rsiBuyMin() : p.rsiSellMin(), hi = buy ? p.rsiBuyMax() : p.rsiSellMax();
        boolean inRange = rsi.compareTo(lo) >= 0 && rsi.compareTo(hi) <= 0;
        boolean momentum = !p.requireRsiMomentum() || (buy ? rsi.compareTo(rsiPrev) > 0 : rsi.compareTo(rsiPrev) < 0);
        checks.add(new Check("rsi", inRange && momentum, rsiKey + " " + f(rsi) + (inRange ? " within " : " outside ") + f(lo) + ".." + f(hi)
                + (p.requireRsiMomentum() ? ", previous " + f(rsiPrev) + (momentum ? (buy ? " (rising)" : " (falling)")
                : (buy ? " (not rising)" : " (not falling)")) : "")));

        if (extreme == null) {
            return noTrade(input, trend, ind, t, s, quality, checks);
        }

        // 6. Risk: stop beyond the pullback extreme, bounded in ATR; target at R multiple
        int scale = Math.max(sClose.scale(), 0);
        BigDecimal structureStop = buy ? extreme.subtract(p.stopBufferAtr().multiply(atr, MC), MC)
                                       : extreme.add(p.stopBufferAtr().multiply(atr, MC), MC);
        BigDecimal dist = sClose.subtract(structureStop, MC).abs();
        BigDecimal minDist = p.minStopAtr().multiply(atr, MC), maxDist = p.maxStopAtr().multiply(atr, MC);
        boolean widened = dist.compareTo(minDist) < 0;
        if (widened) dist = minDist;
        boolean riskOk = dist.compareTo(maxDist) <= 0;
        BigDecimal sl = (buy ? sClose.subtract(dist, MC) : sClose.add(dist, MC))
                .setScale(scale, buy ? RoundingMode.FLOOR : RoundingMode.CEILING);          // rounded away from entry
        BigDecimal tp = (buy ? sClose.add(dist.multiply(p.rewardRiskRatio(), MC), MC) : sClose.subtract(dist.multiply(p.rewardRiskRatio(), MC), MC))
                .setScale(scale, buy ? RoundingMode.FLOOR : RoundingMode.CEILING);          // rounded toward entry
        BigDecimal risk = sClose.subtract(sl).abs();
        BigDecimal rr = risk.signum() == 0 ? BigDecimal.ZERO : tp.subtract(sClose).abs().divide(risk, 2, RoundingMode.DOWN);
        BigDecimal distAtr = dist.divide(atr, 2, RoundingMode.HALF_UP);
        ind.put(stf + ".stop_distance_atr", distAtr);
        checks.add(new Check("risk", riskOk, "pullback " + (buy ? "low " : "high ") + f(extreme) + ", stop distance " + f(dist)
                + " = " + f(distAtr) + " ATR" + (widened ? " (widened to the " + f(p.minStopAtr()) + " ATR minimum)" : "")
                + (riskOk ? " <= " : " > ") + f(p.maxStopAtr()) + " ATR maximum; SL " + f(sl) + " TP " + f(tp) + " R:R " + f(rr)));

        boolean all = checks.stream().allMatch(Check::passed);
        if (!all) {
            return noTrade(input, trend, ind, t, s, quality, checks);
        }
        // Hints for the quote-aware preparer: it recomputes TP from the live entry and re-checks the maximum stop.
        ind.put(RISK_REWARD_RISK_TARGET, p.rewardRiskRatio());
        ind.put(RISK_MAX_STOP_DISTANCE, maxDist);
        List<String> reasons = new ArrayList<>();
        reasons.add(dir + " candidate: all " + checks.size() + " rules passed.");
        checks.forEach(c -> reasons.add(c.name() + ": " + c.detail()));
        return decision(input, Status.CANDIDATE, dir, trend, sClose, sl, tp, rr, ind, candles(t, s), quality, checks, reasons);
    }

    // ── pullback episode ─────────────────────────────────────────────────────

    /**
     * @param startBack bars back (from the latest completed bar) of the episode's first bar
     * @param endBack   bars back of the episode's last bar (&gt;= 1: always before the confirmation bar)
     * @param extreme   lowest low (BUY) / highest high (SELL) from the episode's first bar to the confirmation bar
     * @param problem   null when a valid episode was found, otherwise why not
     */
    private record Episode(int startBack, int endBack, Bar first, Bar last, BigDecimal extreme, String problem) {
        int bars() {
            return startBack - endBack + 1;
        }

        static Episode none(String problem) {
            return new Episode(-1, -1, null, null, null, problem);
        }
    }

    /**
     * Find the most recent pullback episode. Definitions (back = bars before the latest completed bar, which is the
     * confirmation bar at back 0; N = {@code pullbackLookbackBars}):
     * <ul>
     *   <li>A bar TOUCHES when its low (BUY) is at or below EMA + tolerance, or its high (SELL) is at or above
     *       EMA - tolerance, using that bar's own EMA value and the latest ATR for the tolerance.</li>
     *   <li>The episode ENDS at the most recent touching bar among back 1..N-1. The confirmation bar may touch as well,
     *       but a touch by the confirmation bar alone is not a pullback.</li>
     *   <li>The episode STARTS at the oldest bar of the contiguous run of touching bars ending there. If that run
     *       reaches the oldest bar of the window (back N-1), the bar before the window (back N) must exist, have an EMA
     *       value and not touch; otherwise the episode start is unknown and the setup is rejected as ambiguous.</li>
     *   <li>The structural extreme is taken over the bars from the episode start to the confirmation bar inclusive.
     *       Older bars, including earlier separate episodes, are ignored.</li>
     * </ul>
     */
    private Episode findEpisode(MarketSnapshot s, String key, boolean buy, BigDecimal tol, int window) {
        int n = s.bars().size();
        int end = -1;
        for (int back = 1; back < window && back < n; back++) {
            if (touches(s, key, back, buy, tol)) {
                end = back;
                break;
            }
        }
        if (end < 0) {
            boolean confirmationTouch = touches(s, key, 0, buy, tol);
            return Episode.none("no " + s.timeframe() + " " + (buy ? "low" : "high") + " within " + f(tol) + " of " + key
                    + " in the " + (window - 1) + " completed bars before the confirmation bar"
                    + (confirmationTouch ? " (only the confirmation bar touched: not a pullback)" : ""));
        }
        int start = end;
        while (start + 1 < window && start + 1 < n && touches(s, key, start + 1, buy, tol)) {
            start++;
        }
        if (start == window - 1) {
            int before = window;
            if (before >= n || s.value(key, before) == null) {
                return Episode.none("pullback episode reaches the start of the " + window + "-bar window and the bar before it"
                        + " is unavailable or has no " + key + ": episode start unknown, rejected as ambiguous");
            }
            if (touches(s, key, before, buy, tol)) {
                return Episode.none("pullback episode started before the " + window + "-bar window (still touching " + key
                        + " " + before + " bars back): incomplete episode, rejected as ambiguous");
            }
        }
        BigDecimal extreme = null;
        for (int back = start; back >= 0; back--) {
            Bar b = s.bars().get(n - 1 - back);
            BigDecimal v = buy ? b.low() : b.high();
            extreme = extreme == null ? v : (buy ? extreme.min(v) : extreme.max(v));
        }
        return new Episode(start, end, s.bars().get(n - 1 - start), s.bars().get(n - 1 - end), extreme, null);
    }

    private static boolean touches(MarketSnapshot s, String key, int back, boolean buy, BigDecimal tol) {
        Bar b = s.bars().get(s.bars().size() - 1 - back);
        BigDecimal e = s.value(key, back);
        if (e == null) {
            return false;
        }
        return buy ? b.low().compareTo(e.add(tol, MC)) <= 0 : b.high().compareTo(e.subtract(tol, MC)) >= 0;
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private List<String> missingIndicators(MarketSnapshot t, MarketSnapshot s) {
        List<String> missing = new ArrayList<>();
        need(missing, t, IndicatorSpec.ema(p.trendFastEma()), 0);
        need(missing, t, IndicatorSpec.ema(p.trendFastEma()), p.trendSlopeBars());
        need(missing, t, IndicatorSpec.ema(p.trendSlowEma()), 0);
        for (int back = 0; back < p.pullbackLookbackBars(); back++) {
            need(missing, s, IndicatorSpec.ema(p.pullbackEma()), back);
        }
        need(missing, s, IndicatorSpec.rsi(p.rsiPeriod()), 0);
        need(missing, s, IndicatorSpec.rsi(p.rsiPeriod()), 1);
        need(missing, s, IndicatorSpec.atr(p.atrPeriod()), 0);
        if (s.bars().size() < p.pullbackLookbackBars()) {
            missing.add(s.timeframe() + " INSUFFICIENT: fewer bars than the pullback window");
        }
        return missing;
    }

    private static void need(List<String> missing, MarketSnapshot m, String key, int back) {
        if (m.value(key, back) == null) {
            missing.add(m.timeframe() + " INSUFFICIENT: " + key + " undefined " + back + " bar(s) before the latest completed bar");
        }
    }

    private StrategyDecision noTrade(StrategyInput in, Trend trend, Map<String, BigDecimal> ind, MarketSnapshot t, MarketSnapshot s,
                                     Map<String, DataQuality> quality, List<Check> checks) {
        List<String> reasons = new ArrayList<>();
        checks.stream().filter(c -> !c.passed()).forEach(c -> reasons.add(c.name() + " failed: " + c.detail()));
        return decision(in, Status.NO_TRADE, Direction.NONE, trend, null, null, null, null, ind, candles(t, s), quality, checks, reasons);
    }

    private StrategyDecision decision(StrategyInput in, Status status, Direction dir, Trend trend, BigDecimal entry, BigDecimal sl,
                                      BigDecimal tp, BigDecimal rr, Map<String, BigDecimal> ind, Map<String, CandleRef> candles,
                                      Map<String, DataQuality> quality, List<Check> checks, List<String> reasons) {
        return new StrategyDecision(ID, version(), in.symbol(), p.signalTimeframe(), status, dir, trend, entry, sl, tp, rr,
                ind, candles, quality, checks, reasons, in.evaluatedAt());
    }

    private Map<String, CandleRef> candles(MarketSnapshot t, MarketSnapshot s) {
        Map<String, CandleRef> m = new LinkedHashMap<>();
        if (t != null && !t.bars().isEmpty()) m.put(t.timeframe(), CandleRef.of(t.last()));
        if (s != null && !s.bars().isEmpty()) m.put(s.timeframe(), CandleRef.of(s.last()));
        return m;
    }

    private static String f(BigDecimal v) {
        if (v == null) return "n/a";
        return v.setScale(6, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString();
    }
}
