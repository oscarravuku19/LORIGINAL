package com.loriginal.lft.strategies.scheduler;

import com.loriginal.lft.strategies.StrategyFixtures;
import com.loriginal.lft.strategies.StrategyFixtures.H1;
import com.loriginal.lft.strategies.lifecycle.CandidateLifecycleService;
import com.loriginal.lft.strategies.lifecycle.CandidateState;
import com.loriginal.lft.strategies.lifecycle.TradeCandidate;
import com.loriginal.lft.strategies.scan.StrategyScanProperties;
import com.loriginal.lft.strategies.scan.StrategyScanService;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackParameters;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackStrategy;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Scheduler orchestration on SYNTHETIC fixtures: candidates, duplicates, risk, overlap, market closure. Never executes. */
class AutoScanServiceTest {

    private final CandidateLifecycleService lifecycle = mock(CandidateLifecycleService.class);
    private final ScanRunRepository runs = mock(ScanRunRepository.class);

    private AutoScanService service(StrategyScanService scanner, Instant now, boolean auto) {
        return new AutoScanService(scanner, lifecycle, runs, new ScannerProperties(auto, "20 0 * * * *", TrendPullbackStrategy.ID,
                List.of("EURUSD", "XAUUSD"), true), Clock.fixed(now, ZoneOffset.UTC));
    }

    private StrategyScanService scanner(Instant now) {
        return new StrategyScanService(List.of(new TrendPullbackStrategy(TrendPullbackParameters.defaults())),
                (symbol, req, t) -> symbol.equals("EURUSD")
                        ? (req.timeframe().equals("H4") ? StrategyFixtures.h4(true, "1.10500") : H1.buy().snapshot())
                        : com.loriginal.lft.strategies.engine.MarketSnapshot.notValid(symbol, req.timeframe(),
                        com.loriginal.lft.strategies.engine.DataQuality.of(com.loriginal.lft.strategies.engine.DataStatus.STALE, t, "closed")),
                StrategyScanProperties.defaults(), Clock.fixed(now, ZoneOffset.UTC));
    }

    private static TradeCandidate tc(CandidateState s) {
        return new TradeCandidate(java.util.UUID.randomUUID(), "x", "1", "{}", "EURUSD", "H1", Instant.EPOCH, Instant.EPOCH, 0,
                com.loriginal.lft.risk.api.TradeIntent.Side.BUY, java.math.BigDecimal.ONE, java.math.BigDecimal.ONE, java.math.BigDecimal.ONE,
                null, "{}", s, Instant.EPOCH, null, Instant.EPOCH, Instant.EPOCH);
    }

    @Test
    void scanCreatesCandidateEvaluatesRiskAndRecordsTheRun() {
        TradeCandidate created = tc(CandidateState.CREATED);
        when(lifecycle.create(any(), any(), any())).thenReturn(Optional.of(created));
        when(lifecycle.evaluateRisk(created.id())).thenReturn(tc(CandidateState.RISK_REJECTED));
        AutoScanService s = service(scanner(StrategyFixtures.NOW), StrategyFixtures.NOW, false);

        AutoScanService.RunSummary r = s.run("MANUAL");

        assertThat(r.status()).isEqualTo("COMPLETED");
        assertThat(r.candidatesCreated()).isEqualTo(1);
        assertThat(r.riskRejected()).isEqualTo(1);
        assertThat(r.statusCounts()).containsEntry("CANDIDATE", 1L).containsEntry("DATA_NOT_VALID", 1L);
        verify(lifecycle).expireDue();
        verify(runs).start(any(), any(), any(), any(), any());
        verify(runs).finish(any(), any(), any(), org.mockito.ArgumentMatchers.anyLong(), any(), org.mockito.ArgumentMatchers.eq(1),
                org.mockito.ArgumentMatchers.eq(0), org.mockito.ArgumentMatchers.anyInt(), any());
    }

    @Test
    void repeatedScanOfTheSameBarCreatesNoDuplicate() {
        when(lifecycle.create(any(), any(), any())).thenReturn(Optional.empty());
        AutoScanService.RunSummary r = service(scanner(StrategyFixtures.NOW), StrategyFixtures.NOW, false).run("MANUAL");
        assertThat(r.candidatesCreated()).isZero();
        assertThat(r.duplicatesSkipped()).isEqualTo(1);
        verify(lifecycle, never()).evaluateRisk(any());
    }

    @Test
    void scheduledScanIsANoOpUnlessEnabledAndSkipsWhenTheMarketIsClosed() {
        AutoScanService off = service(scanner(StrategyFixtures.NOW), StrategyFixtures.NOW, false);
        off.scheduled();
        verify(runs, never()).start(any(), any(), any(), any(), any());

        Instant saturday = Instant.parse("2026-12-05T12:00:20Z");
        AutoScanService.RunSummary r = service(scanner(saturday), saturday, true).run("SCHEDULED");
        assertThat(r.status()).isEqualTo("SKIPPED");
        assertThat(r.message()).contains("market closed");
        assertThat(AutoScanService.marketClosed(Instant.parse("2026-12-06T21:00:00Z"))).isFalse(); // Sunday open
        assertThat(AutoScanService.marketClosed(Instant.parse("2026-12-04T20:59:59Z"))).isFalse(); // Friday before close
    }

    @Test
    void overlappingScanIsSkipped() throws Exception {
        CountDownLatch inside = new CountDownLatch(1), release = new CountDownLatch(1);
        when(lifecycle.expireDue()).thenAnswer(inv -> { inside.countDown(); release.await(5, TimeUnit.SECONDS); return 0; });
        when(lifecycle.create(any(), any(), any())).thenReturn(Optional.empty());
        AutoScanService s = service(scanner(StrategyFixtures.NOW), StrategyFixtures.NOW, false);
        Thread t = new Thread(() -> s.run("MANUAL"));
        t.start();
        assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();
        AutoScanService.RunSummary second = s.run("MANUAL");
        release.countDown();
        t.join(5000);
        assertThat(second.status()).isEqualTo("SKIPPED");
        assertThat(second.message()).contains("overlapping");
    }

    @Test
    void failureIsRecordedNotThrown() {
        when(lifecycle.expireDue()).thenThrow(new IllegalStateException("db down"));
        AutoScanService.RunSummary r = service(scanner(StrategyFixtures.NOW), StrategyFixtures.NOW, false).run("MANUAL");
        assertThat(r.status()).isEqualTo("FAILED");
        assertThat(r.message()).contains("db down");
    }
}
