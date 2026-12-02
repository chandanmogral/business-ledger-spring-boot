package com.loctell.businessledger.server.shared.config;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliveryKeyRing;
import org.springframework.util.StringUtils;

import java.util.Arrays;

/**
 * Fail-closed checks for deployable profiles. Excluded from {@code local} (dev defaults) and
 * {@code test} (isolated Testcontainers configuration with classpath test keys).
 */
@Component
@Profile("!local & !test")
public class ProductionSecurityValidator {

    private final SecurityProperties securityProperties;
    private final LocalOnlyBootstrapProperties bootstrapProperties;
    private final InvitationProperties invitationProperties;
    private final Environment environment;

    public ProductionSecurityValidator(
            SecurityProperties securityProperties,
            LocalOnlyBootstrapProperties bootstrapProperties,
            InvitationProperties invitationProperties,
            Environment environment) {
        this.securityProperties = securityProperties;
        this.bootstrapProperties = bootstrapProperties;
        this.invitationProperties = invitationProperties;
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void validate() {
        if (bootstrapProperties.enabled()) {
            throw new IllegalStateException(
                    "LOCAL_ONLY bootstrap must not be enabled outside the local profile");
        }
        String enrollmentToken = environment.getProperty("LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN", "");
        if (enrollmentToken != null && !enrollmentToken.isBlank()) {
            throw new IllegalStateException(
                    "LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN must not be set outside the local profile");
        }
        if (environment.matchesProfiles("local")) {
            return;
        }
        if ("localhost".equalsIgnoreCase(securityProperties.webauthn().rpId())) {
            throw new IllegalStateException("WEBAUTHN_RP_ID cannot be localhost outside local profile");
        }
        if (securityProperties.webauthn().allowedOrigins().stream()
                .anyMatch(origin -> origin.contains("*") || origin.contains("localhost"))) {
            throw new IllegalStateException(
                    "WEBAUTHN_ALLOWED_ORIGINS must list exact production origins only");
        }
        String keyLoc = securityProperties.jwt().signingKeyLocation();
        if (keyLoc.startsWith("classpath:local/") || keyLoc.contains(".local/")) {
            throw new IllegalStateException("Local JWT signing key cannot be used in production");
        }
        if (securityProperties.cors().enabled()
                && securityProperties.cors().allowedOrigins().stream().anyMatch(o -> o.contains("*"))) {
            throw new IllegalStateException("CORS allowed origins cannot contain wildcards");
        }
        var profiles = Arrays.asList(environment.getActiveProfiles());
        if (profiles.isEmpty()) {
            throw new IllegalStateException(
                    "Active Spring profile required with secure WEBAUTHN/JWT configuration");
        }
        InvitationDeliveryKeyRing.strictFromProperties(invitationProperties);
        if (!StringUtils.hasText(invitationProperties.delivery().acceptBaseUrl())) {
            throw new IllegalStateException("INVITATION_ACCEPT_BASE_URL must be set for invitation links");
        }
    }
}