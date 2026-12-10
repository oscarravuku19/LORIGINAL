package com.loriginal.lft.analytics.entity;

import com.loriginal.lft.market.entity.Instrument;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "fair_value_gaps", schema = "analytics")
public class FairValueGap {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "instrument_id", nullable = false, updatable = false)
    private Instrument instrument;

    @Column(name = "timeframe", nullable = false, length = 5)
    private String timeframe;

    @Column(name = "direction", nullable = false, length = 7)
    private String direction;

    @Column(name = "lower_price", nullable = false, precision = 20, scale = 8)
    private BigDecimal lowerPrice;

    @Column(name = "upper_price", nullable = false, precision = 20, scale = 8)
    private BigDecimal upperPrice;

    @Column(name = "gap_size", nullable = false, precision = 20, scale = 8)
    private BigDecimal gapSize;

    @Column(name = "first_candle_time", nullable = false)
    private Instant firstCandleTime;

    @Column(name = "formation_time", nullable = false)
    private Instant formationTime;

    @Column(name = "mitigation_time")
    private Instant mitigationTime;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "computed_at", nullable = false, updatable = false)
    private Instant computedAt;

    public FairValueGap() {}

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public Instrument getInstrument() { return instrument; }
    public void setInstrument(Instrument instrument) { this.instrument = instrument; }

    public String getTimeframe() { return timeframe; }
    public void setTimeframe(String timeframe) { this.timeframe = timeframe; }

    public String getDirection() { return direction; }
    public void setDirection(String direction) { this.direction = direction; }

    public BigDecimal getLowerPrice() { return lowerPrice; }
    public void setLowerPrice(BigDecimal lowerPrice) { this.lowerPrice = lowerPrice; }

    public BigDecimal getUpperPrice() { return upperPrice; }
    public void setUpperPrice(BigDecimal upperPrice) { this.upperPrice = upperPrice; }

    public BigDecimal getGapSize() { return gapSize; }
    public void setGapSize(BigDecimal gapSize) { this.gapSize = gapSize; }

    public Instant getFirstCandleTime() { return firstCandleTime; }
    public void setFirstCandleTime(Instant firstCandleTime) { this.firstCandleTime = firstCandleTime; }

    public Instant getFormationTime() { return formationTime; }
    public void setFormationTime(Instant formationTime) { this.formationTime = formationTime; }

    public Instant getMitigationTime() { return mitigationTime; }
    public void setMitigationTime(Instant mitigationTime) { this.mitigationTime = mitigationTime; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Instant getComputedAt() { return computedAt; }
    public void setComputedAt(Instant computedAt) { this.computedAt = computedAt; }
}
