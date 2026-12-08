package com.loctell.businessledger.server.platform.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public class PlatformAdminGrantRepository {

    private final JdbcClient jdbc;

    public PlatformAdminGrantRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void grant(UUID userId) {
        jdbc.sql(
                        """
                        INSERT INTO app.platform_admin_grant (user_id, enabled)
                        VALUES (:userId, TRUE)
                        ON CONFLICT (user_id) DO UPDATE
                        SET enabled = TRUE, revoked_at = NULL, granted_at = NOW()
                        """)
                .param("userId", userId)
                .update();
    }

    public boolean isActivePlatformAdmin(UUID userId) {
        return Boolean.TRUE.equals(jdbc.sql(
                        """
                        SELECT enabled FROM app.platform_admin_grant
                        WHERE user_id = :userId AND enabled = TRUE AND revoked_at IS NULL
                        """)
                .param("userId", userId)
                .query(Boolean.class)
                .optional()
                .orElse(false));
    }
}