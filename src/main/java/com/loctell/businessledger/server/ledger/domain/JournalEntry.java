package com.loctell.businessledger.server.ledger.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record JournalEntry(
        UUID id,
        UUID organizationId,
        JournalEntryStatus status,
        LocalDate entryDate,
        String description,
        String reference,
        String idempotencyKey,
        UUID createdByUserId,
        Instant postedAt,
        UUID postedByUserId,
        UUID reversesEntryId,
        UUID reversedByEntryId,
        Instant createdAt,
        Instant updatedAt,
        UUID ledgerId,
        String entryEvent,
        UUID transferId,
        Long amountPaise) {}