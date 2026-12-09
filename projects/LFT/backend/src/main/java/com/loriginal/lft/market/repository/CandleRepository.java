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

    /** True if a canonical instrument already has UTC rows produced by another time rule. */
    boolean existsByBrokerInstrumentIdAndTimeframeAndTzRuleIdNot(
            UUID instrumentId, String timeframe, String tzRuleId);

    /** True if the canonical instrument series holds rows with this convention. */
    boolean existsByBrokerInstrumentIdAndTimeframeAndTimeStatus(
            UUID instrumentId, String timeframe, TimeStatus timeStatus);
}
