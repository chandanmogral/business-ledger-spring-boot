package com.loctell.businessledger.server.identity.persistence;

import com.loctell.businessledger.server.identity.domain.AppUser;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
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

    /**
     * The sign-in user for a tenant organization: a username is looked up only among the organization's non-revoked
     * members (usernames are unique per organization, V27); an email is globally unique. Empty when the identifier
     * matches nobody, or a username and an email that belong to different users.
     */
    public Optional<AppUser> findTenantLoginUser(String identifier, String organizationSlug) {
        String normalized = identifier.trim().toLowerCase();
        List<AppUser> byUsername =
                jdbc.sql(
                                """
                                SELECT u.id, u.login_email, u.display_name, u.status, u.created_at, u.updated_at
                                FROM app.app_user u
                                JOIN app.organization_membership m ON m.user_id = u.id AND m.status <> 'REVOKED'
                                JOIN app.organization o ON o.id = m.organization_id
                                WHERE lower(o.slug) = lower(:slug)
                                  AND u.login_username IS NOT NULL AND lower(u.login_username) = :username
                                """)
                        .param("slug", organizationSlug.trim())
                        .param("username", normalized)
                        .query(AppUserRowMapper.INSTANCE)
                        .list();
        return resolveLogin(byUsername, normalized);
    }

    /** The sign-in user for the platform realm: a username is looked up only among active platform admins. */
    public Optional<AppUser> findPlatformLoginUser(String identifier) {
        String normalized = identifier.trim().toLowerCase();
        List<AppUser> byUsername =
                jdbc.sql(
                                """
                                SELECT u.id, u.login_email, u.display_name, u.status, u.created_at, u.updated_at
                                FROM app.app_user u
                                JOIN app.platform_admin_grant g ON g.user_id = u.id AND g.enabled AND g.revoked_at IS NULL
                                WHERE u.login_username IS NOT NULL AND lower(u.login_username) = :username
                                """)
                        .param("username", normalized)
                        .query(AppUserRowMapper.INSTANCE)
                        .list();
        return resolveLogin(byUsername, normalized);
    }

    private Optional<AppUser> resolveLogin(List<AppUser> byUsername, String normalized) {
        if (byUsername.size() > 1) {
            return Optional.empty();
        }
        Optional<AppUser> byEmail = findByLoginEmailNormalized(normalized);
        if (byUsername.isEmpty()) {
            return byEmail;
        }
        AppUser user = byUsername.get(0);
        if (byEmail.isPresent() && !byEmail.get().id().equals(user.id())) {
            return Optional.empty();
        }
        return Optional.of(user);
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

    public Optional<String> findLoginUsername(UUID userId) {
        return jdbc.sql("SELECT login_username FROM app.app_user WHERE id = :id")
                .param("id", userId)
                .query((rs, rowNum) -> rs.getString("login_username"))
                .optional()
                .filter(java.util.Objects::nonNull);
    }

    /** Changes only the display name, which follows the profile's first and last name. */
    public void updateDisplayName(UUID userId, String displayName) {
        jdbc.sql("UPDATE app.app_user SET display_name = :displayName, updated_at = NOW() WHERE id = :id")
                .param("displayName", displayName)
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

    /** Case-insensitive: whether a non-revoked member of the organization already uses this username (V27 rule). */
    public boolean isUsernameTakenInOrganization(UUID organizationId, String username) {
        return jdbc.sql(
                        """
                        SELECT 1 FROM app.app_user u
                        JOIN app.organization_membership m ON m.user_id = u.id AND m.status <> 'REVOKED'
                        WHERE m.organization_id = :org
                          AND u.login_username IS NOT NULL AND lower(u.login_username) = lower(:username)
                        LIMIT 1
                        """)
                .param("org", organizationId)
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