package com.loriginal.lft.market.repository;

import com.loriginal.lft.market.entity.Candle;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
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
            WHERE c.instrument.id = :instrumentId
              AND c.timeframe = :timeframe
              AND c.openTime >= :from
              AND c.openTime <= :to
            ORDER BY c.openTime ASC
            """)
    List<Candle> findByInstrumentTimeframeAndRange(
            @Param("instrumentId") UUID instrumentId,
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
            WHERE c.instrument.id = :instrumentId
              AND c.timeframe = :timeframe
            ORDER BY c.openTime DESC
            """)
    List<Candle> findLatestByInstrumentAndTimeframe(
            @Param("instrumentId") UUID instrumentId,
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

    boolean existsByBrokerInstrumentIdAndTimeframeAndOpenTime(
            UUID brokerInstrumentId, String timeframe, Instant openTime);

    long countByInstrumentIdAndTimeframe(UUID instrumentId, String timeframe);
}
