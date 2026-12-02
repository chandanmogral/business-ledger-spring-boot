package com.loctell.businessledger.server.identity.session;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class RefreshSessionServiceIntegrationTest extends PostgresIntegrationSupport {

    @Autowired
    SessionTokenService sessionTokenService;

    @Autowired
    AppUserRepository appUserRepository;

    @Test
    void rotatesAndDetectsReuse() {
        var user = appUserRepository.insert("refresh@example.com", "Refresh", UserStatus.ACTIVE);
        SessionTokenService.SessionTokens first = sessionTokenService.issueForUser(user.id());
        SessionTokenService.SessionTokens rotated =
                sessionTokenService.rotateRefreshToken(first.refreshToken());
        assertThat(rotated.accessToken()).isNotBlank();
        assertThatThrownBy(() -> sessionTokenService.rotateRefreshToken(first.refreshToken()))
                .isInstanceOf(SessionTokenService.SessionException.class);
    }
}