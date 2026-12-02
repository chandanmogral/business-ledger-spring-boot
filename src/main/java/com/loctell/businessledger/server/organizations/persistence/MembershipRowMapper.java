package com.loctell.businessledger.server.organizations.persistence;

import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

final class MembershipRowMapper {

    static final RowMapper<MembershipRow> INSTANCE = (rs, rowNum) -> map(rs, true);
    static final RowMapper<MembershipRow> INSERT = (rs, rowNum) -> map(rs, false);

    private MembershipRowMapper() {}

    private static MembershipRow map(ResultSet rs, boolean joined) throws SQLException {
        if (joined) {
            return new MembershipRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject("organization_id", UUID.class),
                    rs.getString("organization_name"),
                    rs.getString("slug"),
                    rs.getString("organization_status"),
                    rs.getObject("user_id", UUID.class),
                    OrgRole.valueOf(rs.getString("org_role")),
                    MembershipStatus.valueOf(rs.getString("membership_status")));
        }
        return new MembershipRow(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                null,
                null,
                null,
                rs.getObject("user_id", UUID.class),
                OrgRole.valueOf(rs.getString("org_role")),
                MembershipStatus.valueOf(rs.getString("status")));
    }
}