package com.loctell.businessledger.server.organizations.invitations.persistence;

import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.invitations.domain.InvitationStatus;
import com.loctell.businessledger.server.organizations.invitations.domain.OrganizationInvitation;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;

final class OrganizationInvitationRowMapper {

    static final RowMapper<OrganizationInvitation> INSTANCE = OrganizationInvitationRowMapper::map;

    private OrganizationInvitationRowMapper() {}

    private static OrganizationInvitation map(ResultSet rs, int rowNum) throws SQLException {
        return new OrganizationInvitation(
                rs.getObject("id", java.util.UUID.class),
                rs.getObject("organization_id", java.util.UUID.class),
                rs.getString("invitee_email"),
                rs.getString("invitee_display_name"),
                OrgRole.valueOf(rs.getString("proposed_org_role")),
                rs.getObject("inviter_user_id", java.util.UUID.class),
                rs.getBytes("token_hash"),
                InvitationStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("expires_at").toInstant(),
                timestamp(rs, "accepted_at"),
                rs.getObject("accepted_user_id", java.util.UUID.class),
                timestamp(rs, "revoked_at"),
                rs.getObject("revoked_by_user_id", java.util.UUID.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static Instant timestamp(ResultSet rs, String column) throws SQLException {
        var ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}