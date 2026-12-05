package com.loriginal.lft.accounts.service;

import com.loriginal.lft.accounts.dto.AuthenticatedUserResponse;
import com.loriginal.lft.accounts.dto.LoginResponse;
import com.loriginal.lft.accounts.entity.SystemUser;
import com.loriginal.lft.accounts.repository.SystemUserRepository;
import com.loriginal.lft.accounts.service.RefreshTokenService.RotationResult;
import com.loriginal.lft.security.JwtService;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Service
public class AuthService {

    private final SystemUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;

    public AuthService(
            SystemUserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            RefreshTokenService refreshTokenService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
    }

    @Transactional
    public LoginResponse login(String email, String password) {
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);

        SystemUser user = userRepository.findByEmail(normalizedEmail)
                .filter(SystemUser::isActive)
                .orElseThrow(() -> new BadCredentialsException("Invalid email or password."));

        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new BadCredentialsException("Invalid email or password.");
        }

        String accessToken = jwtService.generateToken(user.getId(), user.getRole());
        String refreshToken = refreshTokenService.createToken(user);

        return buildLoginResponse(user, accessToken, refreshToken);
    }

    @Transactional
    public LoginResponse refresh(String rawRefreshToken) {
        RotationResult result = refreshTokenService.rotate(rawRefreshToken);
        SystemUser user = result.user();

        String accessToken = jwtService.generateToken(user.getId(), user.getRole());

        return buildLoginResponse(user, accessToken, result.rawToken());
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        refreshTokenService.revoke(rawRefreshToken);
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private LoginResponse buildLoginResponse(
            SystemUser user, String accessToken, String refreshToken) {

        AuthenticatedUserResponse userResponse = new AuthenticatedUserResponse(
                user.getId(),
                user.getEmail(),
                user.getFirstName(),
                user.getLastName(),
                user.getRole(),
                user.getCreatedAt()
        );

        return new LoginResponse(
                "Bearer",
                accessToken,
                jwtService.getExpirationSeconds(),
                refreshToken,
                userResponse
        );
    }
}
