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
        Instant familyAbsoluteExpiresAt,
        Instant rotatedAt,
        Instant revokedAt,
        UUID replacedById) {

    public boolean isActive() {
        Instant now = Instant.now();
        return revokedAt == null
                && expiresAt.isAfter(now)
                && familyAbsoluteExpiresAt.isAfter(now);
    }
}