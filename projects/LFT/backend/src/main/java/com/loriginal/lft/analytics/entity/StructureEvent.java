package com.loriginal.lft.analytics.entity;

import com.loriginal.lft.market.entity.Instrument;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "structure_events", schema = "analytics")
public class StructureEvent {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "instrument_id", nullable = false, updatable = false)
    private Instrument instrument;

    @Column(name = "timeframe", nullable = false, length = 5)
    private String timeframe;

    @Column(name = "event_type", nullable = false, length = 5)
    private String eventType;

    @Column(name = "direction", nullable = false, length = 7)
    private String direction;

    @Column(name = "level_price", nullable = false, precision = 20, scale = 8)
    private BigDecimal levelPrice;

    @Column(name = "pivot_time", nullable = false)
    private Instant pivotTime;

    @Column(name = "confirmation_time", nullable = false)
    private Instant confirmationTime;

    @Column(name = "break_time", nullable = false)
    private Instant breakTime;

    @Column(name = "close_price", nullable = false, precision = 20, scale = 8)
    private BigDecimal closePrice;

    @Column(name = "description", nullable = false, length = 500)
    private String description;

    @Column(name = "computed_at", nullable = false, updatable = false)
    private Instant computedAt;

    public StructureEvent() {}

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public Instrument getInstrument() { return instrument; }
    public void setInstrument(Instrument instrument) { this.instrument = instrument; }

    public String getTimeframe() { return timeframe; }
    public void setTimeframe(String timeframe) { this.timeframe = timeframe; }

    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }

    public String getDirection() { return direction; }
    public void setDirection(String direction) { this.direction = direction; }

    public BigDecimal getLevelPrice() { return levelPrice; }
    public void setLevelPrice(BigDecimal levelPrice) { this.levelPrice = levelPrice; }

    public Instant getPivotTime() { return pivotTime; }
    public void setPivotTime(Instant pivotTime) { this.pivotTime = pivotTime; }

    public Instant getConfirmationTime() { return confirmationTime; }
    public void setConfirmationTime(Instant confirmationTime) { this.confirmationTime = confirmationTime; }

    public Instant getBreakTime() { return breakTime; }
    public void setBreakTime(Instant breakTime) { this.breakTime = breakTime; }

    public BigDecimal getClosePrice() { return closePrice; }
    public void setClosePrice(BigDecimal closePrice) { this.closePrice = closePrice; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public Instant getComputedAt() { return computedAt; }
    public void setComputedAt(Instant computedAt) { this.computedAt = computedAt; }
}