package com.loctell.businessledger.server.identity.webauthn;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.WebAuthnChallengeRepository;
import com.loctell.businessledger.server.identity.domain.CeremonyType;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import com.webauthn4j.util.Base64UrlUtil;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class WebAuthnFailedAssertionIntegrationTest extends PostgresIntegrationSupport {

  @Autowired
  WebAuthnPasskeyService webAuthnPasskeyService;

  @Autowired
  AppUserRepository appUserRepository;

  @Autowired
  WebAuthnChallengeRepository challengeRepository;

  @Test
  void failedAssertionLeavesChallengeConsumed() {
    Map<String, Object> options = webAuthnPasskeyService.beginAuthentication("http://127.0.0.1:8080");
    UUID challengeId = (UUID) options.get("challengeId");

    var badRequest =
        new WebAuthnPasskeyService.AuthenticationVerifyRequest(
            Base64UrlUtil.encodeToString(new byte[] {9, 9, 9}),
            new WebAuthnPasskeyService.AuthenticationResponse(
                Base64UrlUtil.encodeToString(new byte[] {0}),
                Base64UrlUtil.encodeToString("{\"type\":\"webauthn.get\"}".getBytes()),
                Base64UrlUtil.encodeToString(new byte[] {0}),
                List.of()));

    assertThatThrownBy(() -> webAuthnPasskeyService.verifyAuthenticationAssertion(challengeId, badRequest))
        .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);
    assertThat(challengeRepository.consumeAtomic(challengeId, CeremonyType.AUTHENTICATION)).isEmpty();
  }
}