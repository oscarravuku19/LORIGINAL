package com.loriginal.lft.strategies.trendpullback;

import com.loriginal.lft.strategies.StrategyFixtures;
import com.loriginal.lft.strategies.StrategyFixtures.H1;
import com.loriginal.lft.strategies.engine.Bar;
import com.loriginal.lft.strategies.engine.DataQuality;
import com.loriginal.lft.strategies.engine.DataStatus;
import com.loriginal.lft.strategies.engine.MarketSnapshot;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.StrategyDecision.Check;
import com.loriginal.lft.strategies.engine.StrategyDecision.Direction;
import com.loriginal.lft.strategies.engine.StrategyDecision.Status;
import com.loriginal.lft.strategies.engine.StrategyDecision.Trend;
import com.loriginal.lft.strategies.engine.StrategyInput;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.loriginal.lft.strategies.StrategyFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Strategy rules on deterministic SYNTHETIC fixtures (see {@link StrategyFixtures}). No I/O. */
class TrendPullbackStrategyTest {

    private final TrendPullbackStrategy strategy = new TrendPullbackStrategy(TrendPullbackParameters.defaults());

    private StrategyDecision eval(MarketSnapshot h4, MarketSnapshot h1) {
        Map<String, MarketSnapshot> m = new HashMap<>();
        if (h4 != null) m.put("H4", h4);
        if (h1 != null) m.put("H1", h1);
        return strategy.evaluate(new StrategyInput("EURUSD", m, NOW));
    }

    private static Check check(StrategyDecision d, String name) {
        return d.checks().stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
    }

    // ── candidates ─────────────────────────────────────────────────────────

