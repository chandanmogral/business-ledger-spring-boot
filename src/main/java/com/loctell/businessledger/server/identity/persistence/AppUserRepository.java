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

    /** Changes the sign-in email (stored lowercase) and display name. The username is never changed here. */
    public void updateEmailAndDisplayName(UUID userId, String loginEmail, String displayName) {
        jdbc.sql(
                        """
                        UPDATE app.app_user
                        SET login_email = :email, display_name = :displayName, updated_at = NOW()
                        WHERE id = :id
                        """)
                .param("email", loginEmail.trim().toLowerCase())
                .param("displayName", displayName)
                .param("id", userId)
                .update();
    }

    /** Case-insensitive, matching the app_user_login_username_lower_idx unique index. */
    public boolean isLoginUsernameTaken(String username) {
        return jdbc.sql(
                        """
                        SELECT 1 FROM app.app_user
                        WHERE login_username IS NOT NULL AND lower(login_username) = lower(:username)
                        """)
                .param("username", username.trim())
                .query(Integer.class)
                .optional()
                .isPresent();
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