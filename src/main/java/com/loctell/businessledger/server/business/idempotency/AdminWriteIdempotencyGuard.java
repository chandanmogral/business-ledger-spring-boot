package com.loctell.businessledger.server.business.idempotency;

import com.loctell.businessledger.server.business.persistence.AdminWriteIdempotencyRepository;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.util.Optional;
import java.util.UUID;

@Component
public class AdminWriteIdempotencyGuard {

    private final AdminWriteIdempotencyRepository repository;

    public AdminWriteIdempotencyGuard(AdminWriteIdempotencyRepository repository) {
        this.repository = repository;
    }

    public Optional<UUID> matchingResult(
            UUID organizationId, String idempotencyKey, AdminWriteOperation operation, byte[] requestDigest) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return repository.findByKey(idempotencyKey).map(row -> {
            assertSameRequest(organizationId, operation, requestDigest, row);
            return row.resultId();
        });
    }

    /**
     * Records the create. When a concurrent request already stored the key, rolls back this transaction and returns
     * the original result id.
     */
    public UUID registerOrReplay(
            UUID organizationId,
            String idempotencyKey,
            AdminWriteOperation operation,
            byte[] requestDigest,
            UUID createdResultId) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return createdResultId;
        }
        boolean inserted =
                repository.tryInsert(idempotencyKey, organizationId, operation, requestDigest, createdResultId);
        if (inserted) {
            return createdResultId;
        }
        var row = repository.findByKey(idempotencyKey).orElseThrow(IdempotencyConflictException::new);
        assertSameRequest(organizationId, operation, requestDigest, row);
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        return row.resultId();
    }

    private void assertSameRequest(
            UUID organizationId,
            AdminWriteOperation operation,
            byte[] requestDigest,
            AdminWriteIdempotencyRepository.IdempotencyRow row) {
        if (!organizationId.equals(row.organizationId())
                || row.operation() != operation
                || !repository.digestEquals(row.requestDigest(), requestDigest)) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            throw new IdempotencyConflictException();
        }
    }
}
