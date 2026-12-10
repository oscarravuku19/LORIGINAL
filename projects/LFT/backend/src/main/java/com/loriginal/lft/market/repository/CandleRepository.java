package com.loriginal.lft.market.repository;

import com.loriginal.lft.market.entity.Candle;
import com.loriginal.lft.market.entity.TimeStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CandleRepository extends JpaRepository<Candle, UUID> {

    /**
     * Fetch candles for an instrument + timeframe within a time range,
     * oldest-first. JOIN FETCH instrument so CandleResponse.from() can
     * call getInstrument().getSymbol() without a LazyInitializationException.
     */
    @Query("""
            SELECT c FROM Candle c
            JOIN FETCH c.instrument
            WHERE c.brokerInstrument.id = :brokerInstrumentId
              AND c.timeframe = :timeframe
              AND c.openTime >= :from
              AND c.openTime <= :to
            ORDER BY c.openTime ASC
            """)
    List<Candle> findByBrokerInstrumentTimeframeAndRange(
            @Param("brokerInstrumentId") UUID brokerInstrumentId,
            @Param("timeframe") String timeframe,
            @Param("from") Instant from,
            @Param("to") Instant to,
            Pageable pageable);

    /**
     * Fetch the most recent N candles for an instrument + timeframe (newest first).
     * JOIN FETCH instrument for the same reason as above.
     */
    @Query("""
            SELECT c FROM Candle c
            JOIN FETCH c.instrument
            WHERE c.brokerInstrument.id = :brokerInstrumentId
              AND c.timeframe = :timeframe
            ORDER BY c.openTime DESC
            """)
    List<Candle> findLatestByBrokerInstrumentAndTimeframe(
            @Param("brokerInstrumentId") UUID brokerInstrumentId,
            @Param("timeframe") String timeframe,
            Pageable pageable);

    /**
     * Find the most recent candle open time for a broker instrument + timeframe.
     * Used to determine where to resume a backfill.
     */
    @Query("""
            SELECT MAX(c.openTime) FROM Candle c
            WHERE c.brokerInstrument.id = :brokerInstrumentId
              AND c.timeframe = :timeframe
            """)
    Optional<Instant> findLatestCandleTime(
            @Param("brokerInstrumentId") UUID brokerInstrumentId,
            @Param("timeframe") String timeframe);

    long countByBrokerInstrumentIdAndTimeframe(UUID brokerInstrumentId, String timeframe);

    /** Broker sources that actually contain candles for an instrument/timeframe. */
    @Query("""
            SELECT new com.loriginal.lft.market.dto.CandleSourceResponse(
                b.id, b.brokerName, b.brokerSymbol, COUNT(c), MAX(c.openTime))
            FROM Candle c
            JOIN c.brokerInstrument b
            WHERE c.instrument.id = :instrumentId
              AND c.timeframe = :timeframe
              AND b.active = true
            GROUP BY b.id, b.brokerName, b.brokerSymbol
            ORDER BY b.brokerName, b.brokerSymbol
            """)
    List<com.loriginal.lft.market.dto.CandleSourceResponse> findStoredSources(
            @Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe);


    /**
     * Compatibility reads for instrument-wide analysis. These deliberately
     * return data only when exactly one broker series exists for the
     * instrument/timeframe; analysis must never silently combine broker feeds.
     */
    @Query("""
            SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END FROM Candle c
            WHERE c.instrument.id = :instrumentId
              AND c.timeframe = :timeframe
              AND c.timeStatus = :timeStatus
              AND (SELECT COUNT(DISTINCT c2.brokerInstrument.id) FROM Candle c2
                   WHERE c2.instrument.id = :instrumentId
                     AND c2.timeframe = :timeframe) = 1
            """)
    boolean existsByInstrumentIdAndTimeframeAndTimeStatus(
            @Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe,
            @Param("timeStatus") TimeStatus timeStatus);

    @Query("""
            SELECT c FROM Candle c
            JOIN FETCH c.instrument
            WHERE c.instrument.id = :instrumentId
              AND c.timeframe = :timeframe
              AND c.openTime >= :from
              AND c.openTime <= :to
              AND (SELECT COUNT(DISTINCT c2.brokerInstrument.id) FROM Candle c2
                   WHERE c2.instrument.id = :instrumentId
                     AND c2.timeframe = :timeframe) = 1
            ORDER BY c.openTime ASC
            """)
    List<Candle> findByInstrumentTimeframeAndRange(
            @Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe,
            @Param("from") Instant from,
            @Param("to") Instant to,
            Pageable pageable);

    @Query("""
            SELECT c FROM Candle c
            JOIN FETCH c.instrument
            WHERE c.instrument.id = :instrumentId
              AND c.timeframe = :timeframe
              AND (SELECT COUNT(DISTINCT c2.brokerInstrument.id) FROM Candle c2
                   WHERE c2.instrument.id = :instrumentId
                     AND c2.timeframe = :timeframe) = 1
            ORDER BY c.openTime DESC
            """)
    List<Candle> findLatestByInstrumentAndTimeframe(
            @Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe,
            Pageable pageable);


    // ── S4: raw broker time and timestamp convention ─────────────────────────

    /** Latest stored raw broker time of a series. Incremental ingestion resumes after it. */
    @Query("""
            SELECT MAX(c.serverTimeRaw) FROM Candle c
            WHERE c.brokerInstrument.id = :brokerInstrumentId
              AND c.timeframe = :timeframe
            """)
    Optional<Long> findMaxServerTimeRaw(
            @Param("brokerInstrumentId") UUID brokerInstrumentId,
            @Param("timeframe") String timeframe);

    /** Stored candles of a series with the given raw times (duplicate / conflict detection). */
    @Query("""
            SELECT c FROM Candle c
            WHERE c.brokerInstrument.id = :brokerInstrumentId
              AND c.timeframe = :timeframe
              AND c.serverTimeRaw IN :raws
            """)
    List<Candle> findByServerTimeRaws(
            @Param("brokerInstrumentId") UUID brokerInstrumentId,
            @Param("timeframe") String timeframe,
            @Param("raws") Collection<Long> raws);

    /** True if the broker series holds rows with this convention (used to block mixing). */
    boolean existsByBrokerInstrumentIdAndTimeframeAndTimeStatus(
            UUID brokerInstrumentId, String timeframe, TimeStatus timeStatus);

    /** True if this broker-specific series has UTC rows produced by another time rule. */
    boolean existsByBrokerInstrumentIdAndTimeframeAndTzRuleIdNot(
            UUID brokerInstrumentId, String timeframe, String tzRuleId);
}
