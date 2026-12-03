package com.loctell.businessledger.server.shared.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

@Validated
@ConfigurationProperties(prefix = "business-ledger.security")
public record SecurityProperties(
        WebAuthn webauthn,
        Jwt jwt,
        Session session,
        RateLimit rateLimit,
        Cors cors) {

    public record WebAuthn(
            @NotBlank String rpId,
            @NotBlank String rpName,
            @NotEmpty List<@NotBlank String> allowedOrigins,
            @Positive long challengeTtlSeconds,
            boolean userVerificationRequiredForAdmin) {}

    public record Jwt(
            @NotBlank String issuer,
            @NotBlank String audience,
            @NotBlank String signingKeyLocation,
            @NotBlank String signingKeyId,
            @Positive long accessTokenTtlSeconds) {}

    public record Session(
            @Positive long refreshTokenTtlSeconds, @Positive long refreshFamilyAbsoluteTtlSeconds) {}

    public record RateLimit(
            @Positive int authMaxRequestsPerMinute,
            @Positive int authMaxRequestsPerMinutePerIp) {}

    public record Cors(boolean enabled, List<@NotBlank String> allowedOrigins) {}

    public Duration challengeTtl() {
        return Duration.ofSeconds(webauthn.challengeTtlSeconds());
    }

    public Duration accessTokenTtl() {
        return Duration.ofSeconds(jwt.accessTokenTtlSeconds());
    }

    public Duration refreshTokenTtl() {
        return Duration.ofSeconds(session.refreshTokenTtlSeconds());
    }

    public Duration refreshFamilyAbsoluteTtl() {
        return Duration.ofSeconds(session.refreshFamilyAbsoluteTtlSeconds());
    }
}