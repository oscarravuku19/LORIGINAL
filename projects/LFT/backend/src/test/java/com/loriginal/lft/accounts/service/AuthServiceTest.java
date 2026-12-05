package com.loriginal.lft.accounts.service;

import com.loriginal.lft.accounts.dto.LoginResponse;
import com.loriginal.lft.accounts.entity.SystemUser;
import com.loriginal.lft.accounts.repository.SystemUserRepository;
import com.loriginal.lft.accounts.service.RefreshTokenService.RefreshTokenException;
import com.loriginal.lft.accounts.service.RefreshTokenService.RotationResult;
import com.loriginal.lft.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock private SystemUserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtService jwtService;
    @Mock private RefreshTokenService refreshTokenService;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(
                userRepository, passwordEncoder, jwtService, refreshTokenService);
    }

    // ── Login ─────────────────────────────────────────────────────────────────

    @Test
    void shouldLoginActiveUserAndReturnTokens() {
        SystemUser user = createActiveUser();
        UUID userId = user.getId();

        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("Correct-Password-2026!", "bcrypt-hash")).thenReturn(true);
        when(jwtService.generateToken(userId, "USER")).thenReturn("access.jwt.token");
        when(jwtService.getExpirationSeconds()).thenReturn(900L);
        when(refreshTokenService.createToken(user)).thenReturn("raw-refresh-token");

        LoginResponse response = authService.login(" Test@Example.com ", "Correct-Password-2026!");

        assertEquals("Bearer", response.tokenType());
        assertEquals("access.jwt.token", response.accessToken());
        assertEquals(900L, response.expiresInSeconds());
        assertEquals("raw-refresh-token", response.refreshToken());
        assertEquals("test@example.com", response.user().email());
        assertEquals("USER", response.user().role());

        verify(userRepository).findByEmail("test@example.com");
        verify(jwtService).generateToken(userId, "USER");
        verify(refreshTokenService).createToken(user);
    }

    @Test
    void shouldRejectIncorrectPassword() {
        SystemUser user = createActiveUser();

        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("Wrong!", "bcrypt-hash")).thenReturn(false);

        assertThrows(BadCredentialsException.class,
                () -> authService.login("test@example.com", "Wrong!"));

        verify(jwtService, never()).generateToken(any(), anyString());
        verify(refreshTokenService, never()).createToken(any());
    }

    @Test
    void shouldRejectUnknownEmail() {
        when(userRepository.findByEmail("missing@example.com")).thenReturn(Optional.empty());

        assertThrows(BadCredentialsException.class,
                () -> authService.login("missing@example.com", "Password-2026!"));

        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    void shouldRejectInactiveAccount() {
        SystemUser user = createActiveUser();
        user.setActive(false);

        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user));

        assertThrows(BadCredentialsException.class,
                () -> authService.login("test@example.com", "Password-2026!"));

        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    // ── Refresh ───────────────────────────────────────────────────────────────

    @Test
    void shouldRefreshAndReturnNewTokens() {
        SystemUser user = createActiveUser();
        RotationResult rotation = new RotationResult("new-raw-refresh", user);

        when(refreshTokenService.rotate("old-refresh")).thenReturn(rotation);
        when(jwtService.generateToken(user.getId(), "USER")).thenReturn("new.access.token");
        when(jwtService.getExpirationSeconds()).thenReturn(900L);

        LoginResponse response = authService.refresh("old-refresh");

        assertEquals("new.access.token", response.accessToken());
        assertEquals("new-raw-refresh", response.refreshToken());
    }

    @Test
    void shouldPropagateRefreshTokenException() {
        when(refreshTokenService.rotate("bad-token"))
                .thenThrow(new RefreshTokenException("Invalid refresh token."));

        assertThrows(RefreshTokenException.class,
                () -> authService.refresh("bad-token"));
    }

    // ── Logout ────────────────────────────────────────────────────────────────

    @Test
    void shouldDelegateLogoutToRefreshTokenService() {
        authService.logout("some-refresh-token");
        verify(refreshTokenService).revoke("some-refresh-token");
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private SystemUser createActiveUser() {
        SystemUser user = new SystemUser();
        user.setId(UUID.randomUUID());
        user.setEmail("test@example.com");
        user.setPasswordHash("bcrypt-hash");
        user.setFirstName("Test");
        user.setLastName("User");
        user.setRole("USER");
        user.setActive(true);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        return user;
    }
}
