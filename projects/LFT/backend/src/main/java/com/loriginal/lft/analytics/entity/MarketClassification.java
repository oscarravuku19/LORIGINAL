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
@Table(name = "market_classifications", schema = "analytics")
public class MarketClassification {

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

    @Column(name = "trend_direction", nullable = false, length = 10)
    private String trendDirection;

    @Column(name = "trend_strength", nullable = false, length = 10)
    private String trendStrength;

    @Column(name = "volatility_regime", nullable = false, length = 10)
    private String volatilityRegime;

    @Column(name = "adx_value", precision = 10, scale = 4)
    private BigDecimal adxValue;

    @Column(name = "atr_value", precision = 20, scale = 8)
    private BigDecimal atrValue;

    @Column(name = "atr_percent", precision = 10, scale = 4)
    private BigDecimal atrPercent;

    @Column(name = "computed_at", nullable = false, updatable = false)
    private Instant computedAt;

    public MarketClassification() {}

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public Instrument getInstrument() { return instrument; }
    public void setInstrument(Instrument i) { this.instrument = i; }

    public String getTimeframe() { return timeframe; }
    public void setTimeframe(String tf) { this.timeframe = tf; }

    public Instant getCandleTime() { return candleTime; }
    public void setCandleTime(Instant t) { this.candleTime = t; }

    public String getTrendDirection() { return trendDirection; }
    public void setTrendDirection(String d) { this.trendDirection = d; }

    public String getTrendStrength() { return trendStrength; }
    public void setTrendStrength(String s) { this.trendStrength = s; }

    public String getVolatilityRegime() { return volatilityRegime; }
    public void setVolatilityRegime(String v) { this.volatilityRegime = v; }

    public BigDecimal getAdxValue() { return adxValue; }
    public void setAdxValue(BigDecimal v) { this.adxValue = v; }

    public BigDecimal getAtrValue() { return atrValue; }
    public void setAtrValue(BigDecimal v) { this.atrValue = v; }

    public BigDecimal getAtrPercent() { return atrPercent; }
    public void setAtrPercent(BigDecimal v) { this.atrPercent = v; }

    public Instant getComputedAt() { return computedAt; }
    public void setComputedAt(Instant t) { this.computedAt = t; }
}
