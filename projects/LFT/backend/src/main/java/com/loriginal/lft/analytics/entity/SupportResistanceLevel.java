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
@Table(name = "support_resistance_levels", schema = "analytics")
public class SupportResistanceLevel {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "instrument_id", nullable = false, updatable = false)
    private Instrument instrument;

    @Column(name = "timeframe", nullable = false, length = 5)
    private String timeframe;

    @Column(name = "level_type", nullable = false, length = 10)
    private String levelType;   // SUPPORT or RESISTANCE

    @Column(name = "price_zone_low", nullable = false, precision = 20, scale = 8)
    private BigDecimal priceZoneLow;

    @Column(name = "price_zone_high", nullable = false, precision = 20, scale = 8)
    private BigDecimal priceZoneHigh;

    @Column(name = "touch_count", nullable = false)
    private int touchCount = 1;

    @Column(name = "first_seen_at", nullable = false)
    private Instant firstSeenAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "computed_at", nullable = false, updatable = false)
    private Instant computedAt;

    public SupportResistanceLevel() {}

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public Instrument getInstrument() { return instrument; }
    public void setInstrument(Instrument i) { this.instrument = i; }

    public String getTimeframe() { return timeframe; }
    public void setTimeframe(String tf) { this.timeframe = tf; }

    public String getLevelType() { return levelType; }
    public void setLevelType(String t) { this.levelType = t; }

    public BigDecimal getPriceZoneLow() { return priceZoneLow; }
    public void setPriceZoneLow(BigDecimal v) { this.priceZoneLow = v; }

    public BigDecimal getPriceZoneHigh() { return priceZoneHigh; }
    public void setPriceZoneHigh(BigDecimal v) { this.priceZoneHigh = v; }

    public int getTouchCount() { return touchCount; }
    public void setTouchCount(int n) { this.touchCount = n; }

    public Instant getFirstSeenAt() { return firstSeenAt; }
    public void setFirstSeenAt(Instant t) { this.firstSeenAt = t; }

    public Instant getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(Instant t) { this.lastSeenAt = t; }

    public boolean isActive() { return active; }
    public void setActive(boolean a) { this.active = a; }

    public Instant getComputedAt() { return computedAt; }
    public void setComputedAt(Instant t) { this.computedAt = t; }
}
