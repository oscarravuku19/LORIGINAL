package com.loriginal.lft.accounts.service;

import com.loriginal.lft.accounts.entity.SystemUser;
import com.loriginal.lft.accounts.repository.SystemUserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Service
public class SystemUserService {

    /** BCrypt silently truncates input at 72 bytes. */
    private static final int BCRYPT_MAX_BYTES = 72;

    private final SystemUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public SystemUserService(
            SystemUserRepository userRepository,
            PasswordEncoder passwordEncoder
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public SystemUser registerUser(
            String email,
            String password,
            String firstName,
            String lastName
    ) {
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);

        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new IllegalArgumentException(
                    "An account with this email already exists.");
        }

        validatePasswordBytes(password);

        Instant now = Instant.now();

        SystemUser user = new SystemUser();
        user.setId(UUID.randomUUID());
        user.setEmail(normalizedEmail);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setFirstName(firstName.trim());
        user.setLastName(lastName.trim());
        user.setRole("USER");
        user.setActive(true);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);

        return userRepository.save(user);
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    /**
     * Reject passwords whose UTF-8 encoding exceeds BCrypt's 72-byte limit.
     * The DTO caps characters at 72, but multibyte characters could still exceed bytes.
     */
    private static void validatePasswordBytes(String password) {
        int byteLength = password.getBytes(StandardCharsets.UTF_8).length;
        if (byteLength > BCRYPT_MAX_BYTES) {
            throw new IllegalArgumentException(
                    "Password exceeds the maximum allowed length.");
        }
    }
}
