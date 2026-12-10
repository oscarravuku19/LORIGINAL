package com.loriginal.lft.analytics.repository;

import com.loriginal.lft.analytics.entity.StructureEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface StructureEventRepository extends JpaRepository<StructureEvent, UUID> {

    boolean existsByInstrumentIdAndTimeframeAndEventTypeAndDirectionAndPivotTimeAndBreakTime(
            UUID instrumentId, String timeframe, String eventType, String direction,
            Instant pivotTime, Instant breakTime);

    @Query("""
            SELECT e FROM StructureEvent e
            JOIN FETCH e.instrument
            WHERE e.instrument.id = :instrumentId
              AND e.timeframe = :timeframe
              AND e.breakTime >= :from
              AND e.breakTime <= :to
            ORDER BY e.breakTime ASC
            """)
    List<StructureEvent> findByRange(
            @Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe,
            @Param("from") Instant from,
            @Param("to") Instant to);
}