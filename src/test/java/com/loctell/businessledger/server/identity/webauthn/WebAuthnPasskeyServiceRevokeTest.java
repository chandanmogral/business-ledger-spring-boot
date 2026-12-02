package com.loctell.businessledger.server.identity.webauthn;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.PasskeyCredentialRepository;
import com.loctell.businessledger.server.identity.persistence.WebAuthnChallengeRepository;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.shared.config.SecurityProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class WebAuthnPasskeyServiceRevokeTest {

  @Mock
  SecurityProperties securityProperties;

  @Mock
  WebAuthnChallengeRepository challengeRepository;

  @Mock
  WebAuthnChallengeConsumptionService challengeConsumptionService;

  @Mock
  WebAuthnOriginResolver originResolver;

  @Mock
  PasskeyCredentialRepository passkeyCredentialRepository;

  @Mock
  AppUserRepository appUserRepository;

  @Mock
  SessionTokenService sessionTokenService;

  @Mock
  AuditEventRepository auditEventRepository;

  @Spy
  @InjectMocks
  WebAuthnPasskeyService webAuthnPasskeyService;

  UUID callerId;
  UUID otherUserId;
  UUID passkeyId;
  UUID challengeId;

  @BeforeEach
  void setup() {
    callerId = UUID.randomUUID();
    otherUserId = UUID.randomUUID();
    passkeyId = UUID.randomUUID();
    challengeId = UUID.randomUUID();
  }

  @Test
  void differentUserPasskeyCannotAuthorizeRevoke() {
    doReturn(new VerifiedAuthentication(otherUserId, passkeyId))
        .when(webAuthnPasskeyService)
        .verifyAuthenticationAssertion(any(), any());

    assertThatThrownBy(() -> webAuthnPasskeyService.revokePasskeyForUser(
            callerId, passkeyId, challengeId, dummyAssertion()))
        .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class)
        .hasMessage("Authentication failed");

    verify(sessionTokenService, never()).issueForUser(any());
    verify(passkeyCredentialRepository, never()).revoke(any(), any());
  }

  @Test
  void verifiedCredentialMustMatchTargetPasskey() {
    UUID differentPasskey = UUID.randomUUID();
    doReturn(new VerifiedAuthentication(callerId, differentPasskey))
        .when(webAuthnPasskeyService)
        .verifyAuthenticationAssertion(any(), any());
    var target =
        new com.loctell.businessledger.server.identity.domain.PasskeyCredential(
            passkeyId,
            callerId,
            new byte[] {1},
            new byte[] {2},
            0L,
            "x",
            "internal",
            null,
            null,
            null);
    org.mockito.Mockito.when(passkeyCredentialRepository.findActiveByUserId(callerId))
        .thenReturn(List.of(target, target));

    assertThatThrownBy(() -> webAuthnPasskeyService.revokePasskeyForUser(
            callerId, passkeyId, challengeId, dummyAssertion()))
        .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);

    verify(sessionTokenService, never()).issueForUser(any());
  }

  private static WebAuthnPasskeyService.AuthenticationVerifyRequest dummyAssertion() {
    return new WebAuthnPasskeyService.AuthenticationVerifyRequest(
        "aWQ", new WebAuthnPasskeyService.AuthenticationResponse("YQ", "YQ", "YQ", List.of()));
  }
}