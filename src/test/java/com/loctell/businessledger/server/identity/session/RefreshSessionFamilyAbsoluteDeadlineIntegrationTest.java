package com.loctell.businessledger.server.identity.session;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.shared.config.SecurityProperties;
import com.loctell.businessledger.server.shared.security.TokenHashing;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class RefreshSessionFamilyAbsoluteDeadlineIntegrationTest extends PostgresIntegrationSupport {

  @Autowired SessionTokenService sessionTokenService;

  @Autowired RefreshSessionRepository refreshSessionRepository;

  @Autowired AppUserRepository appUserRepository;

  @Autowired SecurityProperties securityProperties;

  @Test
  void newlyIssuedFamilyGetsAbsoluteDeadlineFromPolicy() {
    var user = appUserRepository.insert("family-cap@example.com", "Cap", UserStatus.ACTIVE);
    SessionTokenService.SessionTokens tokens = sessionTokenService.issueForUser(user.id());
    var row = refreshSessionRepository
        .findByTokenHash(TokenHashing.hashToken(tokens.refreshToken()))
        .orElseThrow();

    Duration absoluteTtl = securityProperties.refreshFamilyAbsoluteTtl();
    Instant expected = row.issuedAt().plus(absoluteTtl);
    assertThat(row.familyAbsoluteExpiresAt()).isBetween(expected.minusSeconds(2), expected.plusSeconds(2));
    assertThat(tokens.refreshTokenFamilyId()).isEqualTo(row.tokenFamilyId());
    assertThat(row.expiresAt()).isBeforeOrEqualTo(row.familyAbsoluteExpiresAt());
  }

  @Test
  void rotationPreservesFamilyAbsoluteAndCapsRollingExpiry() {
    var user = appUserRepository.insert("family-rotate@example.com", "Rotate", UserStatus.ACTIVE);
    SessionTokenService.SessionTokens first = sessionTokenService.issueForUser(user.id());
    var firstRow = refreshSessionRepository
        .findByTokenHash(TokenHashing.hashToken(first.refreshToken()))
        .orElseThrow();

    SessionTokenService.SessionTokens rotated = sessionTokenService.rotateRefreshToken(first.refreshToken());
    var nextRow = refreshSessionRepository
        .findByTokenHash(TokenHashing.hashToken(rotated.refreshToken()))
        .orElseThrow();

    assertThat(nextRow.tokenFamilyId()).isEqualTo(firstRow.tokenFamilyId());
    assertThat(nextRow.familyAbsoluteExpiresAt()).isEqualTo(firstRow.familyAbsoluteExpiresAt());
    assertThat(nextRow.expiresAt()).isBeforeOrEqualTo(nextRow.familyAbsoluteExpiresAt());
    assertThat(rotated.refreshTokenFamilyId()).isEqualTo(firstRow.tokenFamilyId());
  }
}