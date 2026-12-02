package com.loctell.businessledger.server.identity.webauthn;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.PasskeyCredentialRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class WebAuthnAuthenticationOptionsIntegrationTest extends PostgresIntegrationSupport {

    @Autowired
    WebAuthnPasskeyService webAuthnPasskeyService;

    @Autowired
    AppUserRepository appUserRepository;

    @Autowired
    PasskeyCredentialRepository passkeyCredentialRepository;

    @Test
    void authenticationOptionsDoNotRevealAccountSpecificCredentials() {
        var known = appUserRepository.insert("known@example.com", "Known", UserStatus.ACTIVE);
        passkeyCredentialRepository.insert(
                known.id(),
                new byte[] {1, 2, 3},
                new byte[] {4, 5, 6},
                0,
                "test",
                "internal");
        Map<String, Object> knownOptions = webAuthnPasskeyService.beginAuthentication("http://127.0.0.1:8080");
        Map<String, Object> unknownOptions = webAuthnPasskeyService.beginAuthentication("http://127.0.0.1:8080");
        @SuppressWarnings("unchecked")
        Map<String, Object> knownPublic = (Map<String, Object>) knownOptions.get("publicKey");
        @SuppressWarnings("unchecked")
        Map<String, Object> unknownPublic = (Map<String, Object>) unknownOptions.get("publicKey");
        assertThat(knownPublic).doesNotContainKey("allowCredentials");
        assertThat(unknownPublic).doesNotContainKey("allowCredentials");
        assertThat(knownPublic.keySet()).isEqualTo(unknownPublic.keySet());
    }
}