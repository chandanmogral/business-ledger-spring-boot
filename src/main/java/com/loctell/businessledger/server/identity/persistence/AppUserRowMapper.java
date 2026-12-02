package com.loctell.businessledger.server.identity.persistence;

import com.loctell.businessledger.server.identity.domain.AppUser;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

enum AppUserRowMapper implements RowMapper<AppUser> {
    INSTANCE;

    @Override
    public AppUser mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new AppUser(
                rs.getObject("id", UUID.class),
                rs.getString("login_email"),
                rs.getString("display_name"),
                UserStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}