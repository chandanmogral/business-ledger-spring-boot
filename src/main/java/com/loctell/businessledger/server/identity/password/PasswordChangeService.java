package com.loctell.businessledger.server.identity.password;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class PasswordChangeService {

    private final CurrentUserProvider currentUserProvider;
    private final PasswordCredentialRepository passwordCredentialRepository;
    private final PasswordHasher passwordHasher;
    private final WebAuthnPasskeyService webAuthnPasskeyService;
    private final AuditEventRepository auditEventRepository;
    private final SessionTokenService sessionTokenService;

    public PasswordChangeService(
            CurrentUserProvider currentUserProvider,
            PasswordCredentialRepository passwordCredentialRepository,
            PasswordHasher passwordHasher,
            WebAuthnPasskeyService webAuthnPasskeyService,
            AuditEventRepository auditEventRepository,
            SessionTokenService sessionTokenService) {
        this.currentUserProvider = currentUserProvider;
        this.passwordCredentialRepository = passwordCredentialRepository;
        this.passwordHasher = passwordHasher;
        this.webAuthnPasskeyService = webAuthnPasskeyService;
        this.auditEventRepository = auditEventRepository;
        this.sessionTokenService = sessionTokenService;
    }

    @Transactional
    public SessionTokenService.SessionTokens changePassword(
            String currentPassword,
            String newPassword,
            UUID passkeyChallengeId,
            WebAuthnPasskeyService.AuthenticationVerifyRequest passkeyAssertion) {
        UUID userId = currentUserProvider.requireUserId();
        var existing = passwordCredentialRepository.findByUserId(userId).orElse(null);
        boolean mustChange = existing != null && existing.mustChange();
        boolean currentMatches =
                existing != null
                        && currentPassword != null
                        && !currentPassword.isBlank()
                        && passwordHasher.matches(currentPassword, existing.passwordHash());
        boolean passkeyMatches = false;
        if (!currentMatches && passkeyChallengeId != null && passkeyAssertion != null) {
            var verified = webAuthnPasskeyService.verifyAuthenticationAssertion(passkeyChallengeId, passkeyAssertion);
            passkeyMatches = userId.equals(verified.userId());
        }
        if (mustChange && !currentMatches) {
            throw new SessionTokenService.SessionException("Authentication failed");
        }
        if (!currentMatches && !passkeyMatches) {
            throw new SessionTokenService.SessionException("Authentication failed");
        }
        try {
            PasswordPolicy.requireReplacementPassword(newPassword);
        } catch (IllegalArgumentException ex) {
            throw LedgerValidationException.badRequest("Password does not meet the policy");
        }
        passwordCredentialRepository.upsert(userId, passwordHasher.hash(newPassword), false);
        auditEventRepository.record(userId, null, "PASSWORD_CHANGED", "app_user", userId.toString(), null);
        sessionTokenService.revokeAllSessionsForUser(userId);
        return sessionTokenService.issueForUser(userId);
    }
}
