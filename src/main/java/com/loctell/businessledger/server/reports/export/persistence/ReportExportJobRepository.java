package com.loctell.businessledger.server.reports.export.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.reports.export.ReportExportFormat;
import com.loctell.businessledger.server.reports.export.ReportExportParameters;
import com.loctell.businessledger.server.reports.export.ReportExportStatus;
import com.loctell.businessledger.server.reports.export.ReportExportType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ReportExportJobRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public ReportExportJobRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public UUID insert(
            UUID organizationId,
            UUID requestedBy,
            ReportExportType reportType,
            ReportExportFormat format,
            ReportExportParameters parameters,
            String idempotencyKey,
            Instant expiresAt) {
        String paramsJson = toJson(parameters);
        var query =
                jdbc.sql(
                                """
                                INSERT INTO app.report_export_job
                                (organization_id, requested_by_user_id, report_type, export_format, parameters, status,
                                 idempotency_key, expires_at)
                                VALUES (:orgId, :userId, :type, :format, CAST(:params AS JSONB), 'PENDING', :idempotency, :expiresAt)
                                RETURNING id
                                """)
                        .param("orgId", organizationId)
                        .param("userId", requestedBy)
                        .param("type", reportType.name())
                        .param("format", format.name())
                        .param("params", paramsJson)
                        .param("expiresAt", java.sql.Timestamp.from(expiresAt));
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            query = query.param("idempotency", null);
        } else {
            query = query.param("idempotency", idempotencyKey.trim());
        }
        return query.query(UUID.class).single();
    }

    public Optional<ExportJobRow> findByOrganizationAndIdempotencyKey(UUID organizationId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql(
                        """
                        SELECT id, organization_id, requested_by_user_id, report_type, export_format, parameters::text,
                               status, attempt_count, last_error, artifact_storage_key, content_type, row_count,
                               file_size_bytes, created_at, completed_at, expires_at, processing_claimed_at,
                               processing_claim_token
                        FROM app.report_export_job
                        WHERE organization_id = :orgId AND idempotency_key = :key
                        """)
                .param("orgId", organizationId)
                .param("key", idempotencyKey.trim())
                .query(ReportExportJobRepository::mapRow)
                .optional();
    }

    public Optional<ExportJobRow> findByOrganizationAndId(UUID organizationId, UUID jobId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, requested_by_user_id, report_type, export_format, parameters::text,
                               status, attempt_count, last_error, artifact_storage_key, content_type, row_count,
                               file_size_bytes, created_at, completed_at, expires_at, processing_claimed_at,
                               processing_claim_token
                        FROM app.report_export_job
                        WHERE organization_id = :orgId AND id = :id
                        """)
                .param("orgId", organizationId)
                .param("id", jobId)
                .query(ReportExportJobRepository::mapRow)
                .optional();
    }

    public int recoverStaleProcessing(long leaseSeconds) {
        return jdbc.sql(
                        """
                        UPDATE app.report_export_job
                        SET status = 'FAILED',
                            last_error = 'processing lease expired',
                            next_attempt_at = NOW(),
                            processing_claimed_at = NULL,
                            processing_claim_token = NULL
                        WHERE status = 'PROCESSING'
                          AND processing_claimed_at IS NOT NULL
                          AND processing_claimed_at < NOW() - MAKE_INTERVAL(secs => :lease)
                        """)
                .param("lease", (int) leaseSeconds)
                .update();
    }

    public int markExpiredCompleted() {
        return jdbc.sql(
                        """
                        UPDATE app.report_export_job
                        SET status = 'EXPIRED'
                        WHERE status = 'COMPLETED' AND expires_at IS NOT NULL AND expires_at < NOW()
                        """)
                .update();
    }

    public Optional<ExportJobRow> claimNextPending() {
        return jdbc.sql(
                        """
                        UPDATE app.report_export_job
                        SET status = 'PROCESSING',
                            attempt_count = attempt_count + 1,
                            processing_claimed_at = NOW(),
                            processing_claim_token = gen_random_uuid()
                        WHERE id = (
                            SELECT id FROM app.report_export_job
                            WHERE status IN ('PENDING', 'FAILED') AND next_attempt_at <= NOW()
                            ORDER BY created_at LIMIT 1
                            FOR UPDATE SKIP LOCKED
                        )
                        RETURNING id, organization_id, requested_by_user_id, report_type, export_format, parameters::text,
                                  status, attempt_count, last_error, artifact_storage_key, content_type, row_count,
                                  file_size_bytes, created_at, completed_at, expires_at, processing_claimed_at,
                                  processing_claim_token
                        """)
                .query(ReportExportJobRepository::mapRow)
                .optional();
    }

    public boolean markCompletedIfClaimValid(
            UUID jobId,
            Instant processingClaimedAt,
            UUID processingClaimToken,
            String storageKey,
            String contentType,
            long rowCount,
            long fileSizeBytes,
            Instant completedAt) {
        int updated =
                jdbc.sql(
                                """
                                UPDATE app.report_export_job
                                SET status = 'COMPLETED',
                                    artifact_storage_key = :key,
                                    content_type = :contentType,
                                    row_count = :rows,
                                    file_size_bytes = :size,
                                    completed_at = :completedAt,
                                    processing_claimed_at = NULL,
                                    processing_claim_token = NULL,
                                    last_error = NULL
                                WHERE id = :id
                                  AND status = 'PROCESSING'
                                  AND processing_claimed_at = :claimedAt
                                  AND processing_claim_token = :claimToken
                                """)
                        .param("key", storageKey)
                        .param("contentType", contentType)
                        .param("rows", rowCount)
                        .param("size", fileSizeBytes)
                        .param("completedAt", java.sql.Timestamp.from(completedAt))
                        .param("id", jobId)
                        .param("claimedAt", java.sql.Timestamp.from(processingClaimedAt))
                        .param("claimToken", processingClaimToken)
                        .update();
        return updated == 1;
    }

    public boolean markFailedIfClaimValid(
            UUID jobId, Instant processingClaimedAt, UUID processingClaimToken, String error) {
        int updated =
                jdbc.sql(
                                """
                                UPDATE app.report_export_job
                                SET status = 'FAILED',
                                    last_error = :error,
                                    artifact_storage_key = NULL,
                                    content_type = NULL,
                                    row_count = NULL,
                                    file_size_bytes = NULL,
                                    completed_at = NULL,
                                    processing_claimed_at = NULL,
                                    processing_claim_token = NULL,
                                    next_attempt_at = NOW() + INTERVAL '30 seconds'
                                WHERE id = :id
                                  AND status = 'PROCESSING'
                                  AND processing_claimed_at = :claimedAt
                                  AND processing_claim_token = :claimToken
                                """)
                        .param("error", trimError(error))
                        .param("id", jobId)
                        .param("claimedAt", java.sql.Timestamp.from(processingClaimedAt))
                        .param("claimToken", processingClaimToken)
                        .update();
        return updated == 1;
    }

    private static String trimError(String error) {
        if (error == null) {
            return "export failed";
        }
        return error.length() > 500 ? error.substring(0, 500) : error;
    }

    private String toJson(ReportExportParameters parameters) {
        try {
            return objectMapper.writeValueAsString(parameters);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Export parameters serialization failed", e);
        }
    }

    public ReportExportParameters parseParameters(String json) {
        try {
            return objectMapper.readValue(json, ReportExportParameters.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Export parameters parse failed", e);
        }
    }

    private static ExportJobRow mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new ExportJobRow(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                rs.getObject("requested_by_user_id", UUID.class),
                ReportExportType.valueOf(rs.getString("report_type")),
                ReportExportFormat.valueOf(rs.getString("export_format")),
                rs.getString("parameters"),
                ReportExportStatus.valueOf(rs.getString("status")),
                rs.getInt("attempt_count"),
                rs.getString("last_error"),
                rs.getString("artifact_storage_key"),
                rs.getString("content_type"),
                rs.getObject("row_count") == null ? null : rs.getLong("row_count"),
                rs.getObject("file_size_bytes") == null ? null : rs.getLong("file_size_bytes"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("completed_at") == null ? null : rs.getTimestamp("completed_at").toInstant(),
                rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("processing_claimed_at") == null
                        ? null
                        : rs.getTimestamp("processing_claimed_at").toInstant(),
                rs.getObject("processing_claim_token", UUID.class));
    }

    public record ExportJobRow(
            UUID id,
            UUID organizationId,
            UUID requestedByUserId,
            ReportExportType reportType,
            ReportExportFormat format,
            String parametersJson,
            ReportExportStatus status,
            int attemptCount,
            String lastError,
            String artifactStorageKey,
            String contentType,
            Long rowCount,
            Long fileSizeBytes,
            Instant createdAt,
            Instant completedAt,
            Instant expiresAt,
            Instant processingClaimedAt,
            UUID processingClaimToken) {}
}