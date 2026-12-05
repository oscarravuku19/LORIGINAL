package com.loriginal.lft.security;

import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private JwtService jwtService;
    private UUID userId;

    /**
     * 32-byte key (256 bits) → HS256.
     * Generated with: Base64.getEncoder().encodeToString(new byte[32])
     */
    private static final String TEST_SECRET =
            Base64.getEncoder().encodeToString(new byte[32]);

    @BeforeEach
    void setUp() {
        jwtService = new JwtService(TEST_SECRET, 900_000L);
        userId = UUID.randomUUID();
    }

    @Test
    void shouldGenerateAndExtractUserId() {
        String token = jwtService.generateToken(userId, "USER");

        UUID extracted = jwtService.extractUserId(token);

        assertEquals(userId, extracted);
    }

    @Test
    void shouldExtractRoleClaim() {
        String token = jwtService.generateToken(userId, "USER");

        assertEquals("USER", jwtService.extractRole(token));
    }

    @Test
    void shouldReturnExpirationSeconds() {
        assertEquals(900L, jwtService.getExpirationSeconds());
    }

    @Test
    void shouldRejectTokenSignedWithDifferentKey() {
        String otherSecret =
                Base64.getEncoder().encodeToString("different-key-32-bytes-padding!!".getBytes());
        JwtService otherService = new JwtService(otherSecret, 900_000L);

        String tokenFromOther = otherService.generateToken(userId, "USER");

        assertThrows(JwtException.class, () -> jwtService.extractUserId(tokenFromOther));
    }

    @Test
    void shouldRejectMalformedToken() {
        assertThrows(JwtException.class,
                () -> jwtService.extractUserId("this.is.not.a.valid.jwt"));
    }

    @Test
    void shouldRejectExpiredToken() throws InterruptedException {
        JwtService shortLived = new JwtService(TEST_SECRET, 1L); // 1 ms expiry
        String token = shortLived.generateToken(userId, "USER");
        Thread.sleep(10);

        assertThrows(JwtException.class, () -> shortLived.extractUserId(token));
    }

    @Test
    void shouldRejectEmptyToken() {
        assertThrows(Exception.class, () -> jwtService.extractUserId(""));
    }

    @Test
    void shouldRejectNullKeyAtConstruction() {
        assertThrows(Exception.class,
                () -> new JwtService(null, 900_000L));
    }

    @Test
    void shouldRejectZeroExpiration() {
        assertThrows(IllegalArgumentException.class,
                () -> new JwtService(TEST_SECRET, 0L));
    }
}
