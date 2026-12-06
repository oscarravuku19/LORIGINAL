package com.loriginal.lft.market.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Broker-specific instrument mapping.
 *
 * <p>Links a broker's symbol (e.g. {@code EURUSD.a}) to the canonical
 * {@link Instrument} (e.g. {@code EURUSD}) and stores the broker's trading
 * metadata for that symbol.</p>
 */
@Entity
@Table(name = "broker_instruments", schema = "market")
public class BrokerInstrument {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "instrument_id", nullable = false, updatable = false)
    private Instrument instrument;

    @Column(name = "broker_name", nullable = false, length = 100)
    private String brokerName;

    @Column(name = "broker_symbol", nullable = false, length = 50)
    private String brokerSymbol;

    @Column(name = "price_precision", nullable = false)
    private int pricePrecision = 5;

    @Column(name = "volume_min", precision = 20, scale = 8)
    private BigDecimal volumeMin;

    @Column(name = "volume_max", precision = 20, scale = 8)
    private BigDecimal volumeMax;

    @Column(name = "volume_step", precision = 20, scale = 8)
    private BigDecimal volumeStep;

    @Column(name = "contract_size", precision = 20, scale = 8)
    private BigDecimal contractSize;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public BrokerInstrument() {}

    // ── Accessors ────────────────────────────────────────────────────────────

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public Instrument getInstrument() { return instrument; }
    public void setInstrument(Instrument instrument) { this.instrument = instrument; }

    public String getBrokerName() { return brokerName; }
    public void setBrokerName(String brokerName) { this.brokerName = brokerName; }

    public String getBrokerSymbol() { return brokerSymbol; }
    public void setBrokerSymbol(String brokerSymbol) { this.brokerSymbol = brokerSymbol; }

    public int getPricePrecision() { return pricePrecision; }
    public void setPricePrecision(int pricePrecision) { this.pricePrecision = pricePrecision; }

    public BigDecimal getVolumeMin() { return volumeMin; }
    public void setVolumeMin(BigDecimal volumeMin) { this.volumeMin = volumeMin; }

    public BigDecimal getVolumeMax() { return volumeMax; }
    public void setVolumeMax(BigDecimal volumeMax) { this.volumeMax = volumeMax; }

    public BigDecimal getVolumeStep() { return volumeStep; }
    public void setVolumeStep(BigDecimal volumeStep) { this.volumeStep = volumeStep; }

    public BigDecimal getContractSize() { return contractSize; }
    public void setContractSize(BigDecimal contractSize) { this.contractSize = contractSize; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
