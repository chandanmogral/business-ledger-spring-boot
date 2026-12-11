package com.loctell.businessledger.server.identity.bootstrap;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.password.PasswordCredentialRepository;
import com.loctell.businessledger.server.identity.password.PasswordHasher;
import com.loctell.businessledger.server.identity.password.PasswordPolicy;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.platform.persistence.PlatformAdminGrantRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Local-profile only. Creates the Loctell control-plane account with the initial password
 * {@code admin123}, a password hash, and a platform-admin grant. It does not create tenant membership.
 */
@Component
@Profile("local")
public class LocalPlatformBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LocalPlatformBootstrap.class);

    private final boolean enabled;
    private final String username;
    private final String password;
    private final String email;
    private final String displayName;
    private final AppUserRepository appUserRepository;
    private final PasswordCredentialRepository passwordCredentialRepository;
    private final PasswordHasher passwordHasher;
    private final PlatformAdminGrantRepository platformAdminGrantRepository;
    private final OrganizationRepository organizationRepository;

    public LocalPlatformBootstrap(
            @Value("${PLATFORM_BOOTSTRAP_ENABLED:false}") boolean enabled,
            @Value("${PLATFORM_BOOTSTRAP_USERNAME:admin}") String username,
            @Value("${PLATFORM_BOOTSTRAP_PASSWORD:}") String password,
            @Value("${PLATFORM_BOOTSTRAP_EMAIL:platform-admin@loctell.invalid}") String email,
            @Value("${PLATFORM_BOOTSTRAP_DISPLAY_NAME:Loctell Platform Admin}") String displayName,
            AppUserRepository appUserRepository,
            PasswordCredentialRepository passwordCredentialRepository,
            PasswordHasher passwordHasher,
            PlatformAdminGrantRepository platformAdminGrantRepository,
            OrganizationRepository organizationRepository) {
        this.enabled = enabled;
        this.username = username;
        this.password = password;
        this.email = email;
        this.displayName = displayName;
        this.appUserRepository = appUserRepository;
        this.passwordCredentialRepository = passwordCredentialRepository;
        this.passwordHasher = passwordHasher;
        this.platformAdminGrantRepository = platformAdminGrantRepository;
        this.organizationRepository = organizationRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        if (!PasswordPolicy.LOCAL_BOOTSTRAP_PASSWORD.equals(password)) {
            throw new IllegalStateException(
                    "Local platform bootstrap initial password must be admin123 and is changed at first login");
        }
        if (organizationRepository.findBySlug(PasswordPolicy.PLATFORM_REALM).isEmpty()) {
            organizationRepository.insertReserved("Loctell", PasswordPolicy.PLATFORM_REALM);
        }
        var existing = appUserRepository
                .findPlatformLoginUser(username)
                .or(() -> appUserRepository.findByLoginEmailNormalized(email.trim().toLowerCase()));
        var user =
                existing.orElseGet(
                        () -> appUserRepository.insert(email, displayName, UserStatus.ACTIVE));
        appUserRepository.setLoginUsername(user.id(), username);
        if (passwordCredentialRepository.findByUserId(user.id()).isEmpty()) {
            passwordCredentialRepository.upsert(user.id(), passwordHasher.hash(password), true);
            log.info("Local platform bootstrap stored a password hash and required a change at first login");
        }
        platformAdminGrantRepository.grant(user.id());
        log.info("Local platform bootstrap ensured a platform-admin grant without tenant membership");
    }
}
