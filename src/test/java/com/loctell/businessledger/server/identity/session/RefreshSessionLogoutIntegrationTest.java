package com.loctell.businessledger.server.identity.session;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.shared.security.TokenHashing;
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
class RefreshSessionLogoutIntegrationTest extends PostgresIntegrationSupport {

  @Autowired SessionTokenService sessionTokenService;

  @Autowired RefreshSessionRepository refreshSessionRepository;

  @Autowired AppUserRepository appUserRepository;

  @Test
  void logoutRevokesCurrentRefreshToken() {
    var user = appUserRepository.insert("logout@example.com", "Logout", UserStatus.ACTIVE);
    SessionTokenService.SessionTokens tokens = sessionTokenService.issueForUser(user.id());
    sessionTokenService.revokeCurrentRefreshToken(tokens.refreshToken());

    assertThat(refreshSessionRepository.findActiveByTokenHash(TokenHashing.hashToken(tokens.refreshToken())))
        .isEmpty();
    assertThatThrownBy(() -> sessionTokenService.rotateRefreshToken(tokens.refreshToken()))
        .isInstanceOf(SessionTokenService.SessionException.class);
  }

  @Test
  void repeatedLogoutIsIdempotent() {
    var user = appUserRepository.insert("logout2@example.com", "Logout2", UserStatus.ACTIVE);
    SessionTokenService.SessionTokens tokens = sessionTokenService.issueForUser(user.id());
    sessionTokenService.revokeCurrentRefreshToken(tokens.refreshToken());
    sessionTokenService.revokeCurrentRefreshToken(tokens.refreshToken());
    assertThat(refreshSessionRepository.findActiveByTokenHash(TokenHashing.hashToken(tokens.refreshToken())))
        .isEmpty();
  }
}