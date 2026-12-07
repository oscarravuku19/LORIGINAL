package com.loriginal.lft.strategies.scan;

import com.loriginal.lft.strategies.StrategyFixtures;
import com.loriginal.lft.strategies.StrategyFixtures.H1;
import com.loriginal.lft.strategies.data.MarketSnapshotProvider;
import com.loriginal.lft.strategies.engine.DataQuality;
import com.loriginal.lft.strategies.engine.DataStatus;
import com.loriginal.lft.strategies.engine.MarketSnapshot;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.StrategyDecision.Status;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackParameters;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackStrategy;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Multi-instrument scanning on SYNTHETIC fixtures: each data status maps to the right outcome; one failure never stops the scan. */
class StrategyScanServiceTest {

    private final List<String> requested = new ArrayList<>();

    /** EURUSD: BUY fixture. GBPUSD: SELL fixture. USDJPY: stale H1. XAUUSD: unavailable. BADSYM: provider defect. */
    private final MarketSnapshotProvider provider = (symbol, req, now) -> {
        requested.add(symbol + "/" + req.timeframe() + "/" + req.barsToFetch());
        boolean h4 = req.timeframe().equals("H4");
        return switch (symbol) {
            case "EURUSD" -> h4 ? StrategyFixtures.h4(true, "1.10500") : H1.buy().snapshot();
            case "GBPUSD" -> h4 ? StrategyFixtures.h4(false, "1.17500") : H1.sell().snapshot();
            case "USDJPY" -> h4 ? StrategyFixtures.h4(true, "1.10500")
                    : H1.buy().snapshot(new DataQuality(DataStatus.STALE, 40, 0, null, null, now, List.of("closed")));
            case "BADSYM" -> throw new IllegalStateException("simulated defect");
            default -> MarketSnapshot.notValid(symbol, req.timeframe(), DataQuality.of(DataStatus.UNAVAILABLE, now, "no bars returned"));
        };
    };

    private final StrategyScanService service = new StrategyScanService(
            List.of(new TrendPullbackStrategy(TrendPullbackParameters.defaults())), provider, StrategyScanProperties.defaults(),
            Clock.fixed(StrategyFixtures.NOW, ZoneOffset.UTC));

    @Test
    void scanEvaluatesEveryInstrumentAndSeparatesCandidates() {
        ScanReport r = service.scan(TrendPullbackStrategy.ID, List.of("eurusd", "GBPUSD", "USDJPY", "XAUUSD", "BADSYM"));

        assertThat(r.symbols()).containsExactly("EURUSD", "GBPUSD", "USDJPY", "XAUUSD", "BADSYM");
        assertThat(r.results()).extracting(StrategyDecision::status)
                .containsExactly(Status.CANDIDATE, Status.CANDIDATE, Status.DATA_NOT_VALID, Status.DATA_NOT_VALID, Status.ERROR);
        assertThat(r.candidates()).extracting(StrategyDecision::symbol).containsExactly("EURUSD", "GBPUSD");
        assertThat(r.candidates()).extracting(d -> d.direction().name()).containsExactly("BUY", "SELL");
        assertThat(r.statusCounts()).containsEntry("CANDIDATE", 2L).containsEntry("DATA_NOT_VALID", 2L)
                .containsEntry("ERROR", 1L).containsEntry("NO_TRADE", 0L);
        assertThat(r.results().get(3).reasons()).anyMatch(s -> s.startsWith("H4 UNAVAILABLE"));
        assertThat(r.results().get(4).reasons().getFirst()).contains("simulated defect");
        assertThat(r.completedAt()).isEqualTo(StrategyFixtures.NOW);
        assertThat(service.latest(TrendPullbackStrategy.ID)).contains(r);
        assertThat(requested).contains("EURUSD/H4/300", "EURUSD/H1/200");
    }

    @Test
    void defaultSymbolsIncludeForexAndGold() {
        ScanReport r = service.scan(TrendPullbackStrategy.ID, null);
        assertThat(r.symbols()).containsExactly("EURUSD", "GBPUSD", "USDJPY", "USDCHF", "USDCAD", "AUDUSD", "NZDUSD", "XAUUSD");
    }

    @Test
    void invalidRequestsAreRejected() {
        assertThatThrownBy(() -> service.scan("nope", null)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown strategy");
        assertThatThrownBy(() -> service.scan(TrendPullbackStrategy.ID, List.of("EUR/USD"))).isInstanceOf(IllegalArgumentException.class);
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 31; i++) many.add("SYM" + i);
        assertThatThrownBy(() -> service.scan(TrendPullbackStrategy.ID, many)).hasMessageContaining("At most 30");
    }

    @Test
    void singleEvaluationIsNotStored() {
        assertThat(service.evaluate(TrendPullbackStrategy.ID, "EURUSD").status()).isEqualTo(Status.CANDIDATE);
        assertThat(service.latest(TrendPullbackStrategy.ID)).isEmpty();
    }
}
