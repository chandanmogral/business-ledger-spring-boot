package com.loctell.businessledger.server.notification.persistence;

import com.loctell.businessledger.server.notification.domain.NotificationType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** The notification inbox (V32): one row per recipient. */
@Repository
public class NotificationRepository {

    private final JdbcClient jdbc;

    public NotificationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * One row for each recipient who is still an active member of the organization (with an active account); others
     * are skipped. Returns the ids written.
     */
    public List<UUID> insertForRecipients(UUID organizationId, Collection<UUID> recipients, NotificationType type, Content content) {
        if (recipients.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(
                        """
                        INSERT INTO app.notification
                            (organization_id, recipient_user_id, notification_type, title, body, link, business_id, subject_id)
                        SELECT m.organization_id, m.user_id, :type, :title, :body, :link, :business, :subject
                        FROM app.organization_membership m
                        JOIN app.app_user u ON u.id = m.user_id AND u.status = 'ACTIVE'
                        WHERE m.organization_id = :org AND m.status = 'ACTIVE' AND m.user_id IN (:recipients)
                        RETURNING id
                        """)
                .param("org", organizationId)
                .param("recipients", List.copyOf(recipients))
                .param("type", type.name())
                .param("title", content.title())
                .param("body", content.body())
                .param("link", content.link())
                .param("business", content.businessId())
                .param("subject", content.subjectId())
                .query(UUID.class)
                .list();
    }

    /** Active organization admins with an active account. */
    public List<UUID> listActiveOrgAdminIds(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT m.user_id FROM app.organization_membership m
                        JOIN app.app_user u ON u.id = m.user_id AND u.status = 'ACTIVE'
                        WHERE m.organization_id = :org AND m.status = 'ACTIVE' AND m.org_role = 'ORG_ADMIN'
                        ORDER BY m.user_id
                        """)
                .param("org", organizationId)
                .query(UUID.class)
                .list();
    }

    /** Which notifications a list shows: not cleared (the bell), cleared only, or both. */
    public enum View {
        ACTIVE("AND cleared_at IS NULL"),
        CLEARED("AND cleared_at IS NOT NULL"),
        ALL("");

        private final String filter;

        View(String filter) {
            this.filter = filter;
        }
    }

    /** The recipient's notifications in one organization, newest first, older than {@code before} when given. */
    public List<NotificationRow> listForRecipient(
            UUID organizationId, UUID recipientId, View view, Instant before, int limit) {
        return jdbc.sql(
                        """
                        SELECT id, notification_type, title, body, link, business_id, subject_id, created_at, read_at,
                               cleared_at
                        FROM app.notification
                        WHERE organization_id = :org AND recipient_user_id = :recipient
                          AND (CAST(:before AS TIMESTAMPTZ) IS NULL OR created_at < CAST(:before AS TIMESTAMPTZ))
                          %s
                        ORDER BY created_at DESC, id DESC
                        LIMIT :limit
                        """.formatted(view.filter))
                .param("org", organizationId)
                .param("recipient", recipientId)
                .param("before", before == null ? null : Timestamp.from(before))
                .param("limit", limit)
                .query((rs, rowNum) -> new NotificationRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("notification_type"),
                        rs.getString("title"),
                        rs.getString("body"),
                        rs.getString("link"),
                        rs.getObject("business_id", UUID.class),
                        rs.getObject("subject_id", UUID.class),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("read_at") == null ? null : rs.getTimestamp("read_at").toInstant(),
                        rs.getTimestamp("cleared_at") == null ? null : rs.getTimestamp("cleared_at").toInstant()))
                .list();
    }

    /** Clears one of the recipient's own notifications (and marks it read). Someone else's id changes nothing. */
    public void clear(UUID organizationId, UUID recipientId, UUID notificationId) {
        jdbc.sql(
                        """
                        UPDATE app.notification SET cleared_at = NOW(), read_at = COALESCE(read_at, NOW())
                        WHERE id = :id AND organization_id = :org AND recipient_user_id = :recipient AND cleared_at IS NULL
                        """)
                .param("id", notificationId)
                .param("org", organizationId)
                .param("recipient", recipientId)
                .update();
    }

    public void clearAll(UUID organizationId, UUID recipientId) {
        jdbc.sql(
                        """
                        UPDATE app.notification SET cleared_at = NOW(), read_at = COALESCE(read_at, NOW())
                        WHERE organization_id = :org AND recipient_user_id = :recipient AND cleared_at IS NULL
                        """)
                .param("org", organizationId)
                .param("recipient", recipientId)
                .update();
    }

    public int countUnread(UUID organizationId, UUID recipientId) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM app.notification
                        WHERE organization_id = :org AND recipient_user_id = :recipient AND read_at IS NULL
                          AND cleared_at IS NULL
                        """)
                .param("org", organizationId)
                .param("recipient", recipientId)
                .query(Integer.class)
                .single();
    }

    /** Marks one of the recipient's own notifications read. Someone else's id changes nothing. */
    public void markRead(UUID organizationId, UUID recipientId, UUID notificationId) {
        jdbc.sql(
                        """
                        UPDATE app.notification SET read_at = NOW()
                        WHERE id = :id AND organization_id = :org AND recipient_user_id = :recipient AND read_at IS NULL
                        """)
                .param("id", notificationId)
                .param("org", organizationId)
                .param("recipient", recipientId)
                .update();
    }

    public void markAllRead(UUID organizationId, UUID recipientId) {
        jdbc.sql(
                        """
                        UPDATE app.notification SET read_at = NOW()
                        WHERE organization_id = :org AND recipient_user_id = :recipient AND read_at IS NULL
                        """)
                .param("org", organizationId)
                .param("recipient", recipientId)
                .update();
    }

    public int deleteCreatedBefore(Instant cutoff) {
        return jdbc.sql("DELETE FROM app.notification WHERE created_at < :cutoff")
                .param("cutoff", Timestamp.from(cutoff))
                .update();
    }

    /** What a notification says and where it leads. {@code businessId} and {@code subjectId} are optional. */
    public record Content(String title, String body, String link, UUID businessId, UUID subjectId) {}

    public record NotificationRow(
            UUID id,
            String type,
            String title,
            String body,
            String link,
            UUID businessId,
            UUID subjectId,
            Instant createdAt,
            Instant readAt,
            Instant clearedAt) {}
}
