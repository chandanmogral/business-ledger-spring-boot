package com.loctell.businessledger.server.identity.webauthn;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.PasskeyCredentialRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.data.attestation.authenticator.EC2COSEKey;
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier;
import com.webauthn4j.util.Base64UrlUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Phase 3A: a full passkey assertion whose client data origin is the configured Android app origin
 * verifies; any other app origin, or a mix of browser and app origins, fails.
 */
@Tag("integration")
@SpringBootTest(
        properties = {
            "business-ledger.passkey-apps.android.package-name=com.loctell.businessledger",
            "business-ledger.passkey-apps.android.signing-cert-sha256=" + PasskeyAppOriginsTest.FINGERPRINT
        })
@ActiveProfiles("test")
class AndroidPasskeyOriginIntegrationTest extends PostgresIntegrationSupport {

    static final String RP_ID = "business-ledger-test";
    static final String BROWSER_ORIGIN = "http://127.0.0.1:8080";

    @Autowired WebAuthnPasskeyService webAuthnPasskeyService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired PasskeyCredentialRepository passkeyCredentialRepository;

    KeyPair keyPair;
    byte[] credentialId;
    UUID userId;

    @BeforeEach
    void seed() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        keyPair = generator.generateKeyPair();
        credentialId = new byte[16];
        new SecureRandom().nextBytes(credentialId);
        String run = UUID.randomUUID().toString().substring(0, 8);
        userId = appUserRepository.insert("ap-" + run + "@example.com", "App user", UserStatus.ACTIVE).id();
        byte[] cose =
                new ObjectConverter()
                        .getCborConverter()
                        .writeValueAsBytes(
                                EC2COSEKey.create((ECPublicKey) keyPair.getPublic(), COSEAlgorithmIdentifier.ES256));
        passkeyCredentialRepository.insert(userId, credentialId, cose, 0, "Phone", "internal");
    }

    @Test
    void assertionFromConfiguredAndroidAppVerifies() throws Exception {
        Map<String, Object> options = webAuthnPasskeyService.beginAuthentication(PasskeyAppOriginsTest.ORIGIN);
        var verified =
                webAuthnPasskeyService.verifyAuthenticationAssertion(
                        (UUID) options.get("challengeId"), assertion(options, PasskeyAppOriginsTest.ORIGIN, 1));
        assertThat(verified.userId()).isEqualTo(userId);
    }

    @Test
    void assertionFromAnotherAppSignatureIsRejected() throws Exception {
        String other = "android:apk-key-hash:" + PasskeyAppOrigins.toApkKeyHash(PasskeyAppOriginsTest.OTHER_FINGERPRINT);
        assertThatThrownBy(() -> webAuthnPasskeyService.beginAuthentication(other))
                .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);
        Map<String, Object> options = webAuthnPasskeyService.beginAuthentication(PasskeyAppOriginsTest.ORIGIN);
        var forged = assertion(options, other, 1);
        assertThatThrownBy(() ->
                        webAuthnPasskeyService.verifyAuthenticationAssertion((UUID) options.get("challengeId"), forged))
                .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);
    }

    @Test
    void browserChallengeDoesNotAcceptAppOriginAndViceVersa() throws Exception {
        Map<String, Object> browser = webAuthnPasskeyService.beginAuthentication(BROWSER_ORIGIN);
        var appAssertion = assertion(browser, PasskeyAppOriginsTest.ORIGIN, 1);
        assertThatThrownBy(() ->
                        webAuthnPasskeyService.verifyAuthenticationAssertion((UUID) browser.get("challengeId"), appAssertion))
                .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);
        Map<String, Object> app = webAuthnPasskeyService.beginAuthentication(PasskeyAppOriginsTest.ORIGIN);
        var browserAssertion = assertion(app, BROWSER_ORIGIN, 2);
        assertThatThrownBy(() ->
                        webAuthnPasskeyService.verifyAuthenticationAssertion((UUID) app.get("challengeId"), browserAssertion))
                .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);
        // The browser path still works on its own.
        Map<String, Object> again = webAuthnPasskeyService.beginAuthentication(BROWSER_ORIGIN);
        var ok = webAuthnPasskeyService.verifyAuthenticationAssertion(
                (UUID) again.get("challengeId"), assertion(again, BROWSER_ORIGIN, 3));
        assertThat(ok.userId()).isEqualTo(userId);
    }

    @SuppressWarnings("unchecked")
    private WebAuthnPasskeyService.AuthenticationVerifyRequest assertion(
            Map<String, Object> options, String clientOrigin, int signCount) throws Exception {
        String challenge = (String) ((Map<String, Object>) options.get("publicKey")).get("challenge");
        byte[] clientData =
                ("{\"type\":\"webauthn.get\",\"challenge\":\"" + challenge + "\",\"origin\":\"" + clientOrigin
                                + "\",\"androidPackageName\":\"com.loctell.businessledger\"}")
                        .getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream authData = new ByteArrayOutputStream();
        authData.write(MessageDigest.getInstance("SHA-256").digest(RP_ID.getBytes(StandardCharsets.UTF_8)));
        authData.write(0x05); // user present + user verified
        authData.write(ByteBuffer.allocate(4).putInt(signCount).array());
        byte[] authenticatorData = authData.toByteArray();
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(keyPair.getPrivate());
        signer.update(authenticatorData);
        signer.update(MessageDigest.getInstance("SHA-256").digest(clientData));
        byte[] signature = signer.sign();
        return new WebAuthnPasskeyService.AuthenticationVerifyRequest(
                Base64UrlUtil.encodeToString(credentialId),
                new WebAuthnPasskeyService.AuthenticationResponse(
                        Base64UrlUtil.encodeToString(authenticatorData),
                        Base64UrlUtil.encodeToString(clientData),
                        Base64UrlUtil.encodeToString(signature),
                        List.of("internal")));
    }
}
