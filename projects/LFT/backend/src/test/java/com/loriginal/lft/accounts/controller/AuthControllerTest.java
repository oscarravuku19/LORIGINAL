package com.loriginal.lft.accounts.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loriginal.lft.accounts.dto.AuthenticatedUserResponse;
import com.loriginal.lft.accounts.dto.LoginResponse;
import com.loriginal.lft.accounts.entity.SystemUser;
import com.loriginal.lft.accounts.repository.SystemUserRepository;
import com.loriginal.lft.accounts.service.AuthService;
import com.loriginal.lft.accounts.service.RefreshTokenService.RefreshTokenException;
import com.loriginal.lft.config.PasswordConfig;
import com.loriginal.lft.config.SecurityConfig;
import com.loriginal.lft.security.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {AuthController.class, AccountController.class})
@Import({SecurityConfig.class, PasswordConfig.class, JwtService.class})
@ActiveProfiles("test")
class AuthControllerTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @MockitoBean AuthService authService;
    @MockitoBean SystemUserRepository userRepository;

    private static final UUID USER_ID = UUID.randomUUID();
    private static final String USER_EMAIL = "test@example.com";

    // ── POST /login ───────────────────────────────────────────────────────────

    @Test
    void loginShouldReturn200WithTokens() throws Exception {
        LoginResponse response = buildLoginResponse();
        when(authService.login(USER_EMAIL, "Password-2026!")).thenReturn(response);

        mockMvc.perform(post("/api/v1/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"test@example.com","password":"Password-2026!"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.accessToken").value("access.token"))
                .andExpect(jsonPath("$.data.refreshToken").value("refresh.token"))
                .andExpect(jsonPath("$.data.user.email").value(USER_EMAIL))
                .andExpect(jsonPath("$.data.user.role").value("USER"))
                // Must never expose password hash
                .andExpect(jsonPath("$.data.user.passwordHash").doesNotExist());
    }

    @Test
    void loginShouldReturn401ForBadCredentials() throws Exception {
        when(authService.login(anyString(), anyString()))
                .thenThrow(new BadCredentialsException("Invalid email or password."));

        mockMvc.perform(post("/api/v1/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"test@example.com","password":"wrong"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Invalid email or password."));
    }

    @Test
    void loginShouldReturn400ForMissingEmail() throws Exception {
        mockMvc.perform(post("/api/v1/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"password":"Password-2026!"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void loginShouldReturn400ForInvalidEmailFormat() throws Exception {
        mockMvc.perform(post("/api/v1/accounts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"not-an-email","password":"Password-2026!"}
                                """))
                .andExpect(status().isBadRequest());
    }

    // ── POST /refresh ─────────────────────────────────────────────────────────

    @Test
    void refreshShouldReturn200WithNewTokens() throws Exception {
        LoginResponse response = buildLoginResponse();
        when(authService.refresh("valid-refresh-token")).thenReturn(response);

        mockMvc.perform(post("/api/v1/accounts/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"valid-refresh-token"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("access.token"))
                .andExpect(jsonPath("$.data.refreshToken").value("refresh.token"));
    }

    @Test
    void refreshShouldReturn401ForExpiredToken() throws Exception {
        when(authService.refresh("expired-token"))
                .thenThrow(new RefreshTokenException("Refresh token has expired."));

        mockMvc.perform(post("/api/v1/accounts/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"expired-token"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void refreshShouldReturn401ForRevokedToken() throws Exception {
        when(authService.refresh("revoked-token"))
                .thenThrow(new RefreshTokenException("Invalid refresh token."));

        mockMvc.perform(post("/api/v1/accounts/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"revoked-token"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    // ── POST /logout ──────────────────────────────────────────────────────────

    @Test
    void logoutShouldReturn200AndRevoke() throws Exception {
        doNothing().when(authService).logout("some-refresh-token");

        mockMvc.perform(post("/api/v1/accounts/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"some-refresh-token"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(authService).logout("some-refresh-token");
    }

    // ── GET /me ───────────────────────────────────────────────────────────────

    @Test
    void meShouldReturn401WithoutToken() throws Exception {
        mockMvc.perform(get("/api/v1/accounts/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void meShouldReturn200WithValidToken() throws Exception {
        SystemUser user = buildSystemUser();

        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        // Build a real JWT signed with the test secret
        String token = buildTestJwt();

        mockMvc.perform(get("/api/v1/accounts/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(USER_EMAIL))
                .andExpect(jsonPath("$.data.role").value("USER"))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private LoginResponse buildLoginResponse() {
        AuthenticatedUserResponse userResponse = new AuthenticatedUserResponse(
                USER_ID, USER_EMAIL, "Test", "User", "USER", Instant.now());
        return new LoginResponse("Bearer", "access.token", 900L, "refresh.token", userResponse);
    }

    private SystemUser buildSystemUser() {
        SystemUser user = new SystemUser();
        user.setId(USER_ID);
        user.setEmail(USER_EMAIL);
        user.setPasswordHash("bcrypt-hash");
        user.setFirstName("Test");
        user.setLastName("User");
        user.setRole("USER");
        user.setActive(true);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        return user;
    }

    /** Builds a JWT using the test secret from application-test.properties. */
    private String buildTestJwt() {
        // HS256 key: 32 zero bytes, Base64 = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
        java.util.Base64.Decoder dec = java.util.Base64.getDecoder();
        byte[] keyBytes = dec.decode("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        javax.crypto.SecretKey key = io.jsonwebtoken.security.Keys.hmacShaKeyFor(keyBytes);

        return io.jsonwebtoken.Jwts.builder()
                .issuer("lft-backend")
                .subject(USER_ID.toString())
                .claim("role", "USER")
                .issuedAt(java.util.Date.from(Instant.now()))
                .expiration(java.util.Date.from(Instant.now().plusSeconds(900)))
                .signWith(key)
                .compact();
    }
}
