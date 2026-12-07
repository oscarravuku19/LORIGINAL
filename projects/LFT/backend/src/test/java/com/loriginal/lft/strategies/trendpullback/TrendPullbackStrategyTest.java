package com.loriginal.lft.strategies.trendpullback;

import com.loriginal.lft.strategies.StrategyFixtures;
import com.loriginal.lft.strategies.StrategyFixtures.H1;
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
}
