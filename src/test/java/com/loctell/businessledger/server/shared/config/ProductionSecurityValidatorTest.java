package com.loctell.businessledger.server.shared.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionSecurityValidatorTest {

  private static SecurityProperties productionProps(List<String> origins) {
    return new SecurityProperties(
        new SecurityProperties.WebAuthn("login.example.com", "Business Ledger", origins, 300, true),
        new SecurityProperties.Jwt("iss", "aud", "file:/secure/jwt.pem", "kid1", 900),
        new SecurityProperties.Session(2_592_000, 86_400),
        new SecurityProperties.RateLimit(60, 30),
        new SecurityProperties.Cors(false, List.of()));
  }

  private static String productionAesBase64() {
    byte[] key = new byte[32];
    for (int i = 0; i < 32; i++) {
      key[i] = (byte) (i + 3);
    }
    return Base64.getEncoder().encodeToString(key);
  }

  private static InvitationProperties productionInvitationProps() {
    String material = productionAesBase64();
    return new InvitationProperties(
        168,
        new InvitationProperties.Delivery(
            "https://login.example.com/invite",
            material,
            "delivery-v1",
            "delivery-v1",
            Map.of("delivery-v1", material),
            300,
            true));
  }

  @Test
  void rejectsDefaultBffDbPasswordOnProductionProfile() {
    var bootstrap =
        new LocalOnlyBootstrapProperties(false, "", "", "", "");
    var env = new MockEnvironment();
    env.setActiveProfiles("production");
    var validator =
        new ProductionSecurityValidator(
            productionProps(List.of("https://login.example.com")),
            bootstrap,
            productionInvitationProps(),
            env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("WEB_BFF_DB_PASSWORD");
  }

  @Test
  void allowsExactHttpsProductionOrigins() {
    var bootstrap =
        new LocalOnlyBootstrapProperties(false, "", "", "", "");
    var env = new MockEnvironment();
    env.setActiveProfiles("production");
    env.setProperty("WEB_BFF_DB_PASSWORD", "K7pQm2xN9vBwR4sL8hJcY3dF6gT1uA0e");
    var validator =
        new ProductionSecurityValidator(
            productionProps(List.of("https://login.example.com")),
            bootstrap,
            productionInvitationProps(),
            env);
    assertThatCode(validator::validate).doesNotThrowAnyException();
  }

  @Test
  void rejectsLocalhostOriginOutsideLocalProfile() {
    var bootstrap =
        new LocalOnlyBootstrapProperties(false, "", "", "", "");
    var env = new MockEnvironment();
    env.setActiveProfiles("production");
    var validator =
        new ProductionSecurityValidator(
            productionProps(List.of("http://localhost:8080")),
            bootstrap,
            productionInvitationProps(),
            env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("WEBAUTHN_ALLOWED_ORIGINS");
  }

  @Test
  void rejectsLocalhostRpIdOutsideLocalProfile() {
    var bootstrap =
        new LocalOnlyBootstrapProperties(false, "", "", "", "");
    var env = new MockEnvironment();
    env.setActiveProfiles("production");
    var validator =
        new ProductionSecurityValidator(
            new SecurityProperties(
                new SecurityProperties.WebAuthn(
                    "localhost", "Business Ledger", List.of("https://login.example.com"), 300, true),
                productionProps(List.of("https://login.example.com")).jwt(),
                productionProps(List.of("https://login.example.com")).session(),
                productionProps(List.of("https://login.example.com")).rateLimit(),
                productionProps(List.of("https://login.example.com")).cors()),
            bootstrap,
            productionInvitationProps(),
            env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("WEBAUTHN_RP_ID");
  }

  @Test
  void rejectsWildcardWebAuthnOrigin() {
    var bootstrap =
        new LocalOnlyBootstrapProperties(false, "", "", "", "");
    var env = new MockEnvironment();
    env.setActiveProfiles("staging");
    var validator =
        new ProductionSecurityValidator(
            productionProps(List.of("https://*.example.com")),
            bootstrap,
            productionInvitationProps(),
            env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("WEBAUTHN_ALLOWED_ORIGINS");
  }

  @Test
  void rejectsLocalJwtKeyPath() {
    var bootstrap =
        new LocalOnlyBootstrapProperties(false, "", "", "", "");
    var env = new MockEnvironment();
    env.setActiveProfiles("production");
    var validator =
        new ProductionSecurityValidator(
            new SecurityProperties(
                productionProps(List.of("https://login.example.com")).webauthn(),
                new SecurityProperties.Jwt(
                    "iss", "aud", "file:.local/jwt-dev-combined.pem", "kid1", 900),
                productionProps(List.of("https://login.example.com")).session(),
                productionProps(List.of("https://login.example.com")).rateLimit(),
                productionProps(List.of("https://login.example.com")).cors()),
            bootstrap,
            productionInvitationProps(),
            env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Local JWT signing key");
  }

  @Test
  void rejectsBootstrapEnabledOutsideLocalProfile() {
    var bootstrap =
        new LocalOnlyBootstrapProperties(true, "a@b.com", "A", "Org", "org");
    var env = new MockEnvironment();
    env.setActiveProfiles("production");
    var validator =
        new ProductionSecurityValidator(
            productionProps(List.of("https://login.example.com")),
            bootstrap,
            productionInvitationProps(),
            env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("LOCAL_ONLY bootstrap");
  }

  @Test
  void rejectsPlatformBootstrapSettingsOutsideLocalProfile() {
    var bootstrap = new LocalOnlyBootstrapProperties(false, "", "", "", "");
    var env = new MockEnvironment();
    env.setActiveProfiles("production");
    env.setProperty("PLATFORM_BOOTSTRAP_ENABLED", "true");
    env.setProperty("PLATFORM_BOOTSTRAP_PASSWORD", "admin123");
    var validator =
        new ProductionSecurityValidator(
            productionProps(List.of("https://login.example.com")),
            bootstrap,
            productionInvitationProps(),
            env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("PLATFORM_BOOTSTRAP");
  }

  @Test
  void rejectsEnrollmentTokenOutsideLocalProfile() {
    var bootstrap =
        new LocalOnlyBootstrapProperties(false, "", "", "", "");
    var env = new MockEnvironment();
    env.setActiveProfiles("production");
    env.setProperty("LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN", "super-secret-token-value-here-32chars");
    var validator =
        new ProductionSecurityValidator(
            productionProps(List.of("https://login.example.com")),
            bootstrap,
            productionInvitationProps(),
            env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN");
  }

  @Test
  void rejectsMissingInvitationDeliveryKey() {
    var bootstrap = new LocalOnlyBootstrapProperties(false, "", "", "", "");
    var env = new MockEnvironment();
    env.setActiveProfiles("production");
    var invitations =
        new InvitationProperties(
            168,
            new InvitationProperties.Delivery(
                "https://login.example.com/invite",
                "",
                "delivery-v1",
                "delivery-v1",
                Map.of(),
                300,
                true));
    var validator =
        new ProductionSecurityValidator(
            productionProps(List.of("https://login.example.com")), bootstrap, invitations, env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("key ring");
  }

  @Test
  void rejectsInsecureProductionDeliveryKey() {
    var bootstrap = new LocalOnlyBootstrapProperties(false, "", "", "", "");
    var env = new MockEnvironment();
    env.setActiveProfiles("production");
    var invitations =
        new InvitationProperties(
            168,
            new InvitationProperties.Delivery(
                "https://login.example.com/invite",
                Base64.getEncoder().encodeToString(new byte[32]),
                "production-delivery-v1",
                "production-delivery-v1",
                Map.of(
                    "production-delivery-v1", Base64.getEncoder().encodeToString(new byte[32])),
                300,
                true));
    var validator =
        new ProductionSecurityValidator(
            productionProps(List.of("https://login.example.com")), bootstrap, invitations, env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("test-only");
  }
}