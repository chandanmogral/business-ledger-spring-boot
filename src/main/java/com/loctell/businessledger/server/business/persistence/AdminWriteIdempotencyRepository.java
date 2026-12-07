package com.loctell.businessledger.server.business.persistence;

import com.loctell.businessledger.server.business.idempotency.AdminWriteOperation;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AdminWriteIdempotencyRepository {

    private final JdbcClient jdbc;

    public AdminWriteIdempotencyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record IdempotencyRow(
            UUID organizationId, AdminWriteOperation operation, byte[] requestDigest, UUID resultId) {}

    public Optional<IdempotencyRow> findByKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql(
                        """
                        SELECT organization_id, operation, request_digest, result_id
                        FROM app.admin_write_idempotency
                        WHERE idempotency_key = :key
                        """)
                .param("key", idempotencyKey.trim())
                .query(
                        (rs, rowNum) ->
                                new IdempotencyRow(
                                        rs.getObject("organization_id", UUID.class),
                                        AdminWriteOperation.valueOf(rs.getString("operation")),
                                        rs.getBytes("request_digest"),
                                        rs.getObject("result_id", UUID.class)))
                .optional();
    }

    public boolean tryInsert(
            String idempotencyKey,
            UUID organizationId,
            AdminWriteOperation operation,
            byte[] requestDigest,
            UUID resultId) {
        Optional<String> inserted =
                jdbc.sql(
                                """
                                INSERT INTO app.admin_write_idempotency
                                (idempotency_key, organization_id, operation, request_digest, result_id)
                                VALUES (:key, :orgId, :operation, :digest, :resultId)
                                ON CONFLICT (idempotency_key) DO NOTHING
                                RETURNING idempotency_key
                                """)
                        .param("key", idempotencyKey.trim())
                        .param("orgId", organizationId)
                        .param("operation", operation.name())
                        .param("digest", requestDigest)
                        .param("resultId", resultId)
                        .query(String.class)
                        .optional();
        return inserted.isPresent();
    }

    public boolean digestEquals(byte[] left, byte[] right) {
        return left != null && right != null && Arrays.equals(left, right);
    }
}
