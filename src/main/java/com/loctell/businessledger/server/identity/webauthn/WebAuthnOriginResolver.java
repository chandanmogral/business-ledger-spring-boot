package com.loctell.businessledger.server.identity.webauthn;

import com.loctell.businessledger.server.shared.config.SecurityProperties;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;

@Component
public class WebAuthnOriginResolver {

    private final SecurityProperties securityProperties;
    private final Environment environment;

    public WebAuthnOriginResolver(SecurityProperties securityProperties, Environment environment) {
        this.securityProperties = securityProperties;
        this.environment = environment;
    }

    /**
     * Resolves the browser {@code Origin} header against the configured exact allowlist.
     */
    public String resolveBrowserOrigin(String originHeader) {
        if (originHeader == null || originHeader.isBlank()) {
            throw new WebAuthnPasskeyService.WebAuthnException("Authentication failed");
        }
        String normalized = originHeader.trim();
        List<String> allowed = securityProperties.webauthn().allowedOrigins();
        if (allowed.stream().noneMatch(o -> o.equals(normalized))) {
            throw new WebAuthnPasskeyService.WebAuthnException("Authentication failed");
        }
        validateOriginPolicy(normalized);
        return normalized;
    }

    private void validateOriginPolicy(String origin) {
        if (origin.contains("*")) {
            throw new WebAuthnPasskeyService.WebAuthnException("Authentication failed");
        }
        URI uri = URI.create(origin);
        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new WebAuthnPasskeyService.WebAuthnException("Authentication failed");
        }
        if (environment.matchesProfiles("local", "test")) {
            if ("http".equalsIgnoreCase(scheme)
                    && ("localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost()))) {
                return;
            }
        }
        if (!"https".equalsIgnoreCase(scheme)) {
            throw new WebAuthnPasskeyService.WebAuthnException("Authentication failed");
        }
    }
}