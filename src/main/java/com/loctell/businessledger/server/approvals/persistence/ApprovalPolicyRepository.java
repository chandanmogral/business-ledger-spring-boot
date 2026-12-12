package com.loctell.businessledger.server.approvals.persistence;

import com.loctell.businessledger.server.approvals.domain.ApprovalPolicy;
import com.loctell.businessledger.server.approvals.domain.ApprovalQuorum;
import com.loctell.businessledger.server.approvals.domain.ApproverSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Organization default approval policy (organization_configuration) and per-business overrides (V30). */
@Repository
public class ApprovalPolicyRepository {

    private final JdbcClient jdbc;

    public ApprovalPolicyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The organization default; a missing configuration row means {@link ApprovalPolicy#DEFAULT}. */
    public ApprovalPolicy findOrganizationDefault(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT approval_approver_source, approval_quorum, approval_org_admin_required,
                               approval_org_admin_override
                        FROM app.organization_configuration WHERE organization_id = :id
                        """)
                .param("id", organizationId)
                .query((rs, rowNum) -> new ApprovalPolicy(
                        ApproverSource.valueOf(rs.getString("approval_approver_source")),
                        ApprovalQuorum.valueOf(rs.getString("approval_quorum")),
                        rs.getBoolean("approval_org_admin_required"),
                        rs.getBoolean("approval_org_admin_override"),
                        List.of()))
                .optional()
                .orElse(ApprovalPolicy.DEFAULT);
    }

    public void saveOrganizationDefault(UUID organizationId, ApprovalPolicy policy, UUID updatedBy) {
        jdbc.sql(
                        """
                        INSERT INTO app.organization_configuration
                            (organization_id, approval_approver_source, approval_quorum, approval_org_admin_required,
                             approval_org_admin_override, updated_by_user_id)
                        VALUES (:id, :source, :quorum, :orgAdminRequired, :override, :by)
                        ON CONFLICT (organization_id) DO UPDATE
                        SET approval_approver_source = EXCLUDED.approval_approver_source,
                            approval_quorum = EXCLUDED.approval_quorum,
                            approval_org_admin_required = EXCLUDED.approval_org_admin_required,
                            approval_org_admin_override = EXCLUDED.approval_org_admin_override,
                            updated_by_user_id = EXCLUDED.updated_by_user_id,
                            updated_at = NOW()
                        """)
                .param("id", organizationId)
                .param("source", policy.approverSource().name())
                .param("quorum", policy.quorum().name())
                .param("orgAdminRequired", policy.orgAdminRequired())
                .param("override", policy.orgAdminOverride())
                .param("by", updatedBy)
                .update();
    }

    /** A business override (without the organization-wide override switch, which the caller merges in). */
    public Optional<BusinessPolicyRow> findBusinessPolicy(UUID organizationId, UUID businessId) {
        return listBusinessPolicies(organizationId, businessId).stream().findFirst();
    }

    public List<BusinessPolicyRow> listBusinessPolicies(UUID organizationId) {
        return listBusinessPolicies(organizationId, null);
    }

    private List<BusinessPolicyRow> listBusinessPolicies(UUID organizationId, UUID businessId) {
        Map<UUID, BusinessPolicyRow> rows = new LinkedHashMap<>();
        jdbc.sql(
                        """
                        SELECT business_id, approver_source, quorum, org_admin_required, updated_at
                        FROM app.business_approval_policy
                        WHERE organization_id = :org
                          AND (CAST(:business AS UUID) IS NULL OR business_id = CAST(:business AS UUID))
                        ORDER BY business_id
                        """)
                .param("org", organizationId)
                .param("business", businessId)
                .query((rs, rowNum) -> new BusinessPolicyRow(
                        rs.getObject("business_id", UUID.class),
                        ApproverSource.valueOf(rs.getString("approver_source")),
                        ApprovalQuorum.valueOf(rs.getString("quorum")),
                        rs.getBoolean("org_admin_required"),
                        new ArrayList<>(),
                        rs.getTimestamp("updated_at").toInstant()))
                .list()
                .forEach(row -> rows.put(row.businessId(), row));
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<UUID>> approvers = new HashMap<>();
        jdbc.sql(
                        """
                        SELECT business_id, user_id FROM app.business_approval_approver
                        WHERE organization_id = :org
                          AND (CAST(:business AS UUID) IS NULL OR business_id = CAST(:business AS UUID))
                        ORDER BY business_id, user_id
                        """)
                .param("org", organizationId)
                .param("business", businessId)
                .query((rs, rowNum) -> Map.entry(
                        rs.getObject("business_id", UUID.class), rs.getObject("user_id", UUID.class)))
                .list()
                .forEach(e -> approvers.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        return rows.values().stream()
                .map(row -> new BusinessPolicyRow(
                        row.businessId(),
                        row.approverSource(),
                        row.quorum(),
                        row.orgAdminRequired(),
                        List.copyOf(approvers.getOrDefault(row.businessId(), List.of())),
                        row.updatedAt()))
                .toList();
    }

    public void saveBusinessPolicy(
            UUID organizationId,
            UUID businessId,
            ApproverSource source,
            ApprovalQuorum quorum,
            boolean orgAdminRequired,
            List<UUID> customApproverIds,
            UUID updatedBy) {
        jdbc.sql(
                        """
                        INSERT INTO app.business_approval_policy
                            (organization_id, business_id, approver_source, quorum, org_admin_required, updated_by_user_id)
                        VALUES (:org, :business, :source, :quorum, :orgAdminRequired, :by)
                        ON CONFLICT (organization_id, business_id) DO UPDATE
                        SET approver_source = EXCLUDED.approver_source,
                            quorum = EXCLUDED.quorum,
                            org_admin_required = EXCLUDED.org_admin_required,
                            updated_by_user_id = EXCLUDED.updated_by_user_id,
                            updated_at = NOW()
                        """)
                .param("org", organizationId)
                .param("business", businessId)
                .param("source", source.name())
                .param("quorum", quorum.name())
                .param("orgAdminRequired", orgAdminRequired)
                .param("by", updatedBy)
                .update();
        jdbc.sql("DELETE FROM app.business_approval_approver WHERE organization_id = :org AND business_id = :business")
                .param("org", organizationId)
                .param("business", businessId)
                .update();
        if (source != ApproverSource.CUSTOM) {
            return;
        }
        for (UUID userId : customApproverIds) {
            jdbc.sql(
                            """
                            INSERT INTO app.business_approval_approver (organization_id, business_id, user_id)
                            VALUES (:org, :business, :user)
                            """)
                    .param("org", organizationId)
                    .param("business", businessId)
                    .param("user", userId)
                    .update();
        }
    }

    public boolean deleteBusinessPolicy(UUID organizationId, UUID businessId) {
        return jdbc.sql(
                        "DELETE FROM app.business_approval_policy WHERE organization_id = :org AND business_id = :business")
                        .param("org", organizationId)
                        .param("business", businessId)
                        .update()
                > 0;
    }

    /** Businesses where this user is a named (CUSTOM) approver. */
    public List<UUID> listBusinessesWhereNamedApprover(UUID organizationId, UUID userId) {
        return jdbc.sql(
                        """
                        SELECT a.business_id FROM app.business_approval_approver a
                        JOIN app.business_approval_policy p
                          ON p.organization_id = a.organization_id AND p.business_id = a.business_id
                        WHERE a.organization_id = :org AND a.user_id = :user AND p.approver_source = 'CUSTOM'
                        ORDER BY a.business_id
                        """)
                .param("org", organizationId)
                .param("user", userId)
                .query(UUID.class)
                .list();
    }

    /** Business admins of one business whose user and membership are both active. */
    public java.util.Set<UUID> listActiveBusinessAdminIds(UUID organizationId, UUID businessId) {
        return new java.util.LinkedHashSet<>(jdbc.sql(
                        """
                        SELECT a.user_id FROM app.business_user_assignment a
                        JOIN app.organization_membership m
                          ON m.organization_id = a.organization_id AND m.user_id = a.user_id AND m.status = 'ACTIVE'
                        JOIN app.app_user u ON u.id = a.user_id AND u.status = 'ACTIVE'
                        WHERE a.organization_id = :org AND a.business_id = :business
                          AND a.business_role = 'BUSINESS_ADMIN' AND a.status = 'ACTIVE' AND a.revoked_at IS NULL
                        ORDER BY a.user_id
                        """)
                .param("org", organizationId)
                .param("business", businessId)
                .query(UUID.class)
                .list());
    }

    /** Members whose user and membership are both active. */
    /** Active organization admins, who may approve or reject where the rule lets them. */
    public java.util.Set<UUID> listActiveOrgAdminIds(UUID organizationId) {
        return new java.util.LinkedHashSet<>(jdbc.sql(
                        """
                        SELECT m.user_id FROM app.organization_membership m
                        JOIN app.app_user u ON u.id = m.user_id AND u.status = 'ACTIVE'
                        WHERE m.organization_id = :org AND m.status = 'ACTIVE' AND m.org_role = 'ORG_ADMIN'
                        ORDER BY m.user_id
                        """)
                .param("org", organizationId)
                .query(UUID.class)
                .list());
    }

    public java.util.Set<UUID> listActiveMemberIds(UUID organizationId) {
        return new java.util.HashSet<>(jdbc.sql(
                        """
                        SELECT m.user_id FROM app.organization_membership m
                        JOIN app.app_user u ON u.id = m.user_id AND u.status = 'ACTIVE'
                        WHERE m.organization_id = :org AND m.status = 'ACTIVE'
                        """)
                .param("org", organizationId)
                .query(UUID.class)
                .list());
    }

    public Map<UUID, String> displayNames(java.util.Collection<UUID> userIds) {
        Map<UUID, String> names = new HashMap<>();
        if (userIds.isEmpty()) {
            return names;
        }
        jdbc.sql("SELECT id, display_name FROM app.app_user WHERE id IN (:ids)")
                .param("ids", List.copyOf(userIds))
                .query((rs, rowNum) -> Map.entry(rs.getObject("id", UUID.class), rs.getString("display_name")))
                .list()
                .forEach(e -> names.put(e.getKey(), e.getValue()));
        return names;
    }

    public record BusinessPolicyRow(
            UUID businessId,
            ApproverSource approverSource,
            ApprovalQuorum quorum,
            boolean orgAdminRequired,
            List<UUID> customApproverIds,
            Instant updatedAt) {}
}
