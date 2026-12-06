package com.loriginal.lft.market.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * A historical candle backfill job.
 *
 * <p>A job covers one broker instrument × timeframe × date range.
 * {@code cursorTime} is updated after each successful batch so an
 * interrupted job can resume without re-fetching already-stored candles.</p>
 *
 * <p>Status transitions:
 * <pre>
 *   PENDING → RUNNING → COMPLETED
 *                    ↘ FAILED
 *   PENDING/RUNNING → CANCELLED
 * </pre>
 * A job is only marked COMPLETED when every batch in the requested range has
 * been processed successfully. It is never marked COMPLETED on partial success.</p>
 */
@Entity
@Table(name = "backfill_jobs", schema = "market")
public class BackfillJob {

    public enum Status { PENDING, RUNNING, COMPLETED, FAILED, CANCELLED }

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "broker_instrument_id", nullable = false, updatable = false)
    private BrokerInstrument brokerInstrument;

    @Column(name = "timeframe", nullable = false, length = 5)
    private String timeframe;

    @Column(name = "requested_from", nullable = false, updatable = false)
    private Instant requestedFrom;

    @Column(name = "requested_to", nullable = false, updatable = false)
    private Instant requestedTo;

    @Column(name = "batch_size", nullable = false)
    private int batchSize = 1000;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "error_message")
    private String errorMessage;

    /** Next batch will request data starting from this time. Updated per batch. */
    @Column(name = "cursor_time")
    private Instant cursorTime;

    @Column(name = "total_fetched", nullable = false)
    private int totalFetched = 0;

    @Column(name = "total_persisted", nullable = false)
    private int totalPersisted = 0;

    @Column(name = "batches_completed", nullable = false)
    private int batchesCompleted = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public BackfillJob() {}

    // ── Accessors ────────────────────────────────────────────────────────────

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public BrokerInstrument getBrokerInstrument() { return brokerInstrument; }
    public void setBrokerInstrument(BrokerInstrument bi) { this.brokerInstrument = bi; }

    public String getTimeframe() { return timeframe; }
    public void setTimeframe(String tf) { this.timeframe = tf; }

    public Instant getRequestedFrom() { return requestedFrom; }
    public void setRequestedFrom(Instant t) { this.requestedFrom = t; }

    public Instant getRequestedTo() { return requestedTo; }
    public void setRequestedTo(Instant t) { this.requestedTo = t; }

    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int s) { this.batchSize = s; }

    public Status getStatus() { return status; }
    public void setStatus(Status s) { this.status = s; }

    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant t) { this.startedAt = t; }

    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant t) { this.completedAt = t; }

    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String m) { this.errorMessage = m; }

    public Instant getCursorTime() { return cursorTime; }
    public void setCursorTime(Instant t) { this.cursorTime = t; }

    public int getTotalFetched() { return totalFetched; }
    public void setTotalFetched(int n) { this.totalFetched = n; }

    public int getTotalPersisted() { return totalPersisted; }
    public void setTotalPersisted(int n) { this.totalPersisted = n; }

    public int getBatchesCompleted() { return batchesCompleted; }
    public void setBatchesCompleted(int n) { this.batchesCompleted = n; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant t) { this.createdAt = t; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant t) { this.updatedAt = t; }
}