    @Test
    void buyCandidateWithLevelsIndicatorsTimestampsAndReasons() {
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), H1.buy().snapshot());

        assertThat(d.status()).isEqualTo(Status.CANDIDATE);
        assertThat(d.direction()).isEqualTo(Direction.BUY);
        assertThat(d.trend()).isEqualTo(Trend.BULLISH);
        assertThat(d.symbol()).isEqualTo("EURUSD");
        assertThat(d.signalTimeframe()).isEqualTo("H1");
        assertThat(d.entryReference()).isEqualByComparingTo("1.10250");
        assertThat(d.stopLoss()).isEqualByComparingTo("1.09985");   // pullback low 1.10010 - 0.25 ATR
        assertThat(d.takeProfit()).isEqualByComparingTo("1.10780"); // entry + 2 x 0.00265
        assertThat(d.riskReward()).isEqualByComparingTo("2.00");
        assertThat(d.indicators()).containsKeys("H4.EMA_50", "H4.EMA_200", "H1.EMA_20", "H1.RSI_14", "H1.ATR_14");
        assertThat(d.indicators().get("H1.RSI_14")).isEqualByComparingTo("55");
        assertThat(d.candles().get("H1").openTimeUtc()).isEqualTo(StrategyFixtures.H1_LAST_OPEN);
        assertThat(d.candles().get("H4").closeTimeUtc()).isEqualTo(java.time.Instant.parse("2026-12-07T10:00:00Z"));
        assertThat(d.dataQuality()).allSatisfy((tf, q) -> assertThat(q.status()).isEqualTo(DataStatus.VALID));
        assertThat(d.checks()).extracting(Check::name)
                .containsExactly("data-quality", "trend", "pullback", "confirmation", "rsi", "risk");
        assertThat(d.checks()).allMatch(Check::passed);
        assertThat(d.reasons().getFirst()).contains("BUY candidate");
    }

    @Test
    void sellCandidateMirrorsTheRules() {
        StrategyDecision d = eval(StrategyFixtures.h4(false, "1.17500"), H1.sell().snapshot());

        assertThat(d.status()).isEqualTo(Status.CANDIDATE);
        assertThat(d.direction()).isEqualTo(Direction.SELL);
        assertThat(d.trend()).isEqualTo(Trend.BEARISH);
        assertThat(d.entryReference()).isEqualByComparingTo("1.09750");
        assertThat(d.stopLoss()).isEqualByComparingTo("1.10015");   // pullback high 1.09990 + 0.25 ATR
        assertThat(d.takeProfit()).isEqualByComparingTo("1.09220");
        assertThat(d.riskReward()).isEqualByComparingTo("2.00");
    }

    @Test
    void tightStructureStopIsWidenedToTheMinimumAtr() {
        H1 f = H1.buy();
        f.atr = "0.00400"; // structure distance 0.00340 = 0.85 ATR < 1.0 ATR minimum
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());

        assertThat(d.status()).isEqualTo(Status.CANDIDATE);
        assertThat(d.stopLoss()).isEqualByComparingTo("1.09850");
        assertThat(d.takeProfit()).isEqualByComparingTo("1.11050");
        assertThat(check(d, "risk").detail()).contains("widened");
    }

    @Test
    void evaluationIsDeterministic() {
        StrategyDecision a = eval(StrategyFixtures.h4(true, "1.10500"), H1.buy().snapshot());
        StrategyDecision b = eval(StrategyFixtures.h4(true, "1.10500"), H1.buy().snapshot());
        assertThat(a).isEqualTo(b);
    }

    // ── NO TRADE ───────────────────────────────────────────────────────────

    @Test
    void neutralTrendIsNoTrade() {
        // close 1.09500 below the rising EMA50 (1.10090): not aligned
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.09500"), H1.buy().snapshot());

        assertThat(d.status()).isEqualTo(Status.NO_TRADE);
        assertThat(d.direction()).isEqualTo(Direction.NONE);
        assertThat(d.trend()).isEqualTo(Trend.NEUTRAL);
        assertThat(d.entryReference()).isNull();
        assertThat(d.stopLoss()).isNull();
        assertThat(d.reasons()).singleElement().asString().startsWith("trend failed").contains("NEUTRAL");
    }

    @Test
    void missingPullbackIsNoTrade() {
        H1 f = H1.buy().pullback("1.10200", "1.10300", "1.10150", "1.10250");
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());

        assertThat(d.status()).isEqualTo(Status.NO_TRADE);
        assertThat(d.trend()).isEqualTo(Trend.BULLISH);
        assertThat(check(d, "pullback").passed()).isFalse();
        assertThat(d.reasons()).anyMatch(r -> r.startsWith("pullback failed"));
    }

    @Test
    void bearishConfirmationBarIsNoTradeForABuy() {
        H1 f = H1.buy().last("1.10270", "1.10280", "1.10060", "1.10250");
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());

        assertThat(d.status()).isEqualTo(Status.NO_TRADE);
        assertThat(check(d, "confirmation").passed()).isFalse();
        assertThat(check(d, "confirmation").detail()).contains("not bullish");
    }

    @Test
    void rsiOutsideTheBuyRangeIsNoTrade() {
        H1 f = H1.buy();
        f.rsiLast = "75";
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());
        assertThat(d.status()).isEqualTo(Status.NO_TRADE);
        assertThat(check(d, "rsi").detail()).contains("outside 40..70");
    }

    @Test
    void rsiNotRisingIsNoTradeWhenMomentumIsRequired() {
        H1 f = H1.buy();
        f.rsiLast = "47";
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());
        assertThat(d.status()).isEqualTo(Status.NO_TRADE);
        assertThat(check(d, "rsi").detail()).contains("not rising");
    }

    @Test
    void stopWiderThanTheMaximumAtrIsNoTrade() {
        H1 f = H1.buy();
        f.atr = "0.00050"; // distance 0.002525 = 5.05 ATR > 3.0
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());

        assertThat(d.status()).isEqualTo(Status.NO_TRADE);
        assertThat(check(d, "risk").passed()).isFalse();
        assertThat(check(d, "risk").detail()).contains("> 3 ATR maximum");
        assertThat(d.stopLoss()).isNull();
    }

    @Test
    void zeroAtrIsNoTrade() {
        H1 f = H1.buy();
        f.atr = "0";
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());
        assertThat(d.status()).isEqualTo(Status.NO_TRADE);
        assertThat(check(d, "volatility").passed()).isFalse();
    }

    // ── data not valid: never a signal ─────────────────────────────────────

    @Test
    void staleSignalTimeframeIsDataNotValid() {
        DataQuality stale = new DataQuality(DataStatus.STALE, 40, 0, StrategyFixtures.H1_LAST_OPEN,
                StrategyFixtures.H1_LAST_OPEN.plusSeconds(3600), NOW, List.of("latest completed bar closed at ..."));
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), H1.buy().snapshot(stale));

        assertThat(d.status()).isEqualTo(Status.DATA_NOT_VALID);
        assertThat(d.direction()).isEqualTo(Direction.NONE);
        assertThat(d.trend()).isEqualTo(Trend.UNKNOWN);
        assertThat(d.entryReference()).isNull();
        assertThat(d.reasons()).singleElement().asString().startsWith("H1 STALE");
        assertThat(d.checks()).singleElement().satisfies(c -> assertThat(c.passed()).isFalse());
    }

    @Test
    void unavailableTrendTimeframeIsDataNotValid() {
        StrategyDecision d = eval(null, H1.buy().snapshot());
        assertThat(d.status()).isEqualTo(Status.DATA_NOT_VALID);
        assertThat(d.reasons()).anyMatch(r -> r.startsWith("H4 UNAVAILABLE"));
    }

    @Test
    void invalidAndInsufficientSnapshotsAreDataNotValidWithEveryReason() {
        MarketSnapshot h4 = MarketSnapshot.notValid("EURUSD", "H4", DataQuality.of(DataStatus.INVALID, NOW, "raw 1796630460 is not aligned"));
        MarketSnapshot h1 = MarketSnapshot.notValid("EURUSD", "H1", DataQuality.of(DataStatus.INSUFFICIENT, NOW, "12 completed bars, at least 25 required"));
        StrategyDecision d = eval(h4, h1);

        assertThat(d.status()).isEqualTo(Status.DATA_NOT_VALID);
        assertThat(d.reasons()).containsExactly("H4 INVALID: raw 1796630460 is not aligned",
                "H1 INSUFFICIENT: 12 completed bars, at least 25 required");
        assertThat(d.candles()).isEmpty();
    }

    @Test
    void indicatorUndefinedAtTheLatestBarIsDataNotValid() {
        H1 f = H1.buy();
        f.rsiLastNull = true;
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());
        assertThat(d.status()).isEqualTo(Status.DATA_NOT_VALID);
        assertThat(d.reasons()).anyMatch(r -> r.contains("RSI_14 undefined 0 bar(s) before"));
    }

    // ── parameters ─────────────────────────────────────────────────────────

    @Test
    void requirementsFollowTheParameters() {
        assertThat(strategy.requirements()).satisfiesExactly(
                h4 -> {
                    assertThat(h4.timeframe()).isEqualTo("H4");
                    assertThat(h4.minBars()).isEqualTo(205);
                    assertThat(h4.indicators().keys()).containsExactly("EMA_50", "EMA_200");
                },
                h1 -> {
                    assertThat(h1.timeframe()).isEqualTo("H1");
                    assertThat(h1.minBars()).isEqualTo(25);
                    assertThat(h1.indicators().keys()).containsExactly("EMA_20", "RSI_14", "ATR_14");
                });
        assertThat(strategy.parameters()).containsEntry("trendFastEma", 50).containsEntry("rewardRiskRatio", new BigDecimal("2.0"));
    }

    @Test
    void invalidParametersAreRejected() {
        TrendPullbackParameters p = TrendPullbackParameters.defaults();
        assertThatThrownBy(() -> new TrendPullbackParameters(p.trendTimeframe(), p.signalTimeframe(), 200, 50, 5, 20, 5,
                p.pullbackToleranceAtr(), 14, p.rsiBuyMin(), p.rsiBuyMax(), p.rsiSellMin(), p.rsiSellMax(), true, 14,
                p.stopBufferAtr(), p.minStopAtr(), p.maxStopAtr(), p.rewardRiskRatio(), 300, 200))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("trendFastEma");
        assertThatThrownBy(() -> new TrendPullbackParameters(p.trendTimeframe(), p.signalTimeframe(), 50, 200, 5, 20, 5,
                p.pullbackToleranceAtr(), 14, p.rsiBuyMin(), p.rsiBuyMax(), p.rsiSellMin(), p.rsiSellMax(), true, 14,
                p.stopBufferAtr(), new BigDecimal("2"), new BigDecimal("1"), p.rewardRiskRatio(), 300, 200))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("minStopAtr");
        assertThatThrownBy(() -> new TrendPullbackParameters(p.trendTimeframe(), p.signalTimeframe(), 50, 200, 5, 20, 5,
                p.pullbackToleranceAtr(), 14, p.rsiBuyMin(), p.rsiBuyMax(), p.rsiSellMin(), p.rsiSellMax(), true, 14,
                p.stopBufferAtr(), p.minStopAtr(), p.maxStopAtr(), p.rewardRiskRatio(), 100, 200))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("trendBarsToFetch");
    }

    // ── pullback episodes (requirement B) ─────────────────────────────────

    /**
     * A deep low from an OLDER, separate episode (3 bars back, separated by a non-touching bar) must NOT set
     * the structural stop: the episode ends at the most recent touch (back 1) and the extreme comes from that
     * episode and the confirmation bar only.
     */
    @Test
    void olderUnrelatedDeepLowIsIgnored() {
        H1 f = H1.buy();
        f.at(3, "1.09900", "1.10000", "1.09990", "1.09995");   // deep low, but a SEPARATE older episode
        f.at(2, "1.10150", "1.10200", "1.10140", "1.10160");   // does not touch: separates the episodes
        f.at(1, "1.10100", "1.10200", "1.10010", "1.10180");   // the most recent touch
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());

        assertThat(d.status()).isEqualTo(Status.CANDIDATE);
        // extreme 1.10010 (episode back 1 + confirmation), NOT the 1.09990 deep low 3 bars back
        assertThat(d.stopLoss()).isEqualByComparingTo("1.09985");
        assertThat(check(d, "pullback").detail()).contains("episode").contains("1.1001");
    }

    /** Touches on consecutive bars form ONE episode; the extreme spans all of its bars. */
    @Test
    void multipleConsecutiveTouchesFormOneEpisode() {
        H1 f = H1.buy();
        f.at(3, "1.10050", "1.10200", "1.10020", "1.10100");   // consecutive touch immediately before the default back-2 touch
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());

        assertThat(d.status()).isEqualTo(Status.CANDIDATE);
        assertThat(d.stopLoss()).isEqualByComparingTo("1.09985");   // extreme still the 1.10010 pullback low
        assertThat(check(d, "pullback").detail()).contains("2 bar(s)");
    }

    /** A touch by the confirmation bar alone is not a pullback. */
    @Test
    void confirmationBarTouchAloneIsNotAPullback() {
        H1 f = H1.buy().pullback("1.10200", "1.10300", "1.10150", "1.10250");   // remove the window touch
        f.last("1.10100", "1.10280", "1.10010", "1.10250");                      // confirmation bar touches
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());

        assertThat(d.status()).isEqualTo(Status.NO_TRADE);
        assertThat(check(d, "pullback").passed()).isFalse();
        assertThat(check(d, "pullback").detail()).contains("only the confirmation bar touched");
    }

    /** An episode still touching at the start of the window is ambiguous and rejected. */
    @Test
    void episodeReachingPastTheWindowStartIsAmbiguous() {
        H1 f = H1.buy();
        for (int back = 1; back <= 5; back++) {
            f.at(back, "1.10050", "1.10200", "1.10020", "1.10100");   // touches at backs 1..5
        }
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());

        assertThat(d.status()).isEqualTo(Status.NO_TRADE);
        assertThat(check(d, "pullback").passed()).isFalse();
        assertThat(check(d, "pullback").detail()).containsAnyOf("started before", "unavailable or has no EMA_20",
                "incomplete episode");
    }

    /** The window edge itself is fine when the bar before it exists and does not touch. */
    @Test
    void episodeTouchingTheWholeWindowButBoundedIsAccepted() {
        H1 f = H1.buy();
        for (int back = 1; back <= 4; back++) {
            f.at(back, "1.10050", "1.10200", "1.10020", "1.10100");   // backs 1..4 touch, back 5 does not
        }
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());

        assertThat(d.status()).isEqualTo(Status.CANDIDATE);
        assertThat(check(d, "pullback").detail()).contains("4 bar(s)");
    }

    /** Fewer bars than the pullback window is DATA_NOT_VALID, never a signal. */
    @Test
    void fewerBarsThanThePullbackWindowIsDataNotValid() {
        H1 full = H1.buy();
        List<Bar> shortBars = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            String[] x = full.ohlc.get(StrategyFixtures.H1_BARS - 4 + i);
            shortBars.add(StrategyFixtures.bar(StrategyFixtures.H1_LAST_OPEN.minusSeconds(3600L * (3 - i)), 3600,
                    x[0], x[1], x[2], x[3]));
        }
        Map<String, List<BigDecimal>> ind = new HashMap<>();
        ind.put("EMA_20", java.util.Collections.nCopies(4, new BigDecimal("1.10000")));
        ind.put("RSI_14", java.util.Arrays.asList(null, new BigDecimal("50"), new BigDecimal("48"), new BigDecimal("55")));
        ind.put("ATR_14", java.util.Collections.nCopies(4, new BigDecimal("0.00100")));
        MarketSnapshot h1 = new MarketSnapshot("EURUSD", "H1", shortBars, ind,
                StrategyFixtures.valid(4, StrategyFixtures.H1_LAST_OPEN.minusSeconds(3 * 3600), 3600));
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), h1);

        assertThat(d.status()).isEqualTo(Status.DATA_NOT_VALID);
        assertThat(d.reasons()).anyMatch(r -> r.contains("fewer bars than the pullback window"));
    }

    /** A missing EMA value inside the episode window is DATA_NOT_VALID. */
    @Test
    void missingEmaInsideTheWindowIsDataNotValid() {
        H1 f = H1.buy();
        f.emaNullBacks.add(2);
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), f.snapshot());
        assertThat(d.status()).isEqualTo(Status.DATA_NOT_VALID);
        assertThat(d.reasons()).anyMatch(r -> r.contains("EMA_20 undefined 2 bar(s) before"));
    }

    /** The candidate publishes the preparation hints the quote-aware preparer needs. */
    @Test
    void candidatePublishesRewardRiskTargetAndMaxStopDistance() {
        StrategyDecision d = eval(StrategyFixtures.h4(true, "1.10500"), H1.buy().snapshot());
        assertThat(d.status()).isEqualTo(Status.CANDIDATE);
        assertThat(d.indicators().get(TrendPullbackStrategy.RISK_REWARD_RISK_TARGET)).isEqualByComparingTo("2.0");
        assertThat(d.indicators().get(TrendPullbackStrategy.RISK_MAX_STOP_DISTANCE)).isEqualByComparingTo("0.003");
    }
}
