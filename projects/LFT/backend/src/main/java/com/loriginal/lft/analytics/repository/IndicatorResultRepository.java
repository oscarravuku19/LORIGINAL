package com.loriginal.lft.analytics.repository;

import com.loriginal.lft.analytics.entity.IndicatorResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface IndicatorResultRepository extends JpaRepository<IndicatorResult, UUID> {

    @Query("""
            SELECT r FROM IndicatorResult r
            JOIN FETCH r.instrument
            WHERE r.instrument.id   = :instrumentId
              AND r.timeframe        = :timeframe
              AND r.indicatorName    = :name
              AND r.indicatorPeriod  = :period
              AND r.candleTime      >= :from
              AND r.candleTime      <= :to
            ORDER BY r.candleTime ASC
            """)
    List<IndicatorResult> findByRange(
            @Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe,
            @Param("name") String name,
            @Param("period") int period,
            @Param("from") Instant from,
            @Param("to") Instant to);

    boolean existsByInstrumentIdAndTimeframeAndCandleTimeAndIndicatorNameAndIndicatorPeriod(
            UUID instrumentId, String timeframe, Instant candleTime,
            String indicatorName, int indicatorPeriod);
}
