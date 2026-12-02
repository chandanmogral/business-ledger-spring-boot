package com.loctell.businessledger.server.identity.persistence;

import com.loctell.businessledger.server.identity.domain.CeremonyType;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

enum WebAuthnChallengeRowMapper implements RowMapper<WebAuthnChallengeRow> {
    INSTANCE;

    @Override
    public WebAuthnChallengeRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new WebAuthnChallengeRow(
                rs.getObject("id", UUID.class),
                rs.getBytes("challenge"),
                CeremonyType.valueOf(rs.getString("ceremony_type")),
                rs.getObject("user_id", UUID.class),
                rs.getObject("invitation_id", UUID.class),
                rs.getString("rp_id"),
                rs.getString("origin"),
                rs.getTimestamp("issued_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("consumed_at") != null ? rs.getTimestamp("consumed_at").toInstant() : null);
    }
}