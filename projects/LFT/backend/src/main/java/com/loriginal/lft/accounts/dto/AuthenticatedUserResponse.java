package com.loriginal.lft.accounts.dto;

import java.time.Instant;
import java.util.UUID;

public record AuthenticatedUserResponse(
        UUID id,
        String email,
        String firstName,
        String lastName,
        String role,
        Instant createdAt
) {
}
