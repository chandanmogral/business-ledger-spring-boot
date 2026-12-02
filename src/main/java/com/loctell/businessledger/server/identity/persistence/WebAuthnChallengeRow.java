package com.loctell.businessledger.server.identity.persistence;

import com.loctell.businessledger.server.identity.domain.CeremonyType;

import java.time.Instant;
import java.util.UUID;

public record WebAuthnChallengeRow(
        UUID id,
        byte[] challenge,
        CeremonyType ceremonyType,
        UUID userId,
        UUID invitationId,
        String rpId,
        String origin,
        Instant issuedAt,
        Instant expiresAt,
        Instant consumedAt) {}