package com.loriginal.lft.analytics.repository;

import com.loriginal.lft.analytics.entity.SupportResistanceLevel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface SupportResistanceLevelRepository extends JpaRepository<SupportResistanceLevel, UUID> {

    @Query("""
            SELECT l FROM SupportResistanceLevel l
            JOIN FETCH l.instrument
            WHERE l.instrument.id = :instrumentId
              AND l.timeframe      = :timeframe
              AND l.active         = true
            ORDER BY l.priceZoneLow ASC
            """)
    List<SupportResistanceLevel> findActiveByInstrumentAndTimeframe(
            @Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe);
}
