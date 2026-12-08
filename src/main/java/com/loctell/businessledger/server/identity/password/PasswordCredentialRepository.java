package com.loctell.businessledger.server.identity.password;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class PasswordCredentialRepository {

    private final JdbcClient jdbc;

    public PasswordCredentialRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Credential> findByUserId(UUID userId) {
        return jdbc.sql(
                        """
                        SELECT password_hash, must_change
                        FROM app.user_password
                        WHERE user_id = :userId
                        """)
                .param("userId", userId)
                .query((rs, rowNum) -> new Credential(rs.getString("password_hash"), rs.getBoolean("must_change")))
                .optional();
    }

    public void upsert(UUID userId, String passwordHash, boolean mustChange) {
        jdbc.sql(
                        """
                        INSERT INTO app.user_password (user_id, password_hash, must_change)
                        VALUES (:userId, :passwordHash, :mustChange)
                        ON CONFLICT (user_id) DO UPDATE
                        SET password_hash = EXCLUDED.password_hash,
                            must_change = EXCLUDED.must_change,
                            updated_at = NOW()
                        """)
                .param("userId", userId)
                .param("passwordHash", passwordHash)
                .param("mustChange", mustChange)
                .update();
    }

    public record Credential(String passwordHash, boolean mustChange) {}
}
