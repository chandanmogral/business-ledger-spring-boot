package com.loctell.businessledger.server.identity.webauthn;

import com.loctell.businessledger.server.shared.config.PasskeyAppProperties;
import com.loctell.businessledger.server.shared.config.SecurityProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebAuthnOriginResolverTest {

    @Test
    void resolvesConfiguredExactOrigin() {
        var resolver = resolverForOrigins("local", List.of("http://127.0.0.1:8080", "http://localhost:8080"));
        assertThat(resolver.resolveBrowserOrigin("http://localhost:8080")).isEqualTo("http://localhost:8080");
        assertThat(resolver.resolveBrowserOrigin("http://127.0.0.1:8080")).isEqualTo("http://127.0.0.1:8080");
    }

    @Test
    void rejectsUnknownOrigin() {
        var resolver = resolverForOrigins("local", List.of("http://localhost"));
        assertThatThrownBy(() -> resolver.resolveBrowserOrigin("http://evil.example"))
                .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);
    }

    private static WebAuthnOriginResolver resolverForOrigins(String profile, List<String> origins) {
        var env = new MockEnvironment().withProperty("spring.profiles.active", profile);
        SecurityProperties props = new SecurityProperties(
                new SecurityProperties.WebAuthn("localhost", "test", origins, 300, true),
                new SecurityProperties.Jwt("iss", "aud", "classpath:jwt-test-key.pem", "kid", 300),
                new SecurityProperties.Session(3600, 86400),
                new SecurityProperties.RateLimit(60, 30),
                new SecurityProperties.Cors(false, List.of()));
        return new WebAuthnOriginResolver(
                props, env, new PasskeyAppOrigins(new PasskeyAppProperties(null, null), props));
    }
}