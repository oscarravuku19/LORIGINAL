package com.loriginal.lft.accounts.dto;

public record LoginResponse(
        String tokenType,
        String accessToken,
        long expiresInSeconds,
        String refreshToken,
        AuthenticatedUserResponse user
) {
}
