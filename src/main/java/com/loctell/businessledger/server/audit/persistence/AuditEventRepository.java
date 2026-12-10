package com.loctell.businessledger.server.audit.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public class AuditEventRepository {

    private final JdbcClient jdbc;

    public AuditEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void record(
            UUID actorUserId,
            UUID organizationId,
            String action,
            String targetType,
            String targetId,
            String correlationId) {
        jdbc.sql(
                        """
                        INSERT INTO app.audit_event
                        (actor_user_id, organization_id, action, target_type, target_id, correlation_id)
                        VALUES (:actor, :org, :action, :targetType, :targetId, :correlationId)
                        """)
                .param("actor", actorUserId)
                .param("org", organizationId)
                .param("action", action)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .param("correlationId", correlationId)
                .update();
    }

    /** Records an event with one free-text detail (for example a block reason) stored as {@code metadata_json}. */
    public void recordWithDetail(
            UUID actorUserId,
            UUID organizationId,
            String action,
            String targetType,
            String targetId,
            String detailKey,
            String detailValue) {
        jdbc.sql(
                        """
                        INSERT INTO app.audit_event
                        (actor_user_id, organization_id, action, target_type, target_id, metadata_json)
                        VALUES (:actor, :org, :action, :targetType, :targetId,
                                jsonb_build_object(CAST(:detailKey AS TEXT), CAST(:detailValue AS TEXT)))
                        """)
                .param("actor", actorUserId)
                .param("org", organizationId)
                .param("action", action)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .param("detailKey", detailKey)
                .param("detailValue", detailValue)
                .update();
    }
}