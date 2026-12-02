package com.loctell.businessledger.server.shared.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.Map;

@Validated
@ConfigurationProperties(prefix = "business-ledger.invitations")
public record InvitationProperties(@Positive long defaultTtlHours, Delivery delivery) {

    public Duration defaultTtl() {
        return Duration.ofHours(defaultTtlHours);
    }

    public record Delivery(
            @NotBlank String acceptBaseUrl,
            String encryptionKeyBase64,
            @NotBlank String encryptionKeyId,
            String activeEncryptionKeyId,
            Map<String, String> encryptionKeys,
            @Positive long processingLeaseSeconds,
            boolean autoDispatchAfterCommit) {}
}