package com.loriginal.lft.analytics.repository;

import com.loriginal.lft.analytics.entity.SwingPoint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface SwingPointRepository extends JpaRepository<SwingPoint, UUID> {

    @Query("""
            SELECT s FROM SwingPoint s
            JOIN FETCH s.instrument
            WHERE s.instrument.id = :instrumentId
              AND s.timeframe      = :timeframe
              AND s.candleTime    >= :from
              AND s.candleTime    <= :to
            ORDER BY s.candleTime ASC
            """)
    List<SwingPoint> findByRange(
            @Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe,
            @Param("from") Instant from,
            @Param("to") Instant to);

    boolean existsByInstrumentIdAndTimeframeAndCandleTimeAndSwingTypeAndLookback(
            UUID instrumentId, String timeframe, Instant candleTime,
            String swingType, int lookback);
}
