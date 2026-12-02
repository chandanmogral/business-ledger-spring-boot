package com.loctell.businessledger.server.shared.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionSecurityValidatorTest {

  private static SecurityProperties productionProps(List<String> origins) {
    return new SecurityProperties(
        new SecurityProperties.WebAuthn("login.example.com", "Business Ledger", origins, 300, true),
        new SecurityProperties.Jwt("iss", "aud", "file:/secure/jwt.pem", "kid1", 900),
        new SecurityProperties.Session(2_592_000),
        new SecurityProperties.RateLimit(60, 30),
        new SecurityProperties.Cors(false, List.of()));
  }

  @Test
  void allowsExactHttpsProductionOrigins() {
    var bootstrap =
        new LocalOnlyBootstrapProperties(false, "", "", "", "");
    var env = new MockEnvironment();
    env.setActiveProfiles("production");
    var validator =
        new ProductionSecurityValidator(
            productionProps(List.of("https://login.example.com")), bootstrap, env);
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
            productionProps(List.of("http://localhost:8080")), bootstrap, env);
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
            productionProps(List.of("https://*.example.com")), bootstrap, env);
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
            productionProps(List.of("https://login.example.com")), bootstrap, env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("LOCAL_ONLY bootstrap");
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
            productionProps(List.of("https://login.example.com")), bootstrap, env);
    assertThatThrownBy(validator::validate)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN");
  }
}