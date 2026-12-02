package com.loctell.businessledger.server.identity.persistence;

import com.loctell.businessledger.server.identity.domain.PasskeyCredential;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

enum PasskeyCredentialRowMapper implements RowMapper<PasskeyCredential> {
    INSTANCE;

    @Override
    public PasskeyCredential mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new PasskeyCredential(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getBytes("credential_id"),
                rs.getBytes("public_key_cose"),
                rs.getLong("signature_count"),
                rs.getString("label"),
                rs.getString("transports"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("last_used_at") != null ? rs.getTimestamp("last_used_at").toInstant() : null,
                rs.getTimestamp("revoked_at") != null ? rs.getTimestamp("revoked_at").toInstant() : null);
    }
}