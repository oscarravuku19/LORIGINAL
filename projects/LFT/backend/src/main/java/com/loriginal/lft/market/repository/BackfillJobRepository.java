package com.loriginal.lft.market.repository;

import com.loriginal.lft.market.entity.BackfillJob;
import com.loriginal.lft.market.entity.BackfillJob.Status;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BackfillJobRepository extends JpaRepository<BackfillJob, UUID> {

    List<BackfillJob> findAllByOrderByCreatedAtDesc();

    List<BackfillJob> findByStatus(Status status);

    /**
     * Find any currently running job — used to enforce single-job concurrency.
     */
    Optional<BackfillJob> findFirstByStatus(Status status);

    @Query("""
            SELECT j FROM BackfillJob j
            JOIN FETCH j.brokerInstrument bi
            JOIN FETCH bi.instrument
            WHERE j.id = :id
            """)
    Optional<BackfillJob> findByIdWithDetails(@Param("id") UUID id);

    @Query("""
            SELECT j FROM BackfillJob j
            JOIN FETCH j.brokerInstrument bi
            JOIN FETCH bi.instrument
            ORDER BY j.createdAt DESC
            """)
    List<BackfillJob> findAllWithDetails();
}
