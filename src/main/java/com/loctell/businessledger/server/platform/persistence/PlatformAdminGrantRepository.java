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