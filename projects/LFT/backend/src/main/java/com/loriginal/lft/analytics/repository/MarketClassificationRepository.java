package com.loriginal.lft.analytics.repository;

import com.loriginal.lft.analytics.entity.MarketClassification;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface MarketClassificationRepository extends JpaRepository<MarketClassification, UUID> {

    @Query("""
            SELECT c FROM MarketClassification c
            JOIN FETCH c.instrument
            WHERE c.instrument.id = :instrumentId
              AND c.timeframe      = :timeframe
              AND c.candleTime    >= :from
              AND c.candleTime    <= :to
            ORDER BY c.candleTime ASC
            """)
    List<MarketClassification> findByRange(
            @Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe,
            @Param("from") Instant from,
            @Param("to") Instant to);

    @Query("""
            SELECT c FROM MarketClassification c
            JOIN FETCH c.instrument
            WHERE c.instrument.id = :instrumentId
              AND c.timeframe      = :timeframe
            ORDER BY c.candleTime DESC
            """)
    List<MarketClassification> findLatest(
            @Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe,
            Pageable pageable);

    boolean existsByInstrumentIdAndTimeframeAndCandleTime(
            UUID instrumentId, String timeframe, Instant candleTime);
}
