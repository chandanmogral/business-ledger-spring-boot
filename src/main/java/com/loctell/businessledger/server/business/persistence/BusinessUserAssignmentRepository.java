package com.loctell.businessledger.server.business.persistence;

import com.loctell.businessledger.server.business.domain.BusinessRole;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class BusinessUserAssignmentRepository {

    private final JdbcClient jdbc;

    public BusinessUserAssignmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<BusinessRole> findActiveRole(UUID organizationId, UUID userId, UUID businessId) {
        return jdbc.sql(
                        """
                        SELECT business_role
                        FROM app.business_user_assignment
                        WHERE organization_id = :organizationId
                          AND user_id = :userId
                          AND business_id = :businessId
                          AND status = 'ACTIVE'
                          AND revoked_at IS NULL
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .param("businessId", businessId)
                .query((rs, rowNum) -> BusinessRole.valueOf(rs.getString("business_role")))
                .optional();
    }

    public List<AssignmentRow> listActiveForUser(UUID organizationId, UUID userId) {
        return jdbc.sql(
                        """
                        SELECT business_id, business_role, ledger_scope
                        FROM app.business_user_assignment
                        WHERE organization_id = :organizationId
                          AND user_id = :userId
                          AND status = 'ACTIVE'
                          AND revoked_at IS NULL
                        ORDER BY business_id
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .query((rs, rowNum) ->
                        new AssignmentRow(
                                rs.getObject("business_id", UUID.class),
                                BusinessRole.valueOf(rs.getString("business_role")),
                                rs.getString("ledger_scope")))
                .list();
    }

    public Optional<ScopedAssignment> findActiveScoped(UUID organizationId, UUID userId, UUID businessId) {
        return jdbc.sql(
                        """
                        SELECT business_role, ledger_scope
                        FROM app.business_user_assignment
                        WHERE organization_id = :organizationId
                          AND user_id = :userId
                          AND business_id = :businessId
                          AND status = 'ACTIVE'
                          AND revoked_at IS NULL
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .param("businessId", businessId)
                .query((rs, rowNum) ->
                        new ScopedAssignment(
                                BusinessRole.valueOf(rs.getString("business_role")), rs.getString("ledger_scope")))
                .optional();
    }

    public boolean selectedLedgerContains(UUID organizationId, UUID userId, UUID businessId, UUID ledgerId) {
        return jdbc.sql(
                        """
                        SELECT 1
                        FROM app.business_assignment_ledger
                        WHERE organization_id = :organizationId
                          AND user_id = :userId
                          AND business_id = :businessId
                          AND ledger_id = :ledgerId
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .param("businessId", businessId)
                .param("ledgerId", ledgerId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    public void assignSelected(
            UUID organizationId, UUID businessId, UUID userId, BusinessRole role, List<UUID> ledgerIds) {
        jdbc.sql(
                        """
                        INSERT INTO app.business_user_assignment (
                          organization_id, business_id, user_id, business_role, status, ledger_scope
                        ) VALUES (:organizationId, :businessId, :userId, :role, 'ACTIVE', 'SELECTED')
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .param("userId", userId)
                .param("role", role.name())
                .update();
        for (UUID ledgerId : ledgerIds) {
            jdbc.sql(
                            """
                            INSERT INTO app.business_assignment_ledger (
                              organization_id, business_id, user_id, ledger_id
                            ) VALUES (:organizationId, :businessId, :userId, :ledgerId)
                            """)
                    .param("organizationId", organizationId)
                    .param("businessId", businessId)
                    .param("userId", userId)
                    .param("ledgerId", ledgerId)
                    .update();
        }
    }

    /** Locks the active assignment row so concurrent ledger-access replacements are serialized. */
    public Optional<ScopedAssignment> lockActiveScoped(UUID organizationId, UUID userId, UUID businessId) {
        return jdbc.sql(
                        """
                        SELECT business_role, ledger_scope
                        FROM app.business_user_assignment
                        WHERE organization_id = :organizationId
                          AND user_id = :userId
                          AND business_id = :businessId
                          AND status = 'ACTIVE'
                          AND revoked_at IS NULL
                        FOR UPDATE
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .param("businessId", businessId)
                .query((rs, rowNum) ->
                        new ScopedAssignment(
                                BusinessRole.valueOf(rs.getString("business_role")), rs.getString("ledger_scope")))
                .optional();
    }

    public List<UUID> listSelectedLedgers(UUID organizationId, UUID userId, UUID businessId) {
        return jdbc.sql(
                        """
                        SELECT ledger_id
                        FROM app.business_assignment_ledger
                        WHERE organization_id = :organizationId
                          AND user_id = :userId
                          AND business_id = :businessId
                        ORDER BY ledger_id
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .param("businessId", businessId)
                .query(UUID.class)
                .list();
    }

    /**
     * Replaces the selected ledgers of an active assignment with exactly {@code ledgerIds} and sets
     * its scope to SELECTED. Callers lock the assignment first and validate the ledgers.
     */
    public void replaceSelectedLedgers(UUID organizationId, UUID businessId, UUID userId, List<UUID> ledgerIds) {
        jdbc.sql(
                        """
                        UPDATE app.business_user_assignment
                        SET ledger_scope = 'SELECTED'
                        WHERE organization_id = :organizationId
                          AND business_id = :businessId
                          AND user_id = :userId
                          AND status = 'ACTIVE'
                          AND revoked_at IS NULL
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .param("userId", userId)
                .update();
        jdbc.sql(
                        """
                        DELETE FROM app.business_assignment_ledger
                        WHERE organization_id = :organizationId
                          AND business_id = :businessId
                          AND user_id = :userId
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .param("userId", userId)
                .update();
        for (UUID ledgerId : ledgerIds) {
            jdbc.sql(
                            """
                            INSERT INTO app.business_assignment_ledger (
                              organization_id, business_id, user_id, ledger_id
                            ) VALUES (:organizationId, :businessId, :userId, :ledgerId)
                            """)
                    .param("organizationId", organizationId)
                    .param("businessId", businessId)
                    .param("userId", userId)
                    .param("ledgerId", ledgerId)
                    .update();
        }
    }

    /** Switches an active assignment to every ledger of the business and drops its selected-ledger rows. */
    public void grantAllLedgers(UUID organizationId, UUID businessId, UUID userId) {
        jdbc.sql(
                        """
                        UPDATE app.business_user_assignment
                        SET ledger_scope = 'ALL'
                        WHERE organization_id = :organizationId
                          AND business_id = :businessId
                          AND user_id = :userId
                          AND status = 'ACTIVE'
                          AND revoked_at IS NULL
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .param("userId", userId)
                .update();
        jdbc.sql(
                        """
                        DELETE FROM app.business_assignment_ledger
                        WHERE organization_id = :organizationId
                          AND business_id = :businessId
                          AND user_id = :userId
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .param("userId", userId)
                .update();
    }

    public record AssignmentRow(UUID businessId, BusinessRole businessRole, String ledgerScope) {}

    public record ScopedAssignment(BusinessRole businessRole, String ledgerScope) {}

    public List<AssignmentDetailRow> listActiveForBusiness(UUID organizationId, UUID businessId) {
        return jdbc.sql(
                        """
                        SELECT a.user_id, a.business_role, u.display_name, u.login_email, a.assigned_at
                        FROM app.business_user_assignment a
                        JOIN app.app_user u ON u.id = a.user_id
                        WHERE a.organization_id = :organizationId
                          AND a.business_id = :businessId
                          AND a.status = 'ACTIVE'
                          AND a.revoked_at IS NULL
                        ORDER BY u.display_name, a.user_id
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .query((rs, rowNum) ->
                        new AssignmentDetailRow(
                                rs.getObject("user_id", UUID.class),
                                rs.getString("display_name"),
                                rs.getString("login_email"),
                                BusinessRole.valueOf(rs.getString("business_role")),
                                rs.getTimestamp("assigned_at").toInstant()))
                .list();
    }

    public List<AssignmentDetailRow> listActiveForOrganization(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT a.business_id, a.user_id, a.business_role, u.display_name, u.login_email, a.assigned_at
                        FROM app.business_user_assignment a
                        JOIN app.app_user u ON u.id = a.user_id
                        WHERE a.organization_id = :organizationId
                          AND a.status = 'ACTIVE'
                          AND a.revoked_at IS NULL
                        ORDER BY a.business_id, u.display_name
                        """)
                .param("organizationId", organizationId)
                .query((rs, rowNum) ->
                        new AssignmentDetailRow(
                                rs.getObject("business_id", UUID.class),
                                rs.getObject("user_id", UUID.class),
                                rs.getString("display_name"),
                                rs.getString("login_email"),
                                BusinessRole.valueOf(rs.getString("business_role")),
                                rs.getTimestamp("assigned_at").toInstant()))
                .list();
    }

    /**
     * Creates or reactivates an assignment, or changes the role of an active one. A reactivated
     * (previously revoked) assignment starts again with access to all ledgers: the ledger list it
     * had before revocation is removed, so re-assigning never silently restores an old, narrower
     * list. An active assignment keeps its ledger scope. Run inside the caller's transaction.
     */
    public boolean assignActive(UUID organizationId, UUID businessId, UUID userId, BusinessRole role) {
        boolean reactivating =
                jdbc.sql(
                                """
                                SELECT COUNT(*) FROM app.business_user_assignment
                                WHERE organization_id = :organizationId
                                  AND business_id = :businessId
                                  AND user_id = :userId
                                  AND (status <> 'ACTIVE' OR revoked_at IS NOT NULL)
                                """)
                        .param("organizationId", organizationId)
                        .param("businessId", businessId)
                        .param("userId", userId)
                        .query(Long.class)
                        .single()
                        > 0;
        int updated =
                jdbc.sql(
                                """
                                INSERT INTO app.business_user_assignment (
                                  organization_id, business_id, user_id, business_role, status
                                ) VALUES (:organizationId, :businessId, :userId, :role, 'ACTIVE')
                                ON CONFLICT (organization_id, business_id, user_id) DO UPDATE
                                  SET business_role = EXCLUDED.business_role,
                                      ledger_scope = CASE
                                        WHEN app.business_user_assignment.status <> 'ACTIVE'
                                          OR app.business_user_assignment.revoked_at IS NOT NULL
                                        THEN 'ALL'
                                        ELSE app.business_user_assignment.ledger_scope
                                      END,
                                      status = 'ACTIVE',
                                      revoked_at = NULL,
                                      assigned_at = NOW()
                                WHERE app.business_user_assignment.status <> 'ACTIVE'
                                   OR app.business_user_assignment.revoked_at IS NOT NULL
                                   OR app.business_user_assignment.business_role <> EXCLUDED.business_role
                                """)
                        .param("organizationId", organizationId)
                        .param("businessId", businessId)
                        .param("userId", userId)
                        .param("role", role.name())
                        .update();
        if (reactivating && updated == 1) {
            jdbc.sql(
                            """
                            DELETE FROM app.business_assignment_ledger
                            WHERE organization_id = :organizationId
                              AND business_id = :businessId
                              AND user_id = :userId
                            """)
                    .param("organizationId", organizationId)
                    .param("businessId", businessId)
                    .param("userId", userId)
                    .update();
        }
        return updated == 1;
    }

    public boolean changeActiveRole(
            UUID organizationId,
            UUID businessId,
            UUID userId,
            BusinessRole expectedCurrent,
            BusinessRole newRole) {
        return jdbc.sql(
                        """
                        UPDATE app.business_user_assignment
                        SET business_role = :newRole, assigned_at = NOW()
                        WHERE organization_id = :organizationId
                          AND business_id = :businessId
                          AND user_id = :userId
                          AND status = 'ACTIVE'
                          AND revoked_at IS NULL
                          AND business_role = :expectedCurrent
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .param("userId", userId)
                .param("expectedCurrent", expectedCurrent.name())
                .param("newRole", newRole.name())
                .update() == 1;
    }

    public boolean revokeActiveAssignment(UUID organizationId, UUID businessId, UUID userId) {
        return jdbc.sql(
                        """
                        UPDATE app.business_user_assignment
                        SET status = 'REVOKED', revoked_at = NOW()
                        WHERE organization_id = :organizationId
                          AND business_id = :businessId
                          AND user_id = :userId
                          AND status = 'ACTIVE'
                          AND revoked_at IS NULL
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .param("userId", userId)
                .update() == 1;
    }

    public record AssignmentDetailRow(
            UUID businessId,
            UUID userId,
            String displayName,
            String loginEmail,
            BusinessRole businessRole,
            java.time.Instant assignedAt) {

        public AssignmentDetailRow(
                UUID userId,
                String displayName,
                String loginEmail,
                BusinessRole businessRole,
                java.time.Instant assignedAt) {
            this(null, userId, displayName, loginEmail, businessRole, assignedAt);
        }
    }
}