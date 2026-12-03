package com.loctell.businessledger.server.identity.api;

import com.loctell.businessledger.server.identity.session.SessionTokenService;

import java.time.Instant;
import java.util.UUID;

public record TokenResponse(
        String accessToken,
        Instant accessExpiresAt,
        String refreshToken,
        Instant refreshExpiresAt,
        UUID refreshTokenFamilyId) {

    public static TokenResponse from(SessionTokenService.SessionTokens tokens) {
        return new TokenResponse(
                tokens.accessToken(),
                tokens.accessExpiresAt(),
                tokens.refreshToken(),
                tokens.refreshExpiresAt(),
                tokens.refreshTokenFamilyId());
    }
}