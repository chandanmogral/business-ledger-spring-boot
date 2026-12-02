package com.loctell.businessledger.server.identity.domain;

import java.time.Instant;
import java.util.UUID;

public record AppUser(
        UUID id,
        String loginEmail,
        String displayName,
        UserStatus status,
        Instant createdAt,
        Instant updatedAt) {}