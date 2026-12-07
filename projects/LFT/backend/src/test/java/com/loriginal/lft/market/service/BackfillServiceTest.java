package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.BackfillRequest;
import com.loriginal.lft.market.dto.IngestResult;
import com.loriginal.lft.market.entity.BackfillJob;
import com.loriginal.lft.market.entity.BackfillJob.Status;
import com.loriginal.lft.market.entity.BrokerInstrument;
import com.loriginal.lft.market.entity.Instrument;
import com.loriginal.lft.market.repository.BackfillJobRepository;
import com.loriginal.lft.market.repository.BrokerInstrumentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** D12: backfill walks bounded, forward, non-overlapping half-open UTC windows ending at requested_to. */
class BackfillServiceTest {

    private BackfillJobRepository jobs;
    private BrokerInstrumentRepository brokers;
    private CandleService candleService;
    private BackfillProgressService progress;
    private BackfillService service;
    private BackfillJob job;
    private final List<Instant[]> windows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        jobs = mock(BackfillJobRepository.class);
        brokers = mock(BrokerInstrumentRepository.class);
        candleService = mock(CandleService.class);
        progress = mock(BackfillProgressService.class);
        service = new BackfillService(jobs, brokers, candleService, progress, 0);

        Instrument inst = new Instrument();
        inst.setId(UUID.randomUUID());
        inst.setSymbol("EURUSD");
        BrokerInstrument bi = new BrokerInstrument();
        bi.setId(UUID.randomUUID());
        bi.setInstrument(inst);
        bi.setBrokerName("MyBroker");
        bi.setBrokerSymbol("EURUSD");

        job = new BackfillJob();
        job.setId(UUID.randomUUID());
        job.setBrokerInstrument(bi);
        job.setTimeframe("H1");
        job.setBatchSize(100);
        job.setStatus(Status.PENDING);
        when(jobs.findByIdWithDetails(job.getId())).thenReturn(Optional.of(job));
        when(progress.getStatus(job.getId())).thenReturn(Status.RUNNING);
        when(brokers.findByBrokerNameAndBrokerSymbol("MyBroker", "EURUSD")).thenReturn(Optional.of(bi));
        when(jobs.findFirstByStatus(Status.RUNNING)).thenReturn(Optional.empty());

        when(candleService.ingestWindow(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            windows.add(new Instant[]{inv.getArgument(3), inv.getArgument(4)});
            return new IngestResult(10, 10, 10, "ok", 0, 0, 0, 0);
        });
    }

    @Test
    void windowsAreContiguousNonOverlappingAndTheLastEndsExactlyAtRequestedTo() {
        Instant from = Instant.parse("2026-11-02T00:00:00Z");
        Instant to = Instant.parse("2026-11-20T13:00:00Z"); // not a multiple of the 100 h step
        job.setRequestedFrom(from);
        job.setRequestedTo(to);

        service.executeJob(job.getId());

        assertThat(windows).hasSize(5); // 4 × 100 h + 1 × 45 h
        assertThat(windows.getFirst()[0]).isEqualTo(from);
        for (int i = 0; i < windows.size(); i++) {
            Instant[] w = windows.get(i);
            assertThat(w[0]).isBefore(w[1]);
            assertThat(w[1]).isBeforeOrEqualTo(to);
            assertThat(w[1].getEpochSecond() - w[0].getEpochSecond()).isLessThanOrEqualTo(100 * 3600L);
            if (i > 0) assertThat(w[0]).isEqualTo(windows.get(i - 1)[1]); // no gap, no overlap
        }
        assertThat(windows.getLast()[1]).isEqualTo(to);
        verify(progress).markCompleted(job.getId(), 50, 50, 5);
    }

    @Test
    void resumesFromTheSavedCursor() {
        job.setRequestedFrom(Instant.parse("2026-11-02T00:00:00Z"));
        job.setRequestedTo(Instant.parse("2026-11-03T00:00:00Z"));
        job.setCursorTime(Instant.parse("2026-11-02T12:00:00Z"));

        service.executeJob(job.getId());

        assertThat(windows).hasSize(1);
        assertThat(windows.getFirst()).containsExactly(Instant.parse("2026-11-02T12:00:00Z"), Instant.parse("2026-11-03T00:00:00Z"));
    }

    @Test
    void conflictingWindowFailsTheJobWithoutAdvancingTheCursor() {
        Instant from = Instant.parse("2026-11-02T00:00:00Z");
        job.setRequestedFrom(from);
        job.setRequestedTo(Instant.parse("2026-11-30T00:00:00Z"));
        when(candleService.ingestWindow(any(), any(), any(), any(), any()))
                .thenReturn(new IngestResult(10, 10, 9, "x", 0, 1, 0, 0));

        service.executeJob(job.getId());

        verify(progress).saveBatchProgress(job.getId(), from, 10, 9, 1);
        verify(progress).markFailed(eq(job.getId()), contains("conflict"));
        verify(progress, never()).markCompleted(any(), anyInt(), anyInt(), anyInt());
    }

    @Test
    void pythonOutageFailsTheJobInsteadOfSkippingTheWindow() {
        job.setRequestedFrom(Instant.parse("2026-11-02T00:00:00Z"));
        job.setRequestedTo(Instant.parse("2026-11-30T00:00:00Z"));
        when(candleService.ingestWindow(any(), any(), any(), any(), any()))
                .thenThrow(new MarketDataException("Python service unavailable"));

        service.executeJob(job.getId());

        verify(progress).markFailed(eq(job.getId()), contains("unavailable"));
        verify(progress, never()).saveBatchProgress(any(), any(), anyInt(), anyInt(), anyInt());
    }

    @Test
    void jobForALegacySeriesIsRefusedBeforeItIsCreated() {
        doThrow(new LegacyTimeSeriesException("legacy")).when(candleService).assertWritable(any(), eq("H1"));
        BackfillRequest req = new BackfillRequest("MyBroker", "EURUSD", "H1",
                Instant.parse("2026-11-02T00:00:00Z"), Instant.parse("2026-11-03T00:00:00Z"), 100);

        assertThatThrownBy(() -> service.createJob(req)).isInstanceOf(LegacyTimeSeriesException.class);
        verify(jobs, never()).save(any());
    }

    @Test
    void nextBatchEndNeverPassesRequestedTo() {
        Instant to = Instant.parse("2026-11-02T05:00:00Z");
        assertThat(BackfillService.nextBatchEnd(Instant.parse("2026-11-02T00:00:00Z"), 3600, to))
                .isEqualTo(Instant.parse("2026-11-02T01:00:00Z"));
        assertThat(BackfillService.nextBatchEnd(Instant.parse("2026-11-02T04:30:00Z"), 3600, to)).isEqualTo(to);
    }
}
