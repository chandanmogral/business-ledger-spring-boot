package com.loctell.businessledger.server.notification.persistence;

import com.loctell.businessledger.server.notification.domain.NotificationType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/**
 * Organization notification switches (V32): the master switch on {@code organization_configuration} and one row per
 * type an admin has changed. A missing row means the default.
 */
@Repository
public class NotificationSettingRepository {

    private final JdbcClient jdbc;

    public NotificationSettingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean isEnabled(UUID organizationId) {
        return jdbc.sql("SELECT notifications_enabled FROM app.organization_configuration WHERE organization_id = :org")
                .param("org", organizationId)
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    public void saveEnabled(UUID organizationId, boolean enabled, UUID updatedBy) {
        jdbc.sql(
                        """
                        INSERT INTO app.organization_configuration (organization_id, notifications_enabled, updated_by_user_id)
                        VALUES (:org, :enabled, :by)
                        ON CONFLICT (organization_id) DO UPDATE
                        SET notifications_enabled = EXCLUDED.notifications_enabled,
                            updated_by_user_id = EXCLUDED.updated_by_user_id,
                            updated_at = NOW()
                        """)
                .param("org", organizationId)
                .param("enabled", enabled)
                .param("by", updatedBy)
                .update();
    }

    /** Every type with its effective value: the stored row, else the type's default. */
    public Map<NotificationType, Boolean> typeSettings(UUID organizationId) {
        Map<NotificationType, Boolean> settings = new EnumMap<>(NotificationType.class);
        for (NotificationType type : NotificationType.values()) {
            if (type.switchable()) {
                settings.put(type, type.enabledByDefault());
            }
        }
        jdbc.sql(
                        """
                        SELECT notification_type, enabled FROM app.organization_notification_setting
                        WHERE organization_id = :org
                        """)
                .param("org", organizationId)
                .query((rs, rowNum) -> Map.entry(rs.getString("notification_type"), rs.getBoolean("enabled")))
                .list()
                .forEach(row -> NotificationType.parse(row.getKey())
                        .filter(NotificationType::switchable)
                        .ifPresent(type -> settings.put(type, row.getValue())));
        return settings;
    }

    public boolean isTypeEnabled(UUID organizationId, NotificationType type) {
        return jdbc.sql(
                        """
                        SELECT enabled FROM app.organization_notification_setting
                        WHERE organization_id = :org AND notification_type = :type
                        """)
                .param("org", organizationId)
                .param("type", type.name())
                .query(Boolean.class)
                .optional()
                .orElse(type.enabledByDefault());
    }

    public void saveType(UUID organizationId, NotificationType type, boolean enabled, UUID updatedBy) {
        jdbc.sql(
                        """
                        INSERT INTO app.organization_notification_setting
                            (organization_id, notification_type, enabled, updated_by_user_id)
                        VALUES (:org, :type, :enabled, :by)
                        ON CONFLICT (organization_id, notification_type) DO UPDATE
                        SET enabled = EXCLUDED.enabled,
                            updated_by_user_id = EXCLUDED.updated_by_user_id,
                            updated_at = NOW()
                        """)
                .param("org", organizationId)
                .param("type", type.name())
                .param("enabled", enabled)
                .param("by", updatedBy)
                .update();
    }
}
