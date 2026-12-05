package com.loriginal.lft.accounts.service;

import com.loriginal.lft.accounts.entity.RefreshToken;
import com.loriginal.lft.accounts.entity.SystemUser;
import com.loriginal.lft.accounts.repository.RefreshTokenRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Manages refresh-token lifecycle.
 *
 * <p>Raw tokens are 256-bit URL-safe Base64 strings generated with
 * {@link SecureRandom}. Only a SHA-256 hex digest is stored in the database.
 * The raw token is returned once to the caller and immediately discarded.</p>
 *
 * <p>Rotation: on each use, the old token is marked revoked and a new token
 * in the same family is issued. If a token that has already been used (revoked
 * and replaced) is presented again, the entire family is revoked — reuse
 * detection defence against token theft.</p>
 */
@Service
public class RefreshTokenService {

    private static final int RAW_BYTES = 32; // 256 bits

    private final RefreshTokenRepository repository;
    private final long refreshExpirationMs;
    private final SecureRandom secureRandom = new SecureRandom();

    public RefreshTokenService(
            RefreshTokenRepository repository,
            @Value("${lft.refresh-token.expiration-ms:604800000}") long refreshExpirationMs
    ) {
        this.repository = repository;
        this.refreshExpirationMs = refreshExpirationMs;
    }

    /**
     * Create and persist a brand-new refresh token for a user.
     * A fresh family UUID is assigned.
     *
     * @return the raw (unhashed) token string — return this to the client once
     */
    @Transactional
    public String createToken(SystemUser user) {
        return createTokenInFamily(user, UUID.randomUUID(), null);
    }

    /**
     * Rotate a refresh token: validate, revoke the old token, issue a new one
     * in the same family.
     *
     * @param rawToken the raw token from the client request
     * @return the raw replacement token
     * @throws RefreshTokenException if the token is unknown, revoked, expired,
     *                               or reuse is detected
     */
    @Transactional
    public RotationResult rotate(String rawToken) {
        String hash = hash(rawToken);

        RefreshToken stored = repository.findByTokenHash(hash)
                .orElseThrow(() -> new RefreshTokenException("Invalid refresh token."));

        if (stored.isRevoked()) {
            // Reuse detected — revoke the entire family
            repository.revokeFamily(stored.getFamilyId(), Instant.now());
            throw new RefreshTokenException(
                    "Refresh token reuse detected. All sessions in this family have been revoked.");
        }

        if (stored.isExpired()) {
            repository.revokeByHash(hash, Instant.now());
            throw new RefreshTokenException("Refresh token has expired. Please log in again.");
        }

        // Revoke the old token
        stored.setRevokedAt(Instant.now());
        repository.save(stored);

        // Issue a new token in the same family
        String newRaw = createTokenInFamily(stored.getUser(), stored.getFamilyId(), stored.getId());

        // Record the replacement pointer
        stored.setReplacedById(
                repository.findByTokenHash(hash(newRaw))
                        .map(RefreshToken::getId)
                        .orElse(null)
        );
        repository.save(stored);

        return new RotationResult(newRaw, stored.getUser());
    }

    /**
     * Revoke a specific raw token (logout).
     * Silently does nothing if the token is not found or already revoked.
     */
    @Transactional
    public void revoke(String rawToken) {
        repository.revokeByHash(hash(rawToken), Instant.now());
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private String createTokenInFamily(SystemUser user, UUID familyId, UUID replacedById) {
        byte[] bytes = new byte[RAW_BYTES];
        secureRandom.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        Instant now = Instant.now();

        RefreshToken token = new RefreshToken();
        token.setId(UUID.randomUUID());
        token.setUser(user);
        token.setTokenHash(hash(raw));
        token.setFamilyId(familyId);
        token.setExpiresAt(now.plusMillis(refreshExpirationMs));
        token.setCreatedAt(now);
        token.setReplacedById(replacedById);

        repository.save(token);
        return raw;
    }

    static String hash(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashBytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    // ── Nested types ──────────────────────────────────────────────────────────

    public record RotationResult(String rawToken, SystemUser user) {}

    public static class RefreshTokenException extends RuntimeException {
        public RefreshTokenException(String message) {
            super(message);
        }
    }
}
