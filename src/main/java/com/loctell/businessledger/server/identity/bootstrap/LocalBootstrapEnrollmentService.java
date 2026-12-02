package com.loctell.businessledger.server.identity.bootstrap;

import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.PasskeyCredentialRepository;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import com.loctell.businessledger.server.shared.config.LocalOnlyBootstrapProperties;
import com.loctell.businessledger.server.shared.security.TokenHashing;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

@Service
@Profile("local")
public class LocalBootstrapEnrollmentService {

    private final LocalOnlyBootstrapProperties bootstrapProperties;
    private final LocalBootstrapEnrollmentRepository enrollmentRepository;
    private final AppUserRepository appUserRepository;
    private final PasskeyCredentialRepository passkeyCredentialRepository;

    public LocalBootstrapEnrollmentService(
            LocalOnlyBootstrapProperties bootstrapProperties,
            LocalBootstrapEnrollmentRepository enrollmentRepository,
            AppUserRepository appUserRepository,
            PasskeyCredentialRepository passkeyCredentialRepository) {
        this.bootstrapProperties = bootstrapProperties;
        this.enrollmentRepository = enrollmentRepository;
        this.appUserRepository = appUserRepository;
        this.passkeyCredentialRepository = passkeyCredentialRepository;
    }

    public UUID resolveBootstrapUserId(String rawEnrollmentToken) {
        validateToken(rawEnrollmentToken);
        String email = bootstrapProperties.userEmail();
        return appUserRepository
                .findByLoginEmailNormalized(email)
                .orElseThrow(() -> new WebAuthnPasskeyService.WebAuthnException("Registration failed"))
                .id();
    }

    public void assertEligibleForBootstrapRegistration(UUID userId, String rawEnrollmentToken) {
        validateToken(rawEnrollmentToken);
        if (!userId.equals(resolveBootstrapUserId(rawEnrollmentToken))) {
            throw new WebAuthnPasskeyService.WebAuthnException("Registration failed");
        }
        if (passkeyCredentialRepository.countActiveByUserId(userId) > 0) {
            throw new WebAuthnPasskeyService.WebAuthnException("Registration failed");
        }
        byte[] hash = TokenHashing.hashToken(rawEnrollmentToken.trim());
        enrollmentRepository
                .findActiveByUserId(userId)
                .filter(row -> TokenHashing.constantTimeEquals(row.tokenHash(), hash))
                .orElseThrow(() -> new WebAuthnPasskeyService.WebAuthnException("Registration failed"));
    }

    public void markEnrollmentConsumed(UUID userId, String rawEnrollmentToken) {
        byte[] hash = TokenHashing.hashToken(rawEnrollmentToken.trim());
        if (!enrollmentRepository.consumeIfTokenMatches(userId, hash)) {
            throw new WebAuthnPasskeyService.WebAuthnException("Registration failed");
        }
    }

    public void registerEnrollmentTokenForUser(UUID userId, String rawEnrollmentToken, Instant expiresAt) {
        if (rawEnrollmentToken == null || rawEnrollmentToken.length() < 32) {
            throw new IllegalStateException("LOCAL_ONLY bootstrap enrollment token must be at least 32 characters");
        }
        enrollmentRepository.upsert(userId, TokenHashing.hashToken(rawEnrollmentToken.trim()), expiresAt);
    }

    private void validateToken(String rawEnrollmentToken) {
        if (rawEnrollmentToken == null || rawEnrollmentToken.isBlank()) {
            throw new WebAuthnPasskeyService.WebAuthnException("Registration failed");
        }
    }
}