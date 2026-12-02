package com.loctell.businessledger.server.ledger.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record JournalEntryLine(
        UUID id,
        UUID organizationId,
        UUID journalEntryId,
        int lineNumber,
        UUID accountId,
        BigDecimal debitAmount,
        BigDecimal creditAmount,
        long debitPaise,
        long creditPaise,
        Instant createdAt) {}