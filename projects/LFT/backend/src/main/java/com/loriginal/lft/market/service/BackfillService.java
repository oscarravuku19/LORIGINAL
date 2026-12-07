package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.BackfillJobResponse;
import com.loriginal.lft.market.dto.BackfillRequest;
import com.loriginal.lft.market.dto.IngestResult;
import com.loriginal.lft.market.entity.BackfillJob;
import com.loriginal.lft.market.entity.BackfillJob.Status;
import com.loriginal.lft.market.entity.BrokerInstrument;
import com.loriginal.lft.market.entity.Timeframe;
import com.loriginal.lft.market.repository.BackfillJobRepository;
import com.loriginal.lft.market.repository.BrokerInstrumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Controls historical candle backfill jobs.
 *
 * <h2>Transaction design</h2>
 * <p>Job creation ({@link #createJob}) and job execution ({@link #executeJob})
 * are intentionally separate methods with separate transaction scopes:</p>
 * <ul>
 *   <li>{@code createJob} opens a transaction, saves the job row and commits
 *       before returning the job ID.</li>
 *   <li>{@code executeJob} runs outside any outer transaction. Per-batch progress
 *       is committed independently by {@link BackfillProgressService} using
 *       {@code REQUIRES_NEW}, which suspends any outer transaction if one exists
 *       and opens its own. With no outer transaction the semantics are identical
 *       but simpler.</li>
 * </ul>
 * <p>This avoids the failure mode where the job row is not yet committed when
 * {@link BackfillProgressService#markRunning} tries to load it.</p>
 *
 * <p>No order execution. READ-ONLY market data operations only.</p>
 */
@Service
public class BackfillService {

    private static final Logger log = LoggerFactory.getLogger(BackfillService.class);

    private static final int DEFAULT_BATCH_SIZE = 1000;
    private static final int MAX_BATCH_SIZE     = 5000;

    private final long batchPauseMs;

    private final BackfillJobRepository      jobRepository;
    private final BrokerInstrumentRepository brokerInstrumentRepository;
    private final CandleService              candleService;
    private final BackfillProgressService    progressService;

    public BackfillService(
            BackfillJobRepository jobRepository,
            BrokerInstrumentRepository brokerInstrumentRepository,
            CandleService candleService,
            BackfillProgressService progressService,
            @Value("${lft.backfill.batch-pause-ms:500}") long batchPauseMs
    ) {
        this.jobRepository              = jobRepository;
        this.brokerInstrumentRepository = brokerInstrumentRepository;
        this.candleService              = candleService;
        this.progressService            = progressService;
        this.batchPauseMs               = batchPauseMs;
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Create a job row and commit it, then execute synchronously.
     * The two steps use separate transactions so the job row is visible
     * to per-batch REQUIRES_NEW transactions before execution begins.
     */
    public BackfillJobResponse createAndRun(BackfillRequest request) {
        UUID jobId = createJob(request);   // commits
        executeJob(jobId);                 // no outer transaction
        return getById(jobId);
    }

    /** Resume a FAILED or PENDING job from its saved cursor. */
    public BackfillJobResponse resume(UUID jobId) {
        BackfillJob job = loadWithDetails(jobId);
        Status s = job.getStatus();
        if (s == Status.COMPLETED) throw new IllegalStateException("Job is already COMPLETED.");
        if (s == Status.RUNNING)   throw new IllegalStateException("Job is already RUNNING.");
        if (s == Status.CANCELLED) throw new IllegalStateException("Job was CANCELLED and cannot be resumed.");

        assertNoRunningJob();

        log.info("Resuming backfill job: id={} cursor={}", jobId, job.getCursorTime());
        executeJob(jobId);
        return getById(jobId);
    }

    /** Cancel a PENDING or RUNNING job. */
    @Transactional
    public BackfillJobResponse cancel(UUID jobId) {
        BackfillJob job = loadWithDetails(jobId);
        if (job.getStatus() == Status.COMPLETED || job.getStatus() == Status.CANCELLED) {
            throw new IllegalStateException(
                    "Job cannot be cancelled (status=" + job.getStatus() + ").");
        }
        job.setStatus(Status.CANCELLED);
        job.setCompletedAt(Instant.now());
        job.setErrorMessage("Cancelled by user.");
        jobRepository.save(job);
        log.info("Backfill job cancelled: id={}", jobId);
        return BackfillJobResponse.from(job);
    }

    @Transactional(readOnly = true)
    public List<BackfillJobResponse> listAll() {
        return jobRepository.findAllWithDetails().stream()
                .map(BackfillJobResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public BackfillJobResponse getById(UUID jobId) {
        return jobRepository.findByIdWithDetails(jobId)
                .map(BackfillJobResponse::from)
                .orElseThrow(() -> new IllegalArgumentException("Job not found: " + jobId));
    }

    // ── Step 1: create and commit the job row ─────────────────────────────────

    /**
     * Validate the request, create the job entity, persist and commit it.
     * Returns the new job's UUID. The commit makes the row visible to any
     * subsequent transaction (including REQUIRES_NEW ones in executeJob).
     */
    @Transactional
    public UUID createJob(BackfillRequest request) {
        Timeframe.fromLabel(request.timeframe());

        BrokerInstrument bi = brokerInstrumentRepository
                .findByBrokerNameAndBrokerSymbol(request.brokerName(), request.brokerSymbol())
                .orElseThrow(() -> new IllegalArgumentException(
                        "No broker mapping for broker='" + request.brokerName()
                                + "' symbol='" + request.brokerSymbol() + "'. "
                                + "Call POST /api/v1/market/instruments/sync first."));

        assertNoRunningJob();
        candleService.assertWritable(bi, request.timeframe()); // refuse legacy series before creating a job

        Instant to        = request.to() != null ? request.to() : Instant.now();
        int     batchSize = request.batchSize() != null
                ? Math.min(request.batchSize(), MAX_BATCH_SIZE)
                : DEFAULT_BATCH_SIZE;

        if (!request.from().isBefore(to)) {
            throw new IllegalArgumentException("'from' must be before 'to'.");
        }

        Instant now = Instant.now();
        BackfillJob job = new BackfillJob();
        job.setId(UUID.randomUUID());
        job.setBrokerInstrument(bi);
        job.setTimeframe(request.timeframe().toUpperCase());
        job.setRequestedFrom(request.from());
        job.setRequestedTo(to);
        job.setBatchSize(batchSize);
        job.setStatus(Status.PENDING);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        jobRepository.save(job);

        log.info("Backfill job created: id={} {}/{} {} from={} to={} batchSize={}",
                job.getId(), request.brokerName(), request.brokerSymbol(),
                job.getTimeframe(), request.from(), to, batchSize);

        return job.getId();
    }

    // ── Step 2: execute the job (no outer transaction) ────────────────────────

    /**
     * Walk the requested date range in fixed-size windows, calling
     * {@link CandleService#ingestCandles} per window and committing progress
     * after each batch. This method must NOT be called inside an open
     * transaction because {@link BackfillProgressService} uses REQUIRES_NEW
     * to commit per-batch progress; if an outer transaction is present those
     * commits are deferred until the outer transaction closes, defeating the
     * resumability guarantee.
     */
    public void executeJob(UUID jobId) {
        progressService.markRunning(jobId);

        try {
            BackfillJob job = loadWithDetails(jobId);

            String  brokerName   = job.getBrokerInstrument().getBrokerName();
            String  brokerSymbol = job.getBrokerInstrument().getBrokerSymbol();
            String  timeframe    = job.getTimeframe();
            Instant rangeEnd     = job.getRequestedTo();
            int     batchSize    = job.getBatchSize();
            long    stepSeconds  = timeframeSeconds(timeframe) * (long) batchSize;

            Instant cursor = job.getCursorTime() != null
                    ? job.getCursorTime()
                    : job.getRequestedFrom();

            int totalFetched   = job.getTotalFetched();
            int totalPersisted = job.getTotalPersisted();
            int batches        = job.getBatchesCompleted();

            log.info("Backfill running: id={} {}/{} {} cursor={} to={}",
                    jobId, brokerName, brokerSymbol, timeframe, cursor, rangeEnd);

            while (cursor.isBefore(rangeEnd)) {

                if (progressService.getStatus(jobId) == Status.CANCELLED) {
                    log.info("Backfill {} cancelled between batches at cursor={}", jobId, cursor);
                    return;
                }

                Instant batchTo = nextBatchEnd(cursor, stepSeconds, rangeEnd);

                // D12: bounded half-open UTC window [cursor, batchTo), read forward.
                IngestResult result = candleService.ingestWindow(
                        brokerName, brokerSymbol, timeframe, cursor, batchTo);

                totalFetched   += result.candlesFetched();
                totalPersisted += result.candlesPersisted();
                batches++;

                log.info("Backfill batch {}: id={} fetched={} persisted={} duplicates={} skippedCurrent={}"
                                + " rejected={} conflicts={} window=[{}, {})",
                        batches, jobId, result.candlesFetched(), result.candlesPersisted(), result.duplicates(),
                        result.skippedCurrentBar(), result.rejected(), result.conflicts(), cursor, batchTo);

                if (result.conflicts() > 0) {
                    // Do not advance past a window with conflicting data; an operator must review it.
                    progressService.saveBatchProgress(jobId, cursor, totalFetched, totalPersisted, batches);
                    progressService.markFailed(jobId, result.conflicts() + " candles in window [" + cursor + ", "
                            + batchTo + ") conflict with stored values and were not overwritten. See logs.");
                    return;
                }

                cursor = batchTo;
                progressService.saveBatchProgress(jobId, cursor, totalFetched, totalPersisted, batches);

                if (batchPauseMs > 0 && cursor.isBefore(rangeEnd)) {
                    try {
                        Thread.sleep(batchPauseMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        progressService.markFailed(jobId, "Interrupted during batch pause.");
                        return;
                    }
                }
            }

            progressService.markCompleted(jobId, totalFetched, totalPersisted, batches);
            log.info("Backfill COMPLETED: id={} totalFetched={} totalPersisted={} batches={}",
                    jobId, totalFetched, totalPersisted, batches);

        } catch (Exception e) {
            log.error("Backfill job {} failed: {}", jobId, e.getMessage(), e);
            progressService.markFailed(jobId, e.getMessage());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** End of the batch starting at {@code cursor}: one step later, never beyond {@code rangeEnd}. */
    static Instant nextBatchEnd(Instant cursor, long stepSeconds, Instant rangeEnd) {
        Instant end = cursor.plusSeconds(stepSeconds);
        return end.isAfter(rangeEnd) ? rangeEnd : end;
    }

    private void assertNoRunningJob() {
        jobRepository.findFirstByStatus(Status.RUNNING).ifPresent(r -> {
            throw new IllegalStateException(
                    "A backfill job is already running (id=" + r.getId()
                            + "). Wait for it to complete or cancel it first.");
        });
    }

    @Transactional(readOnly = true)
    protected BackfillJob loadWithDetails(UUID jobId) {
        return jobRepository.findByIdWithDetails(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Job not found: " + jobId));
    }

    private static long timeframeSeconds(String tf) {
        return switch (tf.toUpperCase()) {
            case "M1"  -> 60L;
            case "M5"  -> 300L;
            case "M15" -> 900L;
            case "M30" -> 1800L;
            case "H1"  -> 3600L;
            case "H4"  -> 14_400L;
            case "D1"  -> 86_400L;
            case "W1"  -> 604_800L;
            case "MN1" -> 2_592_000L;
            default    -> 3_600L;
        };
    }
}
