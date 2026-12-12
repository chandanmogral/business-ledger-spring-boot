package com.loctell.businessledger.server.notification.push;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/** Who a queued push still has to reach, and what happened at each device (V34). */
@Repository
public class PushDeliveryRepository {

    private final JdbcClient jdbc;

    public PushDeliveryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The devices these notifications still have to reach: each recipient's active devices, while the recipient is
     * signed in somewhere (an active refresh session) and has not already read or cleared the notification. Devices
     * already tried for a notification are left out, so a retry never pushes twice.
     */
    public List<PushTarget> listTargets(List<UUID> notificationIds) {
        if (notificationIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(
                        """
                        SELECT n.id AS notification_id, n.organization_id, n.notification_type, n.title, n.body, n.link,
                               d.id AS device_id, d.token
                        FROM app.notification n
                        JOIN app.device_push_token d ON d.user_id = n.recipient_user_id AND d.revoked_at IS NULL
                        JOIN app.app_user u ON u.id = n.recipient_user_id AND u.status = 'ACTIVE'
                        WHERE n.id IN (:ids)
                          AND n.read_at IS NULL AND n.cleared_at IS NULL
                          AND EXISTS (
                              SELECT 1 FROM app.refresh_session s
                              WHERE s.user_id = n.recipient_user_id AND s.revoked_at IS NULL AND s.expires_at > NOW()
                          )
                          AND NOT EXISTS (
                              SELECT 1 FROM app.notification_push_delivery p
                              WHERE p.notification_id = n.id AND p.device_id = d.id
                          )
                        ORDER BY n.created_at, d.id
                        """)
                .param("ids", notificationIds)
                .query((rs, rowNum) -> new PushTarget(
                        rs.getObject("notification_id", UUID.class),
                        rs.getObject("organization_id", UUID.class),
                        rs.getString("notification_type"),
                        rs.getString("title"),
                        rs.getString("body"),
                        rs.getString("link"),
                        rs.getObject("device_id", UUID.class),
                        rs.getString("token")))
                .list();
    }

    public void record(UUID notificationId, UUID deviceId, PushResult outcome) {
        jdbc.sql(
                        """
                        INSERT INTO app.notification_push_delivery (notification_id, device_id, outcome)
                        VALUES (:notification, :device, :outcome)
                        ON CONFLICT (notification_id, device_id) DO NOTHING
                        """)
                .param("notification", notificationId)
                .param("device", deviceId)
                .param("outcome", outcome.name())
                .update();
    }

    public record PushTarget(
            UUID notificationId,
            UUID organizationId,
            String type,
            String title,
            String body,
            String link,
            UUID deviceId,
            String token) {}
}
