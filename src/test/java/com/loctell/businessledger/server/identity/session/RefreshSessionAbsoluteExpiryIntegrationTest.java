package com.loctell.businessledger.server.identity.session;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.shared.security.TokenHashing;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Timestamp;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class RefreshSessionAbsoluteExpiryIntegrationTest extends PostgresIntegrationSupport {

    @Autowired
    SessionTokenService sessionTokenService;

    @Autowired
    RefreshSessionRepository refreshSessionRepository;

    @Autowired
    AppUserRepository appUserRepository;

    @Autowired
    JdbcClient jdbc;

    @Test
    void refreshStopsAfterFamilyAbsoluteDeadlineDespiteValidRollingExpiry() {
        var user = appUserRepository.insert("absolute@example.com", "Absolute", UserStatus.ACTIVE);
        SessionTokenService.SessionTokens first = sessionTokenService.issueForUser(user.id());
        var row = refreshSessionRepository
                .findByTokenHash(TokenHashing.hashToken(first.refreshToken()))
                .orElseThrow();

        Instant pastAbsolute = Instant.now().minusSeconds(60);
        jdbc.sql(
                        """
                        UPDATE app.refresh_session
                        SET family_absolute_expires_at = :absolute, expires_at = :rolling
                        WHERE id = :id
                        """)
                .param("absolute", Timestamp.from(pastAbsolute))
                .param("rolling", Timestamp.from(Instant.now().plusSeconds(3600)))
                .param("id", row.id())
                .update();

        assertThatThrownBy(() -> sessionTokenService.rotateRefreshToken(first.refreshToken()))
                .isInstanceOf(SessionTokenService.SessionException.class);
    }
}