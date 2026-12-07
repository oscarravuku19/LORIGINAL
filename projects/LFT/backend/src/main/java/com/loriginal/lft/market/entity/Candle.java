package com.loriginal.lft.market.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * OHLCV historical candle.
 *
 * <p>Candle uniqueness is enforced by a database constraint on
 * {@code (broker_instrument_id, timeframe, open_time)}. Validation
 * constraints on OHLC relationships are also enforced at the database level.</p>
 *
 * <p>Timestamp convention (V9/S4): {@code serverTimeRaw} is the authoritative MT5 broker value.
 * {@code openTime} is true UTC only when {@code timeStatus} is {@link TimeStatus#UTC_CONVERTED};
 * {@link TimeStatus#LEGACY_SERVER_WALL} rows carry the server wall clock labelled UTC until S5.</p>
 */
@Entity
@Table(name = "candles", schema = "market")
public class Candle {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "instrument_id", nullable = false, updatable = false)
    private Instrument instrument;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "broker_instrument_id", nullable = false, updatable = false)
    private BrokerInstrument brokerInstrument;

    @Column(name = "timeframe", nullable = false, length = 5)
    private String timeframe;

    @Column(name = "open_time", nullable = false)
    private Instant openTime;

    @Column(name = "open_price", nullable = false, precision = 20, scale = 8)
    private BigDecimal openPrice;

    @Column(name = "high_price", nullable = false, precision = 20, scale = 8)
    private BigDecimal highPrice;

    @Column(name = "low_price", nullable = false, precision = 20, scale = 8)
    private BigDecimal lowPrice;

    @Column(name = "close_price", nullable = false, precision = 20, scale = 8)
    private BigDecimal closePrice;

    @Column(name = "tick_volume", nullable = false)
    private long tickVolume = 0L;

    @Column(name = "real_volume")
    private Long realVolume;

    @Column(name = "spread")
    private Integer spread;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** MT5 bar time as returned by the broker (server wall-clock seconds). Never changed after insert. */
    @Column(name = "server_time_raw", nullable = false, updatable = false)
    private Long serverTimeRaw;

    /** Broker time rule used to derive {@code openTime}; null for legacy rows. */
    @Column(name = "tz_rule_id", length = 64)
    private String tzRuleId;

    @Enumerated(EnumType.STRING)
    @Column(name = "time_status", nullable = false, length = 32)
    private TimeStatus timeStatus;

    public Candle() {}

    // ── Accessors ────────────────────────────────────────────────────────────

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public Instrument getInstrument() { return instrument; }
    public void setInstrument(Instrument instrument) { this.instrument = instrument; }

    public BrokerInstrument getBrokerInstrument() { return brokerInstrument; }
    public void setBrokerInstrument(BrokerInstrument brokerInstrument) { this.brokerInstrument = brokerInstrument; }

    public String getTimeframe() { return timeframe; }
    public void setTimeframe(String timeframe) { this.timeframe = timeframe; }

    public Instant getOpenTime() { return openTime; }
    public void setOpenTime(Instant openTime) { this.openTime = openTime; }

    public BigDecimal getOpenPrice() { return openPrice; }
    public void setOpenPrice(BigDecimal openPrice) { this.openPrice = openPrice; }

    public BigDecimal getHighPrice() { return highPrice; }
    public void setHighPrice(BigDecimal highPrice) { this.highPrice = highPrice; }

    public BigDecimal getLowPrice() { return lowPrice; }
    public void setLowPrice(BigDecimal lowPrice) { this.lowPrice = lowPrice; }

    public BigDecimal getClosePrice() { return closePrice; }
    public void setClosePrice(BigDecimal closePrice) { this.closePrice = closePrice; }

    public long getTickVolume() { return tickVolume; }
    public void setTickVolume(long tickVolume) { this.tickVolume = tickVolume; }

    public Long getRealVolume() { return realVolume; }
    public void setRealVolume(Long realVolume) { this.realVolume = realVolume; }

    public Integer getSpread() { return spread; }
    public void setSpread(Integer spread) { this.spread = spread; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Long getServerTimeRaw() { return serverTimeRaw; }
    public void setServerTimeRaw(Long serverTimeRaw) { this.serverTimeRaw = serverTimeRaw; }

    public String getTzRuleId() { return tzRuleId; }
    public void setTzRuleId(String tzRuleId) { this.tzRuleId = tzRuleId; }

    public TimeStatus getTimeStatus() { return timeStatus; }
    public void setTimeStatus(TimeStatus timeStatus) { this.timeStatus = timeStatus; }
}
