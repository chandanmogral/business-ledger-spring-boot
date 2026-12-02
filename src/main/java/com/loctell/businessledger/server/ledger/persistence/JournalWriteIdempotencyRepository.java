package com.loctell.businessledger.server.ledger.persistence;

import com.loctell.businessledger.server.ledger.idempotency.JournalWriteOperation;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JournalWriteIdempotencyRepository {

    private final JdbcClient jdbc;

    public JournalWriteIdempotencyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record IdempotencyRow(
            JournalWriteOperation operation, byte[] requestDigest, UUID journalEntryId) {}

    public Optional<IdempotencyRow> find(UUID organizationId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql(
                        """
                        SELECT operation, request_digest, journal_entry_id
                        FROM app.journal_write_idempotency
                        WHERE organization_id = :orgId AND idempotency_key = :key
                        """)
                .param("orgId", organizationId)
                .param("key", idempotencyKey.trim())
                .query(
                        (rs, rowNum) ->
                                new IdempotencyRow(
                                        JournalWriteOperation.valueOf(rs.getString("operation")),
                                        rs.getBytes("request_digest"),
                                        rs.getObject("journal_entry_id", UUID.class)))
                .optional();
    }

    public boolean tryInsert(
            UUID organizationId,
            String idempotencyKey,
            JournalWriteOperation operation,
            byte[] requestDigest,
            UUID journalEntryId) {
        Optional<UUID> inserted =
                jdbc.sql(
                                """
                                INSERT INTO app.journal_write_idempotency
                                (organization_id, idempotency_key, operation, request_digest, journal_entry_id)
                                VALUES (:orgId, :key, :operation, :digest, :entryId)
                                ON CONFLICT (organization_id, idempotency_key) DO NOTHING
                                RETURNING journal_entry_id
                                """)
                        .param("orgId", organizationId)
                        .param("key", idempotencyKey.trim())
                        .param("operation", operation.name())
                        .param("digest", requestDigest)
                        .param("entryId", journalEntryId)
                        .query(UUID.class)
                        .optional();
        return inserted.isPresent();
    }

    public boolean digestEquals(byte[] a, byte[] b) {
        return a != null && b != null && Arrays.equals(a, b);
    }
}