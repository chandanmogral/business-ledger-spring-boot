package com.loctell.businessledger.server.ledger.domain;

import java.time.Instant;
import java.util.UUID;

public record GlAccount(
        UUID id,
        UUID organizationId,
        String code,
        String name,
        GlAccountType accountType,
        NormalBalance normalBalance,
        UUID parentAccountId,
        GlAccountStatus status,
        Instant createdAt,
        Instant updatedAt) {
}