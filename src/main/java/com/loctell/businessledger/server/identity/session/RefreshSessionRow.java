package com.loctell.businessledger.server.identity.session;

import java.time.Instant;
import java.util.UUID;

public record RefreshSessionRow(
        UUID id,
        UUID userId,
        byte[] tokenHash,
        UUID tokenFamilyId,
        Instant issuedAt,
        Instant expiresAt,
        Instant rotatedAt,
        Instant revokedAt,
        UUID replacedById) {

    public boolean isActive() {
        return revokedAt == null && expiresAt.isAfter(Instant.now());
    }
}