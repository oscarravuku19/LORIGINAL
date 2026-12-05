package com.loriginal.lft.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Responsible for generating and validating JWT access tokens.
 *
 * <p>Subject is the user's UUID string.
 * A {@code role} claim carries the user's single role (e.g. "USER").
 * Tokens are signed with HMAC-SHA-256 (or stronger, depending on key length)
 * via the JJWT library.</p>
 *
 * <p>The signing key is read from {@code LFT_JWT_SECRET} (Base64-encoded).
 * It must never appear in logs or source control.</p>
 */
@Service
public class JwtService {

    static final String CLAIM_ROLE = "role";
    static final String ISSUER = "lft-backend";

    private final SecretKey signingKey;
    private final long expirationMs;

    public JwtService(
            @Value("${lft.jwt.secret}") String base64Secret,
            @Value("${lft.jwt.expiration-ms:900000}") long expirationMs
    ) {
        if (expirationMs <= 0) {
            throw new IllegalArgumentException("JWT expiration must be greater than zero.");
        }
        byte[] keyBytes = Decoders.BASE64.decode(base64Secret);
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.expirationMs = expirationMs;
    }

    /**
     * Generate a signed access token.
     *
     * @param userId the user's UUID (used as subject)
     * @param role   the user's role (e.g. "USER")
     */
    public String generateToken(UUID userId, String role) {
        Instant now = Instant.now();
        Instant expiresAt = now.plusMillis(expirationMs);

        return Jwts.builder()
                .issuer(ISSUER)
                .subject(userId.toString())
                .claim(CLAIM_ROLE, role)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(signingKey)
                .compact();
    }

    /**
     * Extract the user's UUID from a valid token.
     *
     * @throws JwtException if the token is invalid, expired or tampered
     */
    public UUID extractUserId(String token) {
        String subject = extractAllClaims(token).getSubject();
        return UUID.fromString(subject);
    }

    /**
     * Extract the role claim from a valid token.
     *
     * @throws JwtException if the token is invalid, expired or tampered
     */
    public String extractRole(String token) {
        return extractAllClaims(token).get(CLAIM_ROLE, String.class);
    }

    public long getExpirationSeconds() {
        return expirationMs / 1000;
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(signingKey)
                .requireIssuer(ISSUER)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
