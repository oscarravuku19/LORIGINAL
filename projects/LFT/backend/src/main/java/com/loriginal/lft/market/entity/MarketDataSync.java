package com.loriginal.lft.market.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Tracks the last successful candle synchronisation per broker instrument and timeframe.
 */
@Entity
@Table(name = "market_data_sync", schema = "market")
public class MarketDataSync {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "broker_instrument_id", nullable = false, updatable = false)
    private BrokerInstrument brokerInstrument;

    @Column(name = "timeframe", nullable = false, length = 5)
    private String timeframe;

    @Column(name = "last_synced_at", nullable = false)
    private Instant lastSyncedAt;

    @Column(name = "last_candle_time")
    private Instant lastCandleTime;

    @Column(name = "candles_synced", nullable = false)
    private int candlesSynced = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public MarketDataSync() {}

    // ── Accessors ────────────────────────────────────────────────────────────

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public BrokerInstrument getBrokerInstrument() { return brokerInstrument; }
    public void setBrokerInstrument(BrokerInstrument brokerInstrument) { this.brokerInstrument = brokerInstrument; }

    public String getTimeframe() { return timeframe; }
    public void setTimeframe(String timeframe) { this.timeframe = timeframe; }

    public Instant getLastSyncedAt() { return lastSyncedAt; }
    public void setLastSyncedAt(Instant lastSyncedAt) { this.lastSyncedAt = lastSyncedAt; }

    public Instant getLastCandleTime() { return lastCandleTime; }
    public void setLastCandleTime(Instant lastCandleTime) { this.lastCandleTime = lastCandleTime; }

    public int getCandlesSynced() { return candlesSynced; }
    public void setCandlesSynced(int candlesSynced) { this.candlesSynced = candlesSynced; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
