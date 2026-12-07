package com.loriginal.lft.risk;

import com.loriginal.lft.risk.api.TradeIntent;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.StrategyDecision.CandleRef;
import com.loriginal.lft.strategies.engine.StrategyDecision.Direction;
import com.loriginal.lft.strategies.engine.StrategyDecision.Status;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TradeIntentsTest {

    private static final Instant OPEN = Instant.parse("2026-12-09T09:00:00Z");
    private static final Instant CLOSE = Instant.parse("2026-12-09T10:00:00Z");

    private static StrategyDecision decision(Status status, Direction dir, String entry, String sl, String tp,
                                             Map<String, CandleRef> candles) {
        return new StrategyDecision("trend-pullback-v1", "1.0", "EURUSD", "H1", status, dir,
                StrategyDecision.Trend.BULLISH, entry == null ? null : new BigDecimal(entry),
                sl == null ? null : new BigDecimal(sl), tp == null ? null : new BigDecimal(tp), new BigDecimal("2"),
                Map.of(), candles, Map.of(), List.of(), List.of(), CLOSE);
    }

    private static Map<String, CandleRef> h1() {
        BigDecimal p = new BigDecimal("1.1");
        return Map.of("H1", new CandleRef(OPEN, CLOSE, 1L, p, p, p, p),
                "H4", new CandleRef(OPEN.minusSeconds(10_000), OPEN.minusSeconds(100), 2L, p, p, p, p));
    }

    @Test
    void buildsIntentFromCandidateUsingSignalTimeframeCandle() {
        TradeIntent i = TradeIntents.fromCandidate(
                decision(Status.CANDIDATE, Direction.SELL, "1.10000", "1.10200", "1.09600", h1()), "cand-42");

        assertThat(i.strategyId()).isEqualTo("trend-pullback-v1");
        assertThat(i.strategyVersion()).isEqualTo("1.0");
        assertThat(i.candidateRef()).isEqualTo("cand-42");
        assertThat(i.symbol()).isEqualTo("EURUSD");
        assertThat(i.side()).isEqualTo(TradeIntent.Side.SELL);
        assertThat(i.entryReference()).isEqualByComparingTo("1.10000");
        assertThat(i.stopLoss()).isEqualByComparingTo("1.10200");
        assertThat(i.takeProfit()).isEqualByComparingTo("1.09600");
        assertThat(i.signalBarCloseUtc()).isEqualTo(CLOSE);
        assertThat(TradeIntents.fromCandidate(
                decision(Status.CANDIDATE, Direction.BUY, "1.1", "1.09", "1.12", h1()), "c").side())
                .isEqualTo(TradeIntent.Side.BUY);
    }

    @Test
    void onlyCandidatesWithDirectionAndPricesAreAccepted() {
        for (Status s : List.of(Status.NO_TRADE, Status.DATA_NOT_VALID, Status.ERROR)) {
            assertThatThrownBy(() -> TradeIntents.fromCandidate(
                    decision(s, Direction.BUY, "1.1", "1.09", "1.12", h1()), "c"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("CANDIDATE");
        }
        assertThatThrownBy(() -> TradeIntents.fromCandidate(
                decision(Status.CANDIDATE, Direction.NONE, "1.1", "1.09", "1.12", h1()), "c"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TradeIntents.fromCandidate(
                decision(Status.CANDIDATE, Direction.BUY, null, "1.09", "1.12", h1()), "c"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TradeIntents.fromCandidate(
                decision(Status.CANDIDATE, Direction.BUY, "1.1", null, "1.12", h1()), "c"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TradeIntents.fromCandidate(
                decision(Status.CANDIDATE, Direction.BUY, "1.1", "1.09", null, h1()), "c"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requiresSignalCandleAndCandidateRef() {
        assertThatThrownBy(() -> TradeIntents.fromCandidate(
                decision(Status.CANDIDATE, Direction.BUY, "1.1", "1.09", "1.12", Map.of()), "c"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("H1");
        assertThatThrownBy(() -> TradeIntents.fromCandidate(
                decision(Status.CANDIDATE, Direction.BUY, "1.1", "1.09", "1.12", h1()), " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TradeIntents.fromCandidate(null, "c")).isInstanceOf(IllegalArgumentException.class);
    }
}
