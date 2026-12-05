package com.loriginal.lft.accounts.repository;

import com.loriginal.lft.accounts.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /**
     * Revoke every non-revoked token in a family (reuse-detection response).
     */
    @Modifying
    @Query("""
            UPDATE RefreshToken t
            SET t.revokedAt = :now
            WHERE t.familyId = :familyId
              AND t.revokedAt IS NULL
            """)
    int revokeFamily(@Param("familyId") UUID familyId, @Param("now") Instant now);

    /**
     * Revoke a single token by its hash.
     */
    @Modifying
    @Query("""
            UPDATE RefreshToken t
            SET t.revokedAt = :now
            WHERE t.tokenHash = :hash
              AND t.revokedAt IS NULL
            """)
    int revokeByHash(@Param("hash") String hash, @Param("now") Instant now);
}
