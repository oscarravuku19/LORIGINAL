package com.loriginal.lft.accounts.service;

import com.loriginal.lft.accounts.entity.SystemUser;
import com.loriginal.lft.accounts.repository.SystemUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SystemUserServiceTest {

    @Mock private SystemUserRepository userRepository;

    private PasswordEncoder passwordEncoder;
    private SystemUserService userService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder(4);
        userService = new SystemUserService(userRepository, passwordEncoder);
    }

    @Test
    void shouldRegisterUserSuccessfully() {
        when(userRepository.existsByEmail("test@example.com")).thenReturn(false);
        when(userRepository.save(any(SystemUser.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        SystemUser user = userService.registerUser(
                " Test@Example.com ", "LFT-Test-Password-2026!", " Test ", " User ");

        assertNotNull(user.getId());
        assertEquals("test@example.com", user.getEmail());
        assertEquals("Test", user.getFirstName());
        assertEquals("User", user.getLastName());
        assertEquals("USER", user.getRole());
        assertTrue(user.isActive());
        assertNotEquals("LFT-Test-Password-2026!", user.getPasswordHash());
        assertTrue(passwordEncoder.matches("LFT-Test-Password-2026!", user.getPasswordHash()));

        verify(userRepository).save(any(SystemUser.class));
    }

    @Test
    void shouldRejectDuplicateEmail() {
        when(userRepository.existsByEmail("test@example.com")).thenReturn(true);

        assertThrows(IllegalArgumentException.class,
                () -> userService.registerUser("test@example.com",
                        "LFT-Test-Password-2026!", "Test", "User"));

        verify(userRepository, never()).save(any(SystemUser.class));
    }

    @Test
    void shouldRejectPasswordExceedingBcryptByteLimit() {
        // 25 × 3-byte UTF-8 euro signs = 75 bytes, exceeds 72-byte BCrypt limit
        String longMultibytePassword = "€".repeat(25);
        when(userRepository.existsByEmail("test@example.com")).thenReturn(false);

        assertThrows(IllegalArgumentException.class,
                () -> userService.registerUser("test@example.com",
                        longMultibytePassword, "Test", "User"));

        verify(userRepository, never()).save(any(SystemUser.class));
    }
}
