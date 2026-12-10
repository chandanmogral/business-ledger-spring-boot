package com.loctell.businessledger.server.organizations.persistence;

import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class OrganizationMembershipRepository {

    private final JdbcClient jdbc;

    public OrganizationMembershipRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<MembershipRow> findActiveMembership(UUID organizationId, UUID userId) {
        return jdbc.sql(
                        """
                        SELECT m.id, m.organization_id, o.name as organization_name, o.slug, o.status as organization_status,
                               m.user_id, m.org_role, m.status as membership_status
                        FROM app.organization_membership m
                        JOIN app.organization o ON o.id = m.organization_id
                        WHERE m.organization_id = :organizationId
                          AND m.user_id = :userId
                          AND m.status = 'ACTIVE'
                          AND o.status = 'ACTIVE'
                          AND o.system_reserved = FALSE
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .query(MembershipRowMapper.INSTANCE)
                .optional();
    }

    public List<MembershipRow> findActiveMembershipsForUser(UUID userId) {
        return jdbc.sql(
                        """
                        SELECT m.id, m.organization_id, o.name as organization_name, o.slug, o.status as organization_status,
                               m.user_id, m.org_role, m.status as membership_status
                        FROM app.organization_membership m
                        JOIN app.organization o ON o.id = m.organization_id
                        WHERE m.user_id = :userId AND m.status = 'ACTIVE' AND o.status = 'ACTIVE'
                          AND o.system_reserved = FALSE
                        ORDER BY o.name
                        """)
                .param("userId", userId)
                .query(MembershipRowMapper.INSTANCE)
                .list();
    }

    /** User ids with an ACTIVE membership row, whatever the organization's own status. */
    public List<UUID> listActiveMemberUserIds(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT user_id FROM app.organization_membership
                        WHERE organization_id = :organizationId AND status = 'ACTIVE'
                        ORDER BY user_id
                        """)
                .param("organizationId", organizationId)
                .query(UUID.class)
                .list();
    }

    public List<MemberSummaryRow> listActiveMemberSummaries(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT m.user_id, u.display_name, u.login_email, m.org_role
                        FROM app.organization_membership m
                        JOIN app.app_user u ON u.id = m.user_id
                        JOIN app.organization o ON o.id = m.organization_id
                        WHERE m.organization_id = :organizationId
                          AND m.status = 'ACTIVE'
                          AND o.status = 'ACTIVE'
                          AND u.status = 'ACTIVE'
                        ORDER BY u.display_name, m.user_id
                        """)
                .param("organizationId", organizationId)
                .query((rs, rowNum) ->
                        new MemberSummaryRow(
                                rs.getObject("user_id", UUID.class),
                                rs.getString("display_name"),
                                rs.getString("login_email"),
                                OrgRole.valueOf(rs.getString("org_role"))))
                .list();
    }

    public MembershipRow insert(
            UUID organizationId, UUID userId, OrgRole orgRole, MembershipStatus status) {
        return jdbc.sql(
                        """
                        INSERT INTO app.organization_membership (organization_id, user_id, org_role, status)
                        VALUES (:organizationId, :userId, :orgRole, :status)
                        RETURNING id, organization_id, user_id, org_role, status
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .param("orgRole", orgRole.name())
                .param("status", status.name())
                .query(MembershipRowMapper.INSERT)
                .single();
    }

    public record MemberSummaryRow(UUID userId, String displayName, String loginEmail, OrgRole orgRole) {}
}