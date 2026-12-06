package com.loriginal.lft.market.service;

import com.loriginal.lft.market.entity.BackfillJob;
import com.loriginal.lft.market.entity.BackfillJob.Status;
import com.loriginal.lft.market.repository.BackfillJobRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Handles backfill job state transitions in independent transactions.
 *
 * <p>Separated from {@link BackfillService} so that {@code REQUIRES_NEW}
 * transactions are honoured through the Spring proxy rather than bypassed
 * by a self-call.</p>
 */
@Service
public class BackfillProgressService {

    private final BackfillJobRepository jobRepository;

    public BackfillProgressService(BackfillJobRepository jobRepository) {
        this.jobRepository = jobRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markRunning(UUID jobId) {
        BackfillJob job = jobRepository.findById(jobId).orElseThrow();
        job.setStatus(Status.RUNNING);
        job.setStartedAt(Instant.now());
        jobRepository.save(job);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveBatchProgress(
            UUID jobId, Instant cursor, int fetched, int persisted, int batches) {
        BackfillJob job = jobRepository.findById(jobId).orElseThrow();
        job.setCursorTime(cursor);
        job.setTotalFetched(fetched);
        job.setTotalPersisted(persisted);
        job.setBatchesCompleted(batches);
        jobRepository.save(job);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markCompleted(UUID jobId, int fetched, int persisted, int batches) {
        BackfillJob job = jobRepository.findById(jobId).orElseThrow();
        job.setStatus(Status.COMPLETED);
        job.setCompletedAt(Instant.now());
        job.setTotalFetched(fetched);
        job.setTotalPersisted(persisted);
        job.setBatchesCompleted(batches);
        jobRepository.save(job);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(UUID jobId, String reason) {
        jobRepository.findById(jobId).ifPresent(job -> {
            job.setStatus(Status.FAILED);
            job.setCompletedAt(Instant.now());
            String msg = reason != null ? reason : "Unknown error";
            job.setErrorMessage(msg.substring(0, Math.min(msg.length(), 2000)));
            jobRepository.save(job);
        });
    }

    @Transactional(readOnly = true)
    public Status getStatus(UUID jobId) {
        return jobRepository.findById(jobId)
                .map(BackfillJob::getStatus)
                .orElseThrow(() -> new IllegalArgumentException("Job not found: " + jobId));
    }
}
