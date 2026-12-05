package com.loriginal.lft.accounts.service;

import com.loriginal.lft.accounts.entity.RefreshToken;
import com.loriginal.lft.accounts.entity.SystemUser;
import com.loriginal.lft.accounts.repository.RefreshTokenRepository;
import com.loriginal.lft.accounts.service.RefreshTokenService.RefreshTokenException;
import com.loriginal.lft.accounts.service.RefreshTokenService.RotationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    @Mock private RefreshTokenRepository repository;

    private RefreshTokenService service;
    private SystemUser user;

    @BeforeEach
    void setUp() {
        service = new RefreshTokenService(repository, 604_800_000L);

        user = new SystemUser();
        user.setId(UUID.randomUUID());
        user.setEmail("test@example.com");
        user.setRole("USER");
        user.setActive(true);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
    }

    // ── createToken ───────────────────────────────────────────────────────────

    @Test
    void shouldCreateAndPersistToken() {
        when(repository.save(any(RefreshToken.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        String raw = service.createToken(user);

        assertNotNull(raw);
        assertFalse(raw.isBlank());

        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(repository).save(captor.capture());

        RefreshToken saved = captor.getValue();
        assertEquals(RefreshTokenService.hash(raw), saved.getTokenHash());
        assertEquals(user, saved.getUser());
        assertFalse(saved.isRevoked());
        assertFalse(saved.isExpired());
    }

    @Test
    void shouldGenerateDifferentRawTokensEachTime() {
        when(repository.save(any(RefreshToken.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        String t1 = service.createToken(user);
        String t2 = service.createToken(user);

        assertNotEquals(t1, t2);
    }

    // ── rotate ────────────────────────────────────────────────────────────────

    @Test
    void shouldRotateValidToken() {
        String rawOld = "old-raw-token-value";
        UUID familyId = UUID.randomUUID();

        RefreshToken stored = buildActiveToken(rawOld, familyId);

        when(repository.findByTokenHash(RefreshTokenService.hash(rawOld)))
                .thenReturn(Optional.of(stored));
        when(repository.save(any(RefreshToken.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(repository.findByTokenHash(argThat(h -> !h.equals(RefreshTokenService.hash(rawOld)))))
                .thenReturn(Optional.empty());

        RotationResult result = service.rotate(rawOld);

        assertNotNull(result.rawToken());
        assertNotEquals(rawOld, result.rawToken());
        assertEquals(user, result.user());

        // Old token must be revoked
        assertNotNull(stored.getRevokedAt());
    }

    @Test
    void shouldRejectUnknownToken() {
        when(repository.findByTokenHash(anyString())).thenReturn(Optional.empty());

        assertThrows(RefreshTokenException.class, () -> service.rotate("unknown-token"));
    }

    @Test
    void shouldDetectReuseAndRevokeFamily() {
        String rawReused = "already-revoked-token";
        UUID familyId = UUID.randomUUID();

        RefreshToken revoked = buildActiveToken(rawReused, familyId);
        revoked.setRevokedAt(Instant.now().minusSeconds(60));

        when(repository.findByTokenHash(RefreshTokenService.hash(rawReused)))
                .thenReturn(Optional.of(revoked));

        RefreshTokenException ex = assertThrows(RefreshTokenException.class,
                () -> service.rotate(rawReused));

        assertTrue(ex.getMessage().contains("reuse detected"), "Expected reuse message");
        verify(repository).revokeFamily(eq(familyId), any(Instant.class));
    }

    @Test
    void shouldRejectExpiredToken() {
        String rawExpired = "expired-token-value";
        RefreshToken expired = buildActiveToken(rawExpired, UUID.randomUUID());
        expired.setExpiresAt(Instant.now().minusSeconds(3600));

        when(repository.findByTokenHash(RefreshTokenService.hash(rawExpired)))
                .thenReturn(Optional.of(expired));

        RefreshTokenException ex = assertThrows(RefreshTokenException.class,
                () -> service.rotate(rawExpired));

        assertTrue(ex.getMessage().toLowerCase().contains("expired"));
        verify(repository).revokeByHash(eq(RefreshTokenService.hash(rawExpired)), any(Instant.class));
    }

    // ── revoke ────────────────────────────────────────────────────────────────

    @Test
    void shouldRevokeByHash() {
        String raw = "logout-token";
        service.revoke(raw);

        verify(repository).revokeByHash(
                eq(RefreshTokenService.hash(raw)), any(Instant.class));
    }

    // ── hash ──────────────────────────────────────────────────────────────────

    @Test
    void hashShouldBeDeterministic() {
        String h1 = RefreshTokenService.hash("some-token");
        String h2 = RefreshTokenService.hash("some-token");
        assertEquals(h1, h2);
    }

    @Test
    void hashShouldDifferForDifferentInputs() {
        assertNotEquals(
                RefreshTokenService.hash("token-a"),
                RefreshTokenService.hash("token-b"));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private RefreshToken buildActiveToken(String rawToken, UUID familyId) {
        RefreshToken t = new RefreshToken();
        t.setId(UUID.randomUUID());
        t.setUser(user);
        t.setTokenHash(RefreshTokenService.hash(rawToken));
        t.setFamilyId(familyId);
        t.setExpiresAt(Instant.now().plusSeconds(604_800));
        t.setCreatedAt(Instant.now());
        return t;
    }
}
