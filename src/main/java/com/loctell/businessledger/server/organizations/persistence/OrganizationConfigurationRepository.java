package com.loctell.businessledger.server.organizations.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.UUID;

/** Organization-level configuration (V29). A missing row means every setting is at its default. */
@Repository
public class OrganizationConfigurationRepository {

    private final JdbcClient jdbc;

    public OrganizationConfigurationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Configuration findOrDefault(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT ledger_logger_entry_approval_required, updated_at
                        FROM app.organization_configuration WHERE organization_id = :id
                        """)
                .param("id", organizationId)
                .query((rs, rowNum) -> new Configuration(
                        rs.getBoolean("ledger_logger_entry_approval_required"),
                        rs.getTimestamp("updated_at").toInstant()))
                .optional()
                .orElse(Configuration.DEFAULTS);
    }

    /** Whether entries by ledger loggers in this organization need approval. For the posting path, later. */
    public boolean isLedgerLoggerEntryApprovalRequired(UUID organizationId) {
        return findOrDefault(organizationId).ledgerLoggerEntryApprovalRequired();
    }

    public void saveLedgerLoggerEntryApprovalRequired(UUID organizationId, boolean required, UUID updatedBy) {
        jdbc.sql(
                        """
                        INSERT INTO app.organization_configuration
                            (organization_id, ledger_logger_entry_approval_required, updated_by_user_id)
                        VALUES (:id, :required, :by)
                        ON CONFLICT (organization_id) DO UPDATE
                        SET ledger_logger_entry_approval_required = EXCLUDED.ledger_logger_entry_approval_required,
                            updated_by_user_id = EXCLUDED.updated_by_user_id,
                            updated_at = NOW()
                        """)
                .param("id", organizationId)
                .param("required", required)
                .param("by", updatedBy)
                .update();
    }

    public record Configuration(boolean ledgerLoggerEntryApprovalRequired, Instant updatedAt) {
        static final Configuration DEFAULTS = new Configuration(false, null);
    }
}
