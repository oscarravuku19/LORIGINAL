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

/**
 * Persisted indicator value at a specific candle timestamp.
 *
 * <p>Unique on (instrument_id, timeframe, candle_time, indicator_name, indicator_period).
 * Calculations are deterministic — the same candle data always produces the same value.</p>
 */
@Entity
@Table(name = "indicator_results", schema = "analytics")
public class IndicatorResult {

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

    @Column(name = "indicator_name", nullable = false, length = 20)
    private String indicatorName;

    @Column(name = "indicator_period", nullable = false)
    private int indicatorPeriod;

    @Column(name = "value", nullable = false, precision = 30, scale = 10)
    private BigDecimal value;

    @Column(name = "computed_at", nullable = false, updatable = false)
    private Instant computedAt;

    public IndicatorResult() {}

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public Instrument getInstrument() { return instrument; }
    public void setInstrument(Instrument i) { this.instrument = i; }

    public String getTimeframe() { return timeframe; }
    public void setTimeframe(String tf) { this.timeframe = tf; }

    public Instant getCandleTime() { return candleTime; }
    public void setCandleTime(Instant t) { this.candleTime = t; }

    public String getIndicatorName() { return indicatorName; }
    public void setIndicatorName(String n) { this.indicatorName = n; }

    public int getIndicatorPeriod() { return indicatorPeriod; }
    public void setIndicatorPeriod(int p) { this.indicatorPeriod = p; }

    public BigDecimal getValue() { return value; }
    public void setValue(BigDecimal v) { this.value = v; }

    public Instant getComputedAt() { return computedAt; }
    public void setComputedAt(Instant t) { this.computedAt = t; }
}
