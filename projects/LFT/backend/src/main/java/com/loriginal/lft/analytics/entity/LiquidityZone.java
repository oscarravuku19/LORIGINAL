package com.loriginal.lft.analytics.entity;

import com.loriginal.lft.market.entity.Instrument;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "liquidity_zones", schema = "analytics")
public class LiquidityZone {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "instrument_id", nullable = false, updatable = false)
    private Instrument instrument;
    @Column(name = "timeframe", nullable = false, length = 5) private String timeframe;
    @Column(name = "zone_type", nullable = false, length = 12) private String zoneType;
    @Column(name = "level_price", nullable = false, precision = 20, scale = 8) private BigDecimal levelPrice;
    @Column(name = "zone_low", nullable = false, precision = 20, scale = 8) private BigDecimal zoneLow;
    @Column(name = "zone_high", nullable = false, precision = 20, scale = 8) private BigDecimal zoneHigh;
    @Column(name = "tolerance", nullable = false, precision = 20, scale = 8) private BigDecimal tolerance;
    @Column(name = "touch_count", nullable = false) private int touchCount;
    @Column(name = "first_seen_at", nullable = false) private Instant firstSeenAt;
    @Column(name = "last_seen_at", nullable = false) private Instant lastSeenAt;
    @Column(name = "computed_at", nullable = false, updatable = false) private Instant computedAt;
    public LiquidityZone() {}
    public UUID getId(){return id;} public void setId(UUID v){id=v;}
    public Instrument getInstrument(){return instrument;} public void setInstrument(Instrument v){instrument=v;}
    public String getTimeframe(){return timeframe;} public void setTimeframe(String v){timeframe=v;}
    public String getZoneType(){return zoneType;} public void setZoneType(String v){zoneType=v;}
    public BigDecimal getLevelPrice(){return levelPrice;} public void setLevelPrice(BigDecimal v){levelPrice=v;}
    public BigDecimal getZoneLow(){return zoneLow;} public void setZoneLow(BigDecimal v){zoneLow=v;}
    public BigDecimal getZoneHigh(){return zoneHigh;} public void setZoneHigh(BigDecimal v){zoneHigh=v;}
    public BigDecimal getTolerance(){return tolerance;} public void setTolerance(BigDecimal v){tolerance=v;}
    public int getTouchCount(){return touchCount;} public void setTouchCount(int v){touchCount=v;}
    public Instant getFirstSeenAt(){return firstSeenAt;} public void setFirstSeenAt(Instant v){firstSeenAt=v;}
    public Instant getLastSeenAt(){return lastSeenAt;} public void setLastSeenAt(Instant v){lastSeenAt=v;}
    public Instant getComputedAt(){return computedAt;} public void setComputedAt(Instant v){computedAt=v;}
}
