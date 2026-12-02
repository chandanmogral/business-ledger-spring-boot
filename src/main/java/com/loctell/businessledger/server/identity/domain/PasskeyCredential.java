package com.loctell.businessledger.server.identity.domain;

import java.time.Instant;
import java.util.UUID;

public record PasskeyCredential(
        UUID id,
        UUID userId,
        byte[] credentialId,
        byte[] publicKeyCose,
        long signatureCount,
        String label,
        String transports,
        Instant createdAt,
        Instant lastUsedAt,
        Instant revokedAt) {

    public boolean isActive() {
        return revokedAt == null;
    }
}