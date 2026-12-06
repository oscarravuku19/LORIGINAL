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
@Table(name = "swing_points", schema = "analytics")
public class SwingPoint {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "instrument_id", nullable = false, updatable = false)
    private Instrument instrument;

    @Column(name = "timeframe", nullable = false, length = 5)
    private String timeframe;

    @Column(name = "candle_time", nullable = false)
    private Instant candleTime;

    @Column(name = "swing_type", nullable = false, length = 5)
    private String swingType;   // HIGH or LOW

    @Column(name = "price", nullable = false, precision = 20, scale = 8)
    private BigDecimal price;

    @Column(name = "lookback", nullable = false)
    private int lookback;

    @Column(name = "confirmed", nullable = false)
    private boolean confirmed;

    @Column(name = "computed_at", nullable = false, updatable = false)
    private Instant computedAt;

    public SwingPoint() {}

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public Instrument getInstrument() { return instrument; }
    public void setInstrument(Instrument i) { this.instrument = i; }

    public String getTimeframe() { return timeframe; }
    public void setTimeframe(String tf) { this.timeframe = tf; }

    public Instant getCandleTime() { return candleTime; }
    public void setCandleTime(Instant t) { this.candleTime = t; }

    public String getSwingType() { return swingType; }
    public void setSwingType(String t) { this.swingType = t; }

    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal p) { this.price = p; }

    public int getLookback() { return lookback; }
    public void setLookback(int l) { this.lookback = l; }

    public boolean isConfirmed() { return confirmed; }
    public void setConfirmed(boolean c) { this.confirmed = c; }

    public Instant getComputedAt() { return computedAt; }
    public void setComputedAt(Instant t) { this.computedAt = t; }
}
