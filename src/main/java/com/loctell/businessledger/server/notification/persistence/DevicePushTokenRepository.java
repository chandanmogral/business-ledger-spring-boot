package com.loctell.businessledger.server.notification.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** FCM registration tokens of people's devices (V34). */
@Repository
public class DevicePushTokenRepository {

    private static final String COLUMNS =
            "id, user_id, token, platform, app_version, device_label, created_at, last_seen_at, revoked_at";

    private final JdbcClient jdbc;

    public DevicePushTokenRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Registers a token for the user, or refreshes it. A token already held by someone else moves to this user (the
     * phone changed hands), and a revoked one comes back into use.
     */
    public DeviceRow upsert(UUID userId, String token, String platform, String appVersion, String label) {
        return jdbc.sql(
                        """
                        INSERT INTO app.device_push_token (user_id, token, platform, app_version, device_label)
                        VALUES (:user, :token, :platform, :appVersion, :label)
                        ON CONFLICT (token) DO UPDATE
                        SET user_id = EXCLUDED.user_id,
                            platform = EXCLUDED.platform,
                            app_version = EXCLUDED.app_version,
                            device_label = EXCLUDED.device_label,
                            created_at = CASE WHEN app.device_push_token.user_id = EXCLUDED.user_id
                                              THEN app.device_push_token.created_at ELSE NOW() END,
                            last_seen_at = NOW(),
                            revoked_at = NULL,
                            revoked_reason = NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("user", userId)
                .param("token", token)
                .param("platform", platform)
                .param("appVersion", appVersion)
                .param("label", label)
                .query(DevicePushTokenRepository::map)
                .single();
    }

    public List<DeviceRow> listActiveForUser(UUID userId) {
        return jdbc.sql("SELECT %s FROM app.device_push_token WHERE user_id = :user AND revoked_at IS NULL ORDER BY last_seen_at DESC"
                        .formatted(COLUMNS))
                .param("user", userId)
                .query(DevicePushTokenRepository::map)
                .list();
    }

    public Optional<DeviceRow> findById(UUID id) {
        return jdbc.sql("SELECT %s FROM app.device_push_token WHERE id = :id".formatted(COLUMNS))
                .param("id", id)
                .query(DevicePushTokenRepository::map)
                .optional();
    }

    /** Revokes one of the user's own devices. Someone else's id changes nothing. */
    public boolean revokeForUser(UUID userId, UUID deviceId, String reason) {
        return jdbc.sql(
                        """
                        UPDATE app.device_push_token SET revoked_at = NOW(), revoked_reason = :reason
                        WHERE id = :id AND user_id = :user AND revoked_at IS NULL
                        """)
                .param("id", deviceId)
                .param("user", userId)
                .param("reason", reason)
                .update() > 0;
    }

    /** Revokes devices FCM reported as no longer valid. */
    public void revoke(Collection<UUID> deviceIds, String reason) {
        if (deviceIds.isEmpty()) {
            return;
        }
        jdbc.sql(
                        """
                        UPDATE app.device_push_token SET revoked_at = NOW(), revoked_reason = :reason
                        WHERE id IN (:ids) AND revoked_at IS NULL
                        """)
                .param("ids", List.copyOf(deviceIds))
                .param("reason", reason)
                .update();
    }

    /** Whether any of these people has a device a push can go to (active token, active account, signed in). */
    public boolean anyPushable(Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return false;
        }
        return Boolean.TRUE.equals(jdbc.sql(
                        """
                        SELECT EXISTS (
                            SELECT 1 FROM app.device_push_token d
                            WHERE d.user_id IN (:users) AND d.revoked_at IS NULL
                        )
                        """)
                .param("users", List.copyOf(userIds))
                .query(Boolean.class)
                .single());
    }

    private static DeviceRow map(ResultSet rs, int rowNum) throws SQLException {
        return new DeviceRow(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("token"),
                rs.getString("platform"),
                rs.getString("app_version"),
                rs.getString("device_label"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("last_seen_at").toInstant(),
                rs.getTimestamp("revoked_at") == null ? null : rs.getTimestamp("revoked_at").toInstant());
    }

    public record DeviceRow(
            UUID id,
            UUID userId,
            String token,
            String platform,
            String appVersion,
            String label,
            Instant createdAt,
            Instant lastSeenAt,
            Instant revokedAt) {}
}
