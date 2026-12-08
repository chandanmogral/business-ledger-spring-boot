package com.loctell.businessledger.server.identity.persistence;

import com.loctell.businessledger.server.identity.domain.AppUser;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class AppUserRepository {

    private final JdbcClient jdbc;

    public AppUserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<AppUser> findById(UUID id) {
        return jdbc.sql(
                        """
                        SELECT id, login_email, display_name, status, created_at, updated_at
                        FROM app.app_user WHERE id = :id
                        """)
                .param("id", id)
                .query(AppUserRowMapper.INSTANCE)
                .optional();
    }

    public Optional<AppUser> findByUsernameOrEmail(String identifier) {
        String normalized = identifier.trim().toLowerCase();
        Optional<AppUser> byEmail = findByLoginEmailNormalized(normalized);
        Optional<AppUser> byUsername =
                jdbc.sql(
                                """
                                SELECT id, login_email, display_name, status, created_at, updated_at
                                FROM app.app_user
                                WHERE login_username IS NOT NULL AND lower(login_username) = :username
                                """)
                        .param("username", normalized)
                        .query(AppUserRowMapper.INSTANCE)
                        .optional();
        if (byEmail.isPresent() && byUsername.isPresent() && !byEmail.get().id().equals(byUsername.get().id())) {
            return Optional.empty();
        }
        return byUsername.isPresent() ? byUsername : byEmail;
    }

    public void setLoginUsername(UUID userId, String username) {
        jdbc.sql(
                        """
                        UPDATE app.app_user
                        SET login_username = :username, updated_at = NOW()
                        WHERE id = :id
                        """)
                .param("username", username.trim().toLowerCase())
                .param("id", userId)
                .update();
    }

    public Optional<AppUser> findByLoginEmailNormalized(String normalizedEmail) {
        return jdbc.sql(
                        """
                        SELECT id, login_email, display_name, status, created_at, updated_at
                        FROM app.app_user WHERE lower(login_email) = lower(:email)
                        """)
                .param("email", normalizedEmail)
                .query(AppUserRowMapper.INSTANCE)
                .optional();
    }

    public AppUser insert(String loginEmail, String displayName, UserStatus status) {
        return jdbc.sql(
                        """
                        INSERT INTO app.app_user (login_email, display_name, status)
                        VALUES (:email, :displayName, :status)
                        RETURNING id, login_email, display_name, status, created_at, updated_at
                        """)
                .param("email", loginEmail.trim().toLowerCase())
                .param("displayName", displayName)
                .param("status", status.name())
                .query(AppUserRowMapper.INSTANCE)
                .single();
    }

    public void updateStatus(UUID userId, UserStatus status) {
        jdbc.sql("""
                        UPDATE app.app_user SET status = :status, updated_at = NOW() WHERE id = :id
                        """)
                .param("status", status.name())
                .param("id", userId)
                .update();
    }
}