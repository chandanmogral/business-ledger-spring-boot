package com.loctell.businessledger.server.organizations.invitations.persistence;

import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.invitations.domain.InvitationStatus;
import com.loctell.businessledger.server.organizations.invitations.domain.OrganizationInvitation;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class OrganizationInvitationRepository {

    private final JdbcClient jdbc;

    public OrganizationInvitationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public OrganizationInvitation insert(
            UUID organizationId,
            String inviteeEmail,
            String inviteeDisplayName,
            OrgRole proposedRole,
            UUID inviterUserId,
            byte[] tokenHash,
            Instant expiresAt) {
        return jdbc.sql(
                        """
                        INSERT INTO app.organization_invitation (
                            organization_id, invitee_email, invitee_display_name, proposed_org_role,
                            inviter_user_id, token_hash, status, expires_at)
                        VALUES (:orgId, :email, :displayName, :role, :inviter, :hash, 'PENDING', :expiresAt)
                        RETURNING id, organization_id, invitee_email, invitee_display_name, proposed_org_role,
                                  inviter_user_id, token_hash, status, expires_at, accepted_at, accepted_user_id,
                                  revoked_at, revoked_by_user_id, created_at, updated_at
                        """)
                .param("orgId", organizationId)
                .param("email", normalizeEmail(inviteeEmail))
                .param("displayName", inviteeDisplayName.trim())
                .param("role", proposedRole.name())
                .param("inviter", inviterUserId)
                .param("hash", tokenHash)
                .param("expiresAt", Timestamp.from(expiresAt))
                .query(OrganizationInvitationRowMapper.INSTANCE)
                .single();
    }

    public Optional<OrganizationInvitation> findById(UUID id) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, invitee_email, invitee_display_name, proposed_org_role,
                               inviter_user_id, token_hash, status, expires_at, accepted_at, accepted_user_id,
                               revoked_at, revoked_by_user_id, created_at, updated_at
                        FROM app.organization_invitation WHERE id = :id
                        """)
                .param("id", id)
                .query(OrganizationInvitationRowMapper.INSTANCE)
                .optional();
    }

    public Optional<OrganizationInvitation> findByTokenHash(byte[] tokenHash) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, invitee_email, invitee_display_name, proposed_org_role,
                               inviter_user_id, token_hash, status, expires_at, accepted_at, accepted_user_id,
                               revoked_at, revoked_by_user_id, created_at, updated_at
                        FROM app.organization_invitation WHERE token_hash = :hash
                        """)
                .param("hash", tokenHash)
                .query(OrganizationInvitationRowMapper.INSTANCE)
                .optional();
    }

    public Optional<OrganizationInvitation> findPendingByIdAndOrganization(UUID invitationId, UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, invitee_email, invitee_display_name, proposed_org_role,
                               inviter_user_id, token_hash, status, expires_at, accepted_at, accepted_user_id,
                               revoked_at, revoked_by_user_id, created_at, updated_at
                        FROM app.organization_invitation
                        WHERE id = :id AND organization_id = :orgId AND status = 'PENDING'
                        """)
                .param("id", invitationId)
                .param("orgId", organizationId)
                .query(OrganizationInvitationRowMapper.INSTANCE)
                .optional();
    }

    public List<OrganizationInvitation> listPendingByOrganization(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, invitee_email, invitee_display_name, proposed_org_role,
                               inviter_user_id, token_hash, status, expires_at, accepted_at, accepted_user_id,
                               revoked_at, revoked_by_user_id, created_at, updated_at
                        FROM app.organization_invitation
                        WHERE organization_id = :orgId AND status = 'PENDING' AND expires_at > NOW()
                        ORDER BY created_at DESC
                        """)
                .param("orgId", organizationId)
                .query(OrganizationInvitationRowMapper.INSTANCE)
                .list();
    }

    public int revokePending(UUID invitationId, UUID organizationId, UUID revokedByUserId, Instant revokedAt) {
        return jdbc.sql(
                        """
                        UPDATE app.organization_invitation
                        SET status = 'REVOKED', revoked_at = :revokedAt, revoked_by_user_id = :revokedBy,
                            updated_at = NOW()
                        WHERE id = :id AND organization_id = :orgId AND status = 'PENDING'
                        """)
                .param("revokedAt", Timestamp.from(revokedAt))
                .param("revokedBy", revokedByUserId)
                .param("id", invitationId)
                .param("orgId", organizationId)
                .update();
    }

    public List<UUID> revokePendingForEmail(UUID organizationId, String inviteeEmail, Instant revokedAt) {
        return revokeOtherPendingForEmail(organizationId, inviteeEmail, UUID.randomUUID(), revokedAt);
    }

    public List<UUID> revokeOtherPendingForEmail(
            UUID organizationId, String inviteeEmail, UUID exceptId, Instant revokedAt) {
        return jdbc.sql(
                        """
                        UPDATE app.organization_invitation
                        SET status = 'REVOKED', revoked_at = :revokedAt, updated_at = NOW()
                        WHERE organization_id = :orgId
                          AND lower(invitee_email) = lower(:email)
                          AND status = 'PENDING'
                          AND id <> :exceptId
                        RETURNING id
                        """)
                .param("revokedAt", Timestamp.from(revokedAt))
                .param("orgId", organizationId)
                .param("email", normalizeEmail(inviteeEmail))
                .param("exceptId", exceptId)
                .query((rs, rowNum) -> rs.getObject("id", UUID.class))
                .list();
    }

    public Optional<OrganizationInvitation> acceptPending(UUID invitationId, UUID acceptedUserId, Instant acceptedAt) {
        return jdbc.sql(
                        """
                        UPDATE app.organization_invitation
                        SET status = 'ACCEPTED', accepted_at = :acceptedAt, accepted_user_id = :acceptedUser,
                            updated_at = NOW()
                        WHERE id = :id AND status = 'PENDING' AND expires_at > NOW()
                        RETURNING id, organization_id, invitee_email, invitee_display_name, proposed_org_role,
                                  inviter_user_id, token_hash, status, expires_at, accepted_at, accepted_user_id,
                                  revoked_at, revoked_by_user_id, created_at, updated_at
                        """)
                .param("acceptedAt", Timestamp.from(acceptedAt))
                .param("acceptedUser", acceptedUserId)
                .param("id", invitationId)
                .query(OrganizationInvitationRowMapper.INSTANCE)
                .optional();
    }

    public Optional<OrganizationInvitation> findByIdForUpdate(UUID invitationId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, invitee_email, invitee_display_name, proposed_org_role,
                               inviter_user_id, token_hash, status, expires_at, accepted_at, accepted_user_id,
                               revoked_at, revoked_by_user_id, created_at, updated_at
                        FROM app.organization_invitation WHERE id = :id FOR UPDATE
                        """)
                .param("id", invitationId)
                .query(OrganizationInvitationRowMapper.INSTANCE)
                .optional();
    }

    public static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }
}