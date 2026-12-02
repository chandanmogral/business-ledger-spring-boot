package com.loctell.businessledger.server.identity.webauthn;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.identity.domain.CeremonyType;
import com.loctell.businessledger.server.identity.domain.PasskeyCredential;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.PasskeyCredentialRepository;
import com.loctell.businessledger.server.identity.persistence.WebAuthnChallengeRepository;
import com.loctell.businessledger.server.identity.persistence.WebAuthnChallengeRow;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.shared.config.SecurityProperties;
import com.webauthn4j.WebAuthnManager;
import com.webauthn4j.authenticator.AuthenticatorImpl;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.data.AuthenticationData;
import com.webauthn4j.data.AuthenticationParameters;
import com.webauthn4j.data.AuthenticationRequest;
import com.webauthn4j.data.PublicKeyCredentialType;
import com.webauthn4j.data.RegistrationData;
import com.webauthn4j.data.RegistrationParameters;
import com.webauthn4j.data.RegistrationRequest;
import com.webauthn4j.data.attestation.AttestationObject;
import com.webauthn4j.data.attestation.authenticator.AAGUID;
import com.webauthn4j.data.attestation.authenticator.AttestedCredentialData;
import com.webauthn4j.data.attestation.authenticator.COSEKey;
import com.webauthn4j.data.client.Origin;
import com.webauthn4j.data.client.challenge.DefaultChallenge;
import com.webauthn4j.server.ServerProperty;
import com.webauthn4j.util.Base64UrlUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class WebAuthnPasskeyService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final WebAuthnManager webAuthnManager = WebAuthnManager.createNonStrictWebAuthnManager();
    private final ObjectConverter objectConverter = new ObjectConverter();
    private final SecurityProperties securityProperties;
    private final WebAuthnChallengeRepository challengeRepository;
    private final WebAuthnChallengeConsumptionService challengeConsumptionService;
    private final WebAuthnOriginResolver originResolver;
    private final PasskeyCredentialRepository passkeyCredentialRepository;
    private final AppUserRepository appUserRepository;
    private final SessionTokenService sessionTokenService;
    private final AuditEventRepository auditEventRepository;

    public WebAuthnPasskeyService(
            SecurityProperties securityProperties,
            WebAuthnChallengeRepository challengeRepository,
            WebAuthnChallengeConsumptionService challengeConsumptionService,
            WebAuthnOriginResolver originResolver,
            PasskeyCredentialRepository passkeyCredentialRepository,
            AppUserRepository appUserRepository,
            SessionTokenService sessionTokenService,
            AuditEventRepository auditEventRepository) {
        this.securityProperties = securityProperties;
        this.challengeRepository = challengeRepository;
        this.challengeConsumptionService = challengeConsumptionService;
        this.originResolver = originResolver;
        this.passkeyCredentialRepository = passkeyCredentialRepository;
        this.appUserRepository = appUserRepository;
        this.sessionTokenService = sessionTokenService;
        this.auditEventRepository = auditEventRepository;
    }

    public Map<String, Object> beginAuthentication(String browserOriginHeader) {
        String origin = originResolver.resolveBrowserOrigin(browserOriginHeader);
        byte[] challengeBytes = newChallengeBytes();
        WebAuthnChallengeRow row = challengeRepository.insert(
                challengeBytes,
                CeremonyType.AUTHENTICATION,
                null,
                securityProperties.webauthn().rpId(),
                origin,
                Instant.now().plus(securityProperties.challengeTtl()));
        Map<String, Object> publicKey = new LinkedHashMap<>();
        publicKey.put("challenge", Base64UrlUtil.encodeToString(challengeBytes));
        publicKey.put("timeout", securityProperties.challengeTtl().toMillis());
        publicKey.put("rpId", securityProperties.webauthn().rpId());
        publicKey.put("userVerification", "required");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("challengeId", row.id());
        body.put("publicKey", publicKey);
        return body;
    }

    @Transactional
    public SessionTokenService.SessionTokens finishAuthentication(
            UUID challengeId, AuthenticationVerifyRequest req) {
        VerifiedAuthentication verified = verifyAuthenticationAssertion(challengeId, req);
        var user = appUserRepository
                .findById(verified.userId())
                .orElseThrow(() -> new WebAuthnException("Authentication failed"));
        if (user.status() != UserStatus.ACTIVE) {
            sessionTokenService.revokeAllSessionsForUser(user.id());
            throw new WebAuthnException("Authentication failed");
        }
        auditEventRepository.record(user.id(), null, "PASSKEY_AUTHENTICATION", "app_user", user.id().toString(), null);
        return sessionTokenService.issueForUser(user.id());
    }

    public VerifiedAuthentication verifyAuthenticationAssertion(UUID challengeId, AuthenticationVerifyRequest req) {
        WebAuthnChallengeRow challenge =
                challengeConsumptionService.consumeCommitted(challengeId, CeremonyType.AUTHENTICATION);
        return validateAuthenticationAgainstChallenge(challenge, req);
    }

    public Map<String, Object> beginRegistration(UUID userId, String browserOriginHeader, String label) {
        return beginRegistrationInternal(userId, browserOriginHeader, label);
    }

    public Map<String, Object> beginInvitationRegistration(
            com.loctell.businessledger.server.organizations.invitations.domain.OrganizationInvitation invitation,
            String browserOriginHeader,
            String label) {
        if (!invitation.isUsable()) {
            throw new WebAuthnException("Registration failed");
        }
        String origin = originResolver.resolveBrowserOrigin(browserOriginHeader);
        byte[] challengeBytes = newChallengeBytes();
        WebAuthnChallengeRow row = challengeRepository.insert(
                challengeBytes,
                CeremonyType.INVITATION_REGISTRATION,
                null,
                invitation.id(),
                securityProperties.webauthn().rpId(),
                origin,
                Instant.now().plus(securityProperties.challengeTtl()));
        Map<String, Object> rp =
                Map.of("name", securityProperties.webauthn().rpName(), "id", securityProperties.webauthn().rpId());
        Map<String, Object> userDesc = Map.of(
                "name",
                invitation.inviteeEmail(),
                "id",
                Base64UrlUtil.encodeToString(uuidToBytes(invitation.id())),
                "displayName",
                invitation.inviteeDisplayName());
        Map<String, Object> publicKey = new LinkedHashMap<>();
        publicKey.put("rp", rp);
        publicKey.put("user", userDesc);
        publicKey.put("challenge", Base64UrlUtil.encodeToString(challengeBytes));
        publicKey.put("pubKeyCredParams", List.of(Map.of("type", "public-key", "alg", -7), Map.of("type", "public-key", "alg", -257)));
        publicKey.put("timeout", securityProperties.challengeTtl().toMillis());
        publicKey.put("excludeCredentials", List.of());
        publicKey.put(
                "authenticatorSelection",
                Map.of("residentKey", "required", "userVerification", "required", "requireResidentKey", true));
        publicKey.put("attestation", "none");
        if (label != null && !label.isBlank()) {
            publicKey.put("labelHint", label.trim());
        }
        return Map.of("challengeId", row.id(), "publicKey", publicKey);
    }

    public ValidatedInvitationRegistration validateInvitationRegistrationAttestation(
            WebAuthnChallengeRow challenge, RegistrationVerifyRequest req) {
        if (challenge.ceremonyType() != CeremonyType.INVITATION_REGISTRATION
                || challenge.invitationId() == null) {
            throw new WebAuthnException("Registration failed");
        }
        return new ValidatedInvitationRegistration(
                challenge.invitationId(), parseAndValidateRegistration(challenge, req));
    }

    private RegistrationArtifacts parseAndValidateRegistration(
            WebAuthnChallengeRow challenge, RegistrationVerifyRequest req) {
        try {
            ServerProperty serverProperty = new ServerProperty(
                    new Origin(challenge.origin()),
                    challenge.rpId(),
                    new DefaultChallenge(challenge.challenge()),
                    null);
            byte[] attestationObjectBytes = Base64UrlUtil.decode(req.response().attestationObject());
            byte[] clientDataJSON = Base64UrlUtil.decode(req.response().clientDataJSON());
            RegistrationRequest registrationRequest = new RegistrationRequest(attestationObjectBytes, clientDataJSON);
            RegistrationParameters registrationParameters = new RegistrationParameters(serverProperty, null, false);
            RegistrationData registrationData = webAuthnManager.validate(registrationRequest, registrationParameters);
            AttestationObject attestationObject = registrationData.getAttestationObject();
            AttestedCredentialData attested = attestationObject.getAuthenticatorData().getAttestedCredentialData();
            if (attested == null) {
                throw new WebAuthnException("Registration failed");
            }
            COSEKey cose = attested.getCOSEKey();
            String label = req.label() != null && !req.label().isBlank() ? req.label().trim() : "Passkey";
            String transports = req.response().transports() == null
                    ? null
                    : String.join(",", req.response().transports());
            return new RegistrationArtifacts(
                    attested.getCredentialId(),
                    objectConverter.getCborConverter().writeValueAsBytes(cose),
                    attestationObject.getAuthenticatorData().getSignCount(),
                    label,
                    transports);
        } catch (WebAuthnException e) {
            throw e;
        } catch (Exception e) {
            throw new WebAuthnException("Registration failed");
        }
    }

    public record ValidatedInvitationRegistration(UUID invitationId, RegistrationArtifacts artifacts) {}

    public record RegistrationArtifacts(
            byte[] credentialId, byte[] publicKeyCose, long signatureCount, String label, String transports) {}

    @Transactional
    public void finishRegistration(UUID userId, UUID challengeId, RegistrationVerifyRequest req) {
        challengeConsumptionService.consumeCommitted(challengeId, CeremonyType.REGISTRATION);
        WebAuthnChallengeRow challenge = challengeRepository
                .findById(challengeId)
                .orElseThrow(() -> new WebAuthnException("Registration failed"));
        if (challenge.ceremonyType() != CeremonyType.REGISTRATION
                || challenge.userId() == null
                || !challenge.userId().equals(userId)) {
            throw new WebAuthnException("Registration failed");
        }
        storeRegistrationCredential(userId, challenge, req);
        auditEventRepository.record(userId, null, "PASSKEY_REGISTERED", "app_user", userId.toString(), null);
    }

    @Transactional
    public void revokePasskeyForUser(
            UUID callerUserId, UUID passkeyDbId, UUID challengeId, AuthenticationVerifyRequest req) {
        VerifiedAuthentication verified = verifyAuthenticationAssertion(challengeId, req);
        if (!verified.userId().equals(callerUserId)) {
            throw new WebAuthnException("Authentication failed");
        }
        PasskeyCredential target = passkeyCredentialRepository
                .findActiveByUserId(callerUserId).stream()
                .filter(c -> c.id().equals(passkeyDbId))
                .findFirst()
                .orElseThrow(() -> new WebAuthnException("Authentication failed"));
        if (!target.id().equals(verified.passkeyDbId())) {
            throw new WebAuthnException("Authentication failed");
        }
        if (passkeyCredentialRepository.countActiveByUserId(callerUserId) <= 1) {
            throw new WebAuthnException("Cannot remove last passkey");
        }
        passkeyCredentialRepository.revoke(passkeyDbId, callerUserId);
        auditEventRepository.record(
                callerUserId, null, "PASSKEY_REVOKED", "passkey_credential", passkeyDbId.toString(), null);
    }

    private VerifiedAuthentication validateAuthenticationAgainstChallenge(
            WebAuthnChallengeRow challenge, AuthenticationVerifyRequest req) {
        try {
            byte[] credentialId = Base64UrlUtil.decode(req.id());
            PasskeyCredential passkey = passkeyCredentialRepository
                    .findActiveByCredentialId(credentialId)
                    .orElseThrow(() -> new WebAuthnException("Authentication failed"));
            var user = appUserRepository
                    .findById(passkey.userId())
                    .orElseThrow(() -> new WebAuthnException("Authentication failed"));
            if (user.status() != UserStatus.ACTIVE) {
                throw new WebAuthnException("Authentication failed");
            }
            ServerProperty serverProperty = new ServerProperty(
                    new Origin(challenge.origin()),
                    challenge.rpId(),
                    new DefaultChallenge(challenge.challenge()),
                    null);
            byte[] authenticatorData = Base64UrlUtil.decode(req.response().authenticatorData());
            byte[] clientDataJSON = Base64UrlUtil.decode(req.response().clientDataJSON());
            byte[] signature = Base64UrlUtil.decode(req.response().signature());
            AuthenticationRequest authenticationRequest = new AuthenticationRequest(
                    credentialId, null, authenticatorData, clientDataJSON, null, signature);
            AttestedCredentialData attestedCredentialData = parseAttestedCredentialData(passkey);
            var authenticator = new AuthenticatorImpl(attestedCredentialData, null, passkey.signatureCount());
            AuthenticationParameters authenticationParameters =
                    new AuthenticationParameters(serverProperty, authenticator, null, true);
            AuthenticationData authenticationData =
                    webAuthnManager.validate(authenticationRequest, authenticationParameters);
            Instant usedAt = Instant.now();
            passkeyCredentialRepository.updateSignatureCount(
                    passkey.id(), authenticationData.getAuthenticatorData().getSignCount(), usedAt);
            return new VerifiedAuthentication(user.id(), passkey.id());
        } catch (WebAuthnException e) {
            throw e;
        } catch (Exception e) {
            throw new WebAuthnException("Authentication failed");
        }
    }

    private Map<String, Object> beginRegistrationInternal(UUID userId, String browserOriginHeader, String label) {
        var user = appUserRepository.findById(userId).orElseThrow(() -> new WebAuthnException("Registration failed"));
        if (user.status() != UserStatus.ACTIVE) {
            throw new WebAuthnException("Registration failed");
        }
        String origin = originResolver.resolveBrowserOrigin(browserOriginHeader);
        byte[] challengeBytes = newChallengeBytes();
        WebAuthnChallengeRow row = challengeRepository.insert(
                challengeBytes,
                CeremonyType.REGISTRATION,
                userId,
                securityProperties.webauthn().rpId(),
                origin,
                Instant.now().plus(securityProperties.challengeTtl()));
        Map<String, Object> rp =
                Map.of("name", securityProperties.webauthn().rpName(), "id", securityProperties.webauthn().rpId());
        Map<String, Object> userDesc = Map.of(
                "name", user.loginEmail(),
                "id", Base64UrlUtil.encodeToString(uuidToBytes(user.id())),
                "displayName", user.displayName());
        Map<String, Object> publicKey = new LinkedHashMap<>();
        publicKey.put("rp", rp);
        publicKey.put("user", userDesc);
        publicKey.put("challenge", Base64UrlUtil.encodeToString(challengeBytes));
        publicKey.put("pubKeyCredParams", List.of(Map.of("type", "public-key", "alg", -7), Map.of("type", "public-key", "alg", -257)));
        publicKey.put("timeout", securityProperties.challengeTtl().toMillis());
        publicKey.put(
                "excludeCredentials",
                passkeyCredentialRepository.findActiveByUserId(userId).stream()
                        .map(this::toAllowCredentialDescriptor)
                        .toList());
        publicKey.put(
                "authenticatorSelection",
                Map.of("residentKey", "required", "userVerification", "required", "requireResidentKey", true));
        publicKey.put("attestation", "none");
        if (label != null && !label.isBlank()) {
            publicKey.put("labelHint", label.trim());
        }
        return Map.of("challengeId", row.id(), "publicKey", publicKey);
    }

    private void storeRegistrationCredential(UUID userId, WebAuthnChallengeRow challenge, RegistrationVerifyRequest req) {
        RegistrationArtifacts artifacts = parseAndValidateRegistration(challenge, req);
        passkeyCredentialRepository.insert(
                userId,
                artifacts.credentialId(),
                artifacts.publicKeyCose(),
                artifacts.signatureCount(),
                artifacts.label(),
                artifacts.transports());
    }

    private byte[] newChallengeBytes() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return bytes;
    }

    private Map<String, Object> toAllowCredentialDescriptor(PasskeyCredential passkey) {
        return Map.of(
                "type",
                PublicKeyCredentialType.PUBLIC_KEY.getValue(),
                "id",
                Base64UrlUtil.encodeToString(passkey.credentialId()));
    }

    private AttestedCredentialData parseAttestedCredentialData(PasskeyCredential passkey) throws Exception {
        COSEKey coseKey = objectConverter.getCborConverter().readValue(passkey.publicKeyCose(), COSEKey.class);
        return new AttestedCredentialData(AAGUID.ZERO, passkey.credentialId(), coseKey);
    }

    public record AuthenticationVerifyRequest(String id, AuthenticationResponse response) {}

    public record AuthenticationResponse(
            String authenticatorData, String clientDataJSON, String signature, List<String> transports) {}

    public record RegistrationVerifyRequest(String id, RegistrationResponse response, String label) {}

    public record RegistrationResponse(String attestationObject, String clientDataJSON, List<String> transports) {}

    private static byte[] uuidToBytes(UUID uuid) {
        ByteBuffer bb = ByteBuffer.allocate(16);
        bb.putLong(uuid.getMostSignificantBits());
        bb.putLong(uuid.getLeastSignificantBits());
        return bb.array();
    }

    public static class WebAuthnException extends RuntimeException {
        public WebAuthnException(String message) {
            super(message);
        }
    }
}