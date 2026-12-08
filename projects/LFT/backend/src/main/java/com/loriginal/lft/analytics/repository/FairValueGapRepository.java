package com.loriginal.lft.analytics.repository;

import com.loriginal.lft.analytics.entity.FairValueGap;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FairValueGapRepository extends JpaRepository<FairValueGap, UUID> {

    Optional<FairValueGap> findByInstrument_IdAndTimeframeAndFormationTime(
            UUID instrumentId, String timeframe, Instant formationTime);

    @Query("""
            SELECT g FROM FairValueGap g
            JOIN FETCH g.instrument
            WHERE g.instrument.id = :instrumentId
              AND g.timeframe = :timeframe
              AND g.formationTime >= :from
              AND g.formationTime <= :to
            ORDER BY g.formationTime ASC
            """)
    List<FairValueGap> findByRange(
            @Param("instrumentId") UUID instrumentId,
            @Param("timeframe") String timeframe,
            @Param("from") Instant from,
            @Param("to") Instant to);
}
