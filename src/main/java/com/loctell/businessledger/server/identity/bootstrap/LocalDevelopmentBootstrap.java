package com.loctell.businessledger.server.identity.bootstrap;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.shared.config.LocalOnlyBootstrapProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
@Profile("local")
public class LocalDevelopmentBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LocalDevelopmentBootstrap.class);

    private final LocalOnlyBootstrapProperties bootstrapProperties;
    private final LocalBootstrapEnrollmentService enrollmentService;
    private final AppUserRepository appUserRepository;
    private final OrganizationRepository organizationRepository;
    private final OrganizationMembershipRepository membershipRepository;

    @Value("${LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN:}")
    private String enrollmentToken;

    @Value("${LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN_TTL_SECONDS:3600}")
    private long enrollmentTokenTtlSeconds;

    public LocalDevelopmentBootstrap(
            LocalOnlyBootstrapProperties bootstrapProperties,
            LocalBootstrapEnrollmentService enrollmentService,
            AppUserRepository appUserRepository,
            OrganizationRepository organizationRepository,
            OrganizationMembershipRepository membershipRepository) {
        this.bootstrapProperties = bootstrapProperties;
        this.enrollmentService = enrollmentService;
        this.appUserRepository = appUserRepository;
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!bootstrapProperties.enabled()) {
            return;
        }
        String email = bootstrapProperties.userEmail();
        if (email == null || email.isBlank()) {
            throw new IllegalStateException("LOCAL_ONLY bootstrap enabled but user email missing");
        }
        if (enrollmentToken == null || enrollmentToken.isBlank()) {
            throw new IllegalStateException(
                    "LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN required when bootstrap is enabled");
        }
        UUID userId = appUserRepository.findByLoginEmailNormalized(email).map(user -> {
                    log.info("LOCAL_ONLY bootstrap user already exists: {}", email);
                    return user.id();
                })
                .orElseGet(() -> {
                    var user = appUserRepository.insert(
                            email, bootstrapProperties.userDisplayName(), UserStatus.ACTIVE);
                    UUID orgId = organizationRepository.insert(
                            bootstrapProperties.organizationName(),
                            bootstrapProperties.organizationSlug(),
                            OrganizationStatus.ACTIVE);
                    membershipRepository.insert(orgId, user.id(), OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
                    log.warn("LOCAL_ONLY bootstrap created user and organization for {}", email);
                    return user.id();
                });
        enrollmentService.registerEnrollmentTokenForUser(
                userId, enrollmentToken, Instant.now().plusSeconds(enrollmentTokenTtlSeconds));
        log.info("LOCAL_ONLY bootstrap enrollment token registered (hash only). Use local-bootstrap passkey endpoints.");
    }
}