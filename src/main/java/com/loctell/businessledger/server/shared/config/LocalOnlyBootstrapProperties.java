package com.loctell.businessledger.server.shared.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "business-ledger.local-only.bootstrap")
public record LocalOnlyBootstrapProperties(
        boolean enabled,
        String userEmail,
        String userDisplayName,
        String organizationName,
        String organizationSlug) {}