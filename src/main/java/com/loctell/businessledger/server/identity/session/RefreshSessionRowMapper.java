package com.loctell.businessledger.server.identity.session;

import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

enum RefreshSessionRowMapper implements RowMapper<RefreshSessionRow> {
    INSTANCE;

    @Override
    public RefreshSessionRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new RefreshSessionRow(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getBytes("token_hash"),
                rs.getObject("token_family_id", UUID.class),
                rs.getTimestamp("issued_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("family_absolute_expires_at").toInstant(),
                rs.getTimestamp("rotated_at") != null ? rs.getTimestamp("rotated_at").toInstant() : null,
                rs.getTimestamp("revoked_at") != null ? rs.getTimestamp("revoked_at").toInstant() : null,
                rs.getObject("replaced_by_id", UUID.class));
    }
}