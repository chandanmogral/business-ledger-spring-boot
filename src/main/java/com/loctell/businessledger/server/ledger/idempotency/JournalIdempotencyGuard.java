package com.loctell.businessledger.server.ledger.idempotency;

import com.loctell.businessledger.server.ledger.domain.JournalEntry;
import com.loctell.businessledger.server.ledger.domain.JournalEntryLine;
import com.loctell.businessledger.server.ledger.persistence.JournalEntryRepository;
import com.loctell.businessledger.server.ledger.persistence.JournalWriteIdempotencyRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
public class JournalIdempotencyGuard {

    private final JournalWriteIdempotencyRepository idempotencyRepository;
    private final JournalEntryRepository journalEntryRepository;

    public JournalIdempotencyGuard(
            JournalWriteIdempotencyRepository idempotencyRepository,
            JournalEntryRepository journalEntryRepository) {
        this.idempotencyRepository = idempotencyRepository;
        this.journalEntryRepository = journalEntryRepository;
    }

    public record Resolved(JournalEntry entry, List<JournalEntryLine> lines) {}

    public Optional<Resolved> findRetryMatch(
            UUID organizationId, String idempotencyKey, JournalWriteOperation operation, byte[] requestDigest) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return idempotencyRepository
                .find(organizationId, idempotencyKey)
                .map(row -> toResolvedOrConflict(organizationId, operation, requestDigest, row, null));
    }

    public Resolved registerOrResolve(
            UUID organizationId,
            String idempotencyKey,
            JournalWriteOperation operation,
            byte[] requestDigest,
            UUID createdEntryId) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            JournalEntry entry =
                    journalEntryRepository
                            .findByOrganizationAndId(organizationId, createdEntryId)
                            .orElseThrow();
            List<JournalEntryLine> lines = journalEntryRepository.findLinesByEntryId(createdEntryId);
            return new Resolved(entry, lines);
        }
        boolean inserted =
                idempotencyRepository.tryInsert(
                        organizationId, idempotencyKey, operation, requestDigest, createdEntryId);
        if (inserted) {
            JournalEntry entry =
                    journalEntryRepository
                            .findByOrganizationAndId(organizationId, createdEntryId)
                            .orElseThrow();
            return new Resolved(entry, journalEntryRepository.findLinesByEntryId(createdEntryId));
        }
        var row =
                idempotencyRepository
                        .find(organizationId, idempotencyKey)
                        .orElseThrow(IdempotencyConflictException::new);
        Resolved resolved = toResolvedOrConflict(organizationId, operation, requestDigest, row, createdEntryId);
        if (!resolved.entry().id().equals(createdEntryId)) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
        return resolved;
    }

    private Resolved toResolvedOrConflict(
            UUID organizationId,
            JournalWriteOperation operation,
            byte[] requestDigest,
            JournalWriteIdempotencyRepository.IdempotencyRow row,
            UUID createdEntryId) {
        if (row.operation() != operation
                || !idempotencyRepository.digestEquals(row.requestDigest(), requestDigest)) {
            if (createdEntryId != null) {
                TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            }
            throw new IdempotencyConflictException();
        }
        JournalEntry entry =
                journalEntryRepository
                        .findByOrganizationAndId(organizationId, row.journalEntryId())
                        .orElseThrow(IdempotencyConflictException::new);
        return new Resolved(entry, journalEntryRepository.findLinesByEntryId(entry.id()));
    }
}