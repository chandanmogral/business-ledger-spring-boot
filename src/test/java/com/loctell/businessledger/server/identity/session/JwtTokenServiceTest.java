package com.loctell.businessledger.server.identity.session;

import com.loctell.businessledger.server.shared.config.SecurityProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenServiceTest {

    private JwtTokenService jwtTokenService;

    @BeforeEach
    void setUp() {
        SecurityProperties properties = new SecurityProperties(
                new SecurityProperties.WebAuthn("localhost", "test", List.of("http://localhost"), 300, true),
                new SecurityProperties.Jwt(
                        "business-ledger-test",
                        "business-ledger-api",
                        "classpath:jwt-test-key.pem",
                        "test",
                        300),
                new SecurityProperties.Session(3600, 86400),
                new SecurityProperties.RateLimit(1000, 1000),
                new SecurityProperties.Cors(false, List.of()));
        jwtTokenService = new JwtTokenService(properties, new DefaultResourceLoader());
    }

    @Test
    void issuesParsableAccessTokenWithoutRoleClaims() {
        UUID userId = UUID.randomUUID();
        var issued = jwtTokenService.issueAccessToken(userId);
        var parsed = jwtTokenService.parseAndValidate(issued.token());
        assertThat(parsed.userId()).isEqualTo(userId);
        assertThatThrownBy(() -> jwtTokenService.parseAndValidate(issued.token() + "x"))
                .isInstanceOf(InvalidAccessTokenException.class);
    }
}