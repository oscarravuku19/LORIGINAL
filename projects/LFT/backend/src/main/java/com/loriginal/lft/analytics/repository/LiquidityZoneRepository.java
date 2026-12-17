package com.loriginal.lft.analytics.repository;

import com.loriginal.lft.analytics.entity.LiquidityZone;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LiquidityZoneRepository extends JpaRepository<LiquidityZone, UUID> {
    Optional<LiquidityZone> findByInstrument_IdAndTimeframeAndZoneTypeAndFirstSeenAt(
            UUID instrumentId, String timeframe, String zoneType, Instant firstSeenAt);

    @Query("""
            SELECT z FROM LiquidityZone z
            JOIN FETCH z.instrument
            WHERE z.instrument.id = :instrumentId
              AND z.timeframe = :timeframe
              AND z.firstSeenAt >= :from
              AND z.firstSeenAt <= :to
            ORDER BY z.firstSeenAt ASC
            """)
    List<LiquidityZone> findByRange(@Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe, @Param("from") Instant from, @Param("to") Instant to);
}
