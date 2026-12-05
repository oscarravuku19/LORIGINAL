package com.loriginal.lft.accounts.controller;

import com.loriginal.lft.accounts.dto.AuthenticatedUserResponse;
import com.loriginal.lft.accounts.dto.LoginRequest;
import com.loriginal.lft.accounts.dto.LoginResponse;
import com.loriginal.lft.accounts.dto.LogoutRequest;
import com.loriginal.lft.accounts.dto.RefreshRequest;
import com.loriginal.lft.accounts.entity.SystemUser;
import com.loriginal.lft.accounts.repository.SystemUserRepository;
import com.loriginal.lft.accounts.service.AuthService;
import com.loriginal.lft.accounts.service.RefreshTokenService.RefreshTokenException;
import com.loriginal.lft.common.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;
import java.util.UUID;

/**
 * Authentication endpoints: login, refresh, logout and current-user.
 *
 * <p>Controllers are kept thin — all business logic lives in {@link AuthService}.</p>
 */
@RestController
@RequestMapping("/api/v1/accounts")
public class AuthController {

    private final AuthService authService;
    private final SystemUserRepository userRepository;

    public AuthController(
            AuthService authService,
            SystemUserRepository userRepository
    ) {
        this.authService = authService;
        this.userRepository = userRepository;
    }

    // ── POST /login ───────────────────────────────────────────────────────────

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResponse>> login(
            @Valid @RequestBody LoginRequest request
    ) {
        try {
            LoginResponse response = authService.login(
                    request.email(),
                    request.password()
            );

            return ResponseEntity.ok(
                    ApiResponse.success("Login successful.", response));

        } catch (BadCredentialsException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error("Invalid email or password."));
        }
    }

    // ── POST /refresh ─────────────────────────────────────────────────────────

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<LoginResponse>> refresh(
            @Valid @RequestBody RefreshRequest request
    ) {
        try {
            LoginResponse response = authService.refresh(request.refreshToken());
            return ResponseEntity.ok(ApiResponse.success("Token refreshed.", response));

        } catch (RefreshTokenException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    // ── POST /logout ──────────────────────────────────────────────────────────

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(
            @Valid @RequestBody LogoutRequest request
    ) {
        authService.logout(request.refreshToken());
        return ResponseEntity.ok(ApiResponse.success(
                "Logged out successfully. The access token remains valid until it expires.", null));
    }

    // ── GET /me ───────────────────────────────────────────────────────────────

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<AuthenticatedUserResponse>> currentUser(
            Authentication authentication
    ) {
        UUID userId = UUID.fromString(authentication.getName());

        Optional<SystemUser> userOptional =
                userRepository.findById(userId)
                        .filter(SystemUser::isActive);

        if (userOptional.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error("Authentication is no longer valid."));
        }

        SystemUser user = userOptional.get();

        AuthenticatedUserResponse response = new AuthenticatedUserResponse(
                user.getId(),
                user.getEmail(),
                user.getFirstName(),
                user.getLastName(),
                user.getRole(),
                user.getCreatedAt()
        );

        return ResponseEntity.ok(ApiResponse.success("Authenticated user retrieved.", response));
    }
}
