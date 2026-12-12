package com.loctell.businessledger.server.notification.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class NotificationOutboxRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public NotificationOutboxRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public UUID enqueueInvitationCreated(UUID invitationId, String inviteeEmail, String organizationName) {
        String idempotencyKey = invitationIdempotencyKey(invitationId);
        Map<String, String> payload =
                Map.of("invitationId", invitationId.toString(), "inviteeEmail", inviteeEmail, "organizationName", organizationName);
        return insert("INVITATION_CREATED", payload, idempotencyKey);
    }

    public static String invitationIdempotencyKey(UUID invitationId) {
        return "invitation-created:" + invitationId;
    }

    public UUID insert(String messageType, Map<String, String> payload, String idempotencyKey) {
        String json = toJson(payload);
        return jdbc.sql(
                        """
                        INSERT INTO app.notification_outbox
                        (message_type, payload, status, idempotency_key)
                        VALUES (:type, CAST(:payload AS JSONB), 'PENDING', :idempotency)
                        ON CONFLICT (idempotency_key) DO UPDATE SET message_type = EXCLUDED.message_type
                        RETURNING id
                        """)
                .param("type", messageType)
                .param("payload", json)
                .param("idempotency", idempotencyKey)
                .query(UUID.class)
                .single();
    }

    public List<OutboxRow> listRecent(int limit) {
        return jdbc.sql(
                        """
                        SELECT id, message_type, payload::text, status, attempt_count, created_at, processed_at
                        FROM app.notification_outbox ORDER BY created_at DESC LIMIT :limit
                        """)
                .param("limit", limit)
                .query(NotificationOutboxRepository::mapRow)
                .list();
    }

    public Optional<String> findStatusByIdempotencyKey(String idempotencyKey) {
        return jdbc.sql("SELECT status FROM app.notification_outbox WHERE idempotency_key = :key")
                .param("key", idempotencyKey)
                .query(String.class)
                .optional();
    }

  /** Safe delivery status for invitation list APIs (no payload). */
    public Optional<String> findInvitationDeliveryStatus(UUID invitationId) {
        return findStatusByIdempotencyKey(invitationIdempotencyKey(invitationId))
                .map(NotificationOutboxRepository::toPublicDeliveryStatus);
    }

    private static String toPublicDeliveryStatus(String outboxStatus) {
        return switch (outboxStatus) {
            case "SENT", "COMPLETED" -> "SENT";
            case "PROCESSING" -> "PROCESSING";
            case "FAILED" -> "FAILED";
            default -> "PENDING";
        };
    }

    public int recoverStaleProcessing(long leaseSeconds) {
        return jdbc.sql(
                        """
                        UPDATE app.notification_outbox
                        SET status = 'FAILED',
                            last_error = 'processing lease expired',
                            next_attempt_at = NOW()
                        WHERE status = 'PROCESSING'
                          AND processing_claimed_at IS NOT NULL
                          AND processing_claimed_at < NOW() - MAKE_INTERVAL(secs => :lease)
                        """)
                .param("lease", (int) leaseSeconds)
                .update();
    }

    /** Claims the next invitation email that is due. */
    public Optional<OutboxRow> claimNextPending() {
        return claimNextPending("INVITATION_CREATED");
    }

    /**
     * Claims the next due message of one type. Each worker claims only its own type, so the invitation worker never
     * picks up (and cancels) a push, nor the other way round.
     */
    public Optional<OutboxRow> claimNextPending(String messageType) {
        return jdbc.sql(
                        """
                        UPDATE app.notification_outbox
                        SET status = 'PROCESSING',
                            attempt_count = attempt_count + 1,
                            processing_claimed_at = NOW()
                        WHERE id = (
                            SELECT id FROM app.notification_outbox
                            WHERE status IN ('PENDING', 'FAILED') AND next_attempt_at <= NOW()
                              AND message_type = :type
                            ORDER BY created_at LIMIT 1
                            FOR UPDATE SKIP LOCKED
                        )
                        RETURNING id, message_type, payload::text, status, attempt_count, created_at, processed_at
                        """)
                .param("type", messageType)
                .query(NotificationOutboxRepository::mapRow)
                .optional();
    }

    public void markSent(UUID id) {
        jdbc.sql(
                        """
                        UPDATE app.notification_outbox
                        SET status = 'SENT', processed_at = NOW(), processing_claimed_at = NULL
                        WHERE id = :id
                        """)
                .param("id", id)
                .update();
    }

    /** Fails a message and retries it after {@code retryInSeconds}. */
    public void markFailed(UUID id, String error, long retryInSeconds) {
        jdbc.sql(
                        """
                        UPDATE app.notification_outbox
                        SET status = 'FAILED',
                            last_error = :error,
                            next_attempt_at = NOW() + MAKE_INTERVAL(secs => :retry),
                            processing_claimed_at = NULL
                        WHERE id = :id
                        """)
                .param("error", sanitizeError(error))
                .param("retry", (int) retryInSeconds)
                .param("id", id)
                .update();
    }

    public void markFailed(UUID id, String error) {
        jdbc.sql(
                        """
                        UPDATE app.notification_outbox
                        SET status = 'FAILED',
                            last_error = :error,
                            next_attempt_at = NOW() + INTERVAL '5 minutes',
                            processing_claimed_at = NULL
                        WHERE id = :id
                        """)
                .param("error", sanitizeError(error))
                .param("id", id)
                .update();
    }

    public void markCancelled(UUID id, String reason) {
        jdbc.sql(
                        """
                        UPDATE app.notification_outbox
                        SET status = 'CANCELLED',
                            last_error = :error,
                            processed_at = NOW(),
                            processing_claimed_at = NULL
                        WHERE id = :id
                        """)
                .param("error", sanitizeError(reason))
                .param("id", id)
                .update();
    }

    public int cancelPendingInvitation(UUID invitationId, String reason) {
        return jdbc.sql(
                        """
                        UPDATE app.notification_outbox
                        SET status = 'CANCELLED',
                            last_error = :error,
                            processed_at = NOW()
                        WHERE idempotency_key = :key
                          AND status IN ('PENDING', 'FAILED', 'PROCESSING')
                        """)
                .param("error", sanitizeError(reason))
                .param("key", invitationIdempotencyKey(invitationId))
                .update();
    }

    private static String sanitizeError(String error) {
        if (error == null || error.isBlank()) {
            return "delivery failed";
        }
        String trimmed = error.replaceAll("[\r\n]", " ").trim();
        return trimmed.substring(0, Math.min(trimmed.length(), 200));
    }

    private static OutboxRow mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new OutboxRow(
                rs.getObject("id", UUID.class),
                rs.getString("message_type"),
                rs.getString("payload"),
                rs.getString("status"),
                rs.getInt("attempt_count"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("processed_at") == null ? null : rs.getTimestamp("processed_at").toInstant());
    }

    private String toJson(Map<String, String> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Outbox payload serialization failed", e);
        }
    }

    public record OutboxRow(
            UUID id,
            String messageType,
            String payloadJson,
            String status,
            int attemptCount,
            Instant createdAt,
            Instant processedAt) {}
}