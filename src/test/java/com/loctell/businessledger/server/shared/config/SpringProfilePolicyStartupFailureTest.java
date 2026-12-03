package com.loctell.businessledger.server.shared.config;

import com.loctell.businessledger.server.BusinessLedgerServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import java.nio.charset.StandardCharsets;

import org.springframework.util.StreamUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Uses Spring Boot environment preparation (including registered environment post-processors) so failures occur before
 * the application context — and Flyway — starts.
 */
class SpringProfilePolicyStartupFailureTest {

    private static final String UNREACHABLE_DB = "jdbc:postgresql://profile-policy-startup-blocked.invalid:5432/none";

    @Test
    void springFactoriesRegisterEnvironmentPostProcessor() throws Exception {
        var factories = getClass().getClassLoader().getResourceAsStream("META-INF/spring.factories");
        assertThat(factories).isNotNull();
        String text = StreamUtils.copyToString(factories, StandardCharsets.UTF_8);
        assertThat(text).contains(WebBffRolePasswordEnvironmentPostProcessor.class.getName());
    }

    @Test
    void springBootRejectsMixedProfilesBeforeFlywayWouldRun() {
        assertThatThrownBy(
                        () ->
                                new org.springframework.boot.builder.SpringApplicationBuilder(
                                                BusinessLedgerServerApplication.class)
                                        .web(WebApplicationType.NONE)
                                        .properties(
                                                "spring.datasource.url=" + UNREACHABLE_DB,
                                                "spring.datasource.username=x",
                                                "spring.datasource.password=x")
                                        .run("--spring.profiles.active=metrics,local"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("only active profile")
                .hasMessageNotContaining(WebBffRolePasswordPolicy.LOCAL_DEFAULT)
                .matches(
                        ex ->
                                java.util.Arrays.stream(ex.getStackTrace())
                                        .noneMatch(
                                                frame ->
                                                        frame.getClassName().contains("FlywayInitializer")
                                                                || frame
                                                                        .getClassName()
                                                                        .contains("FlywayMigrationInitializer")));
    }

    @Test
    void springBootRejectsMissingActiveProfilesBeforeFlywayWouldRun() {
        assertThatThrownBy(
                        () ->
                                new org.springframework.boot.builder.SpringApplicationBuilder(
                                                BusinessLedgerServerApplication.class)
                                        .web(WebApplicationType.NONE)
                                        .properties(
                                                "spring.datasource.url=" + UNREACHABLE_DB,
                                                "spring.datasource.username=x",
                                                "spring.datasource.password=x")
                                        .run())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("At least one Spring profile");
    }
}