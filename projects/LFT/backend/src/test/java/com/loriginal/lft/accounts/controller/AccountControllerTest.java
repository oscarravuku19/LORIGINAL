package com.loriginal.lft.accounts.controller;

import com.loriginal.lft.accounts.entity.SystemUser;
import com.loriginal.lft.accounts.repository.SystemUserRepository;
import com.loriginal.lft.accounts.service.AuthService;
import com.loriginal.lft.accounts.service.SystemUserService;
import com.loriginal.lft.config.PasswordConfig;
import com.loriginal.lft.config.SecurityConfig;
import com.loriginal.lft.security.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {AccountController.class, AuthController.class})
@Import({SecurityConfig.class, PasswordConfig.class, JwtService.class})
@ActiveProfiles("test")
class AccountControllerTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean SystemUserService userService;
    @MockitoBean AuthService authService;
    @MockitoBean SystemUserRepository userRepository;

    // ── POST /register ────────────────────────────────────────────────────────

    @Test
    void registerShouldReturn201OnSuccess() throws Exception {
        SystemUser user = buildUser();
        when(userService.registerUser(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(user);

        mockMvc.perform(post("/api/v1/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "test@example.com",
                                  "password": "LFT-Test-Password-2026!",
                                  "firstName": "Test",
                                  "lastName": "User"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.email").value("test@example.com"))
                .andExpect(jsonPath("$.data.role").value("USER"))
                // Must not expose password
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
    }

    @Test
    void registerShouldReturn400WhenEmailMissing() throws Exception {
        mockMvc.perform(post("/api/v1/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "password": "LFT-Test-Password-2026!",
                                  "firstName": "Test",
                                  "lastName": "User"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void registerShouldReturn400WhenPasswordTooShort() throws Exception {
        mockMvc.perform(post("/api/v1/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "test@example.com",
                                  "password": "short",
                                  "firstName": "Test",
                                  "lastName": "User"
                                }
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void registerShouldReturn409WhenEmailExists() throws Exception {
        when(userService.registerUser(anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new IllegalArgumentException("An account with this email already exists."));

        mockMvc.perform(post("/api/v1/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "test@example.com",
                                  "password": "LFT-Test-Password-2026!",
                                  "firstName": "Test",
                                  "lastName": "User"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void registerShouldReturn400WhenEmailFormatInvalid() throws Exception {
        mockMvc.perform(post("/api/v1/accounts/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "not-valid",
                                  "password": "LFT-Test-Password-2026!",
                                  "firstName": "Test",
                                  "lastName": "User"
                                }
                                """))
                .andExpect(status().isBadRequest());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private SystemUser buildUser() {
        SystemUser u = new SystemUser();
        u.setId(UUID.randomUUID());
        u.setEmail("test@example.com");
        u.setFirstName("Test");
        u.setLastName("User");
        u.setRole("USER");
        u.setActive(true);
        u.setCreatedAt(Instant.now());
        u.setUpdatedAt(Instant.now());
        return u;
    }
}
