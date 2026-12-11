package com.loctell.businessledger.server.identity.password;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.platform.persistence.PlatformAdminGrantRepository;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class PasswordAuthenticationService {

    private final AppUserRepository appUserRepository;
    private final PasswordCredentialRepository passwordCredentialRepository;
    private final PasswordHasher passwordHasher;
    private final PasswordLoginThrottle throttle;
    private final OrganizationRepository organizationRepository;
    private final OrganizationMembershipRepository membershipRepository;
    private final PlatformAdminGrantRepository platformAdminGrantRepository;
    private final SessionTokenService sessionTokenService;
    private final AuditEventRepository auditEventRepository;
    private final Environment environment;

    public PasswordAuthenticationService(
            AppUserRepository appUserRepository,
            PasswordCredentialRepository passwordCredentialRepository,
            PasswordHasher passwordHasher,
            PasswordLoginThrottle throttle,
            OrganizationRepository organizationRepository,
            OrganizationMembershipRepository membershipRepository,
            PlatformAdminGrantRepository platformAdminGrantRepository,
            SessionTokenService sessionTokenService,
            AuditEventRepository auditEventRepository,
            Environment environment) {
        this.appUserRepository = appUserRepository;
        this.passwordCredentialRepository = passwordCredentialRepository;
        this.passwordHasher = passwordHasher;
        this.throttle = throttle;
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
        this.platformAdminGrantRepository = platformAdminGrantRepository;
        this.sessionTokenService = sessionTokenService;
        this.auditEventRepository = auditEventRepository;
        this.environment = environment;
    }

    public PasswordLoginResult authenticate(String identifier, String organizationSlug, String password) {
        if (identifier == null || identifier.isBlank() || organizationSlug == null || organizationSlug.isBlank() || password == null) {
            throw new SessionTokenService.SessionException("Authentication failed");
        }
        byte[] subject = throttle.subjectHash(identifier, organizationSlug);
        if (throttle.isLocked(subject)) {
            throw new PasswordLoginLockedException();
        }
        if (PasswordPolicy.rejectsDefaultCredential(environment.getActiveProfiles(), password)) {
            passwordHasher.matchDummy(password);
            throttle.recordFailure(subject);
            throw new SessionTokenService.SessionException("Authentication failed");
        }
        boolean platformRealm = PasswordPolicy.isPlatformRealm(organizationSlug);
        var user = (platformRealm
                        ? appUserRepository.findPlatformLoginUser(identifier)
                        : appUserRepository.findTenantLoginUser(identifier, organizationSlug))
                .orElse(null);
        var credential = user == null ? null : passwordCredentialRepository.findByUserId(user.id()).orElse(null);
        if (user == null || credential == null || user.status() != UserStatus.ACTIVE) {
            passwordHasher.matchDummy(password);
            throttle.recordFailure(subject);
            throw new SessionTokenService.SessionException("Authentication failed");
        }
        if (!passwordHasher.matches(password, credential.passwordHash())) {
            throttle.recordFailure(subject);
            throw new SessionTokenService.SessionException("Authentication failed");
        }
        if (platformRealm) {
            if (!platformAdminGrantRepository.isActivePlatformAdmin(user.id())) {
                throttle.recordFailure(subject);
                throw new SessionTokenService.SessionException("Authentication failed");
            }
        } else if (!tenantMembershipMatches(organizationSlug, user.id())) {
            throttle.recordFailure(subject);
            throw new SessionTokenService.SessionException("Authentication failed");
        }
        throttle.clear(subject);
        var tokens = sessionTokenService.issueForUser(user.id());
        auditEventRepository.record(
                user.id(),
                null,
                platformRealm ? "PLATFORM_PASSWORD_AUTHENTICATION" : "PASSWORD_AUTHENTICATION",
                "app_user",
                user.id().toString(),
                null);
        return new PasswordLoginResult(tokens, credential.mustChange(), platformRealm ? "platform" : "tenant");
    }

    private boolean tenantMembershipMatches(String organizationSlug, UUID userId) {
        var organization = organizationRepository.findBySlug(organizationSlug).orElse(null);
        if (organization == null
                || organization.systemReserved()
                || organization.status() != OrganizationStatus.ACTIVE) {
            return false;
        }
        return membershipRepository.findActiveMembership(organization.id(), userId).isPresent();
    }

    public record PasswordLoginResult(
            SessionTokenService.SessionTokens tokens, boolean passwordChangeRequired, String realm) {}
}
