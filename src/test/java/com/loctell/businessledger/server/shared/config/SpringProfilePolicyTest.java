package com.loctell.businessledger.server.shared.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpringProfilePolicyTest {

    @Test
    void localOnlyAllowsLocalMode() {
        assertThat(SpringProfilePolicy.resolveMode(new String[] {"local"}))
                .isEqualTo(SpringProfilePolicy.Mode.LOCAL_ONLY);
    }

    @Test
    void testOnlyAllowsTestMode() {
        assertThat(SpringProfilePolicy.resolveMode(new String[] {"test"}))
                .isEqualTo(SpringProfilePolicy.Mode.TEST_ONLY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"production", "staging", "qa", "custom-metrics"})
    void deploymentProfilesWithoutLocalOrTest(String profile) {
        assertThat(SpringProfilePolicy.resolveMode(new String[] {profile}))
                .isEqualTo(SpringProfilePolicy.Mode.DEPLOYMENT);
    }

    @Test
    void multipleDeploymentProfilesWithoutLocalOrTest() {
        assertThat(SpringProfilePolicy.resolveMode(new String[] {"production", "metrics"}))
                .isEqualTo(SpringProfilePolicy.Mode.DEPLOYMENT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"production,local", "staging,test", "qa,local", "metrics,local", "uat2,test"})
    void rejectsMixedDevProfiles(String profilesCsv) {
        String[] active = profilesCsv.split(",");
        assertThatThrownBy(() -> SpringProfilePolicy.resolveMode(active))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("only active profile");
    }

    @Test
    void rejectsLocalWithTest() {
        assertThatThrownBy(() -> SpringProfilePolicy.resolveMode(new String[] {"local", "test"}))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("only active profile");
    }

    @Test
    void rejectsEmptyActiveProfiles() {
        assertThatThrownBy(() -> SpringProfilePolicy.resolveMode(new String[] {}))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("At least one Spring profile");
    }

    @Test
    void rejectsNullActiveProfiles() {
        assertThatThrownBy(() -> SpringProfilePolicy.resolveMode(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("At least one Spring profile");
    }

    @Test
    void rejectsImplicitDefaultProfileOnly() {
        assertThatThrownBy(() -> SpringProfilePolicy.resolveMode(new String[] {"default"}))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("At least one Spring profile");
    }

    @Test
    void rejectsOnlyBlankProfileNames() {
        assertThatThrownBy(() -> SpringProfilePolicy.resolveMode(new String[] {"  ", ""}))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("At least one Spring profile");
    }

    @Test
    void mixedProfileExceptionsNeverContainPasswordMaterial() {
        assertThatThrownBy(() -> SpringProfilePolicy.resolveMode(new String[] {"qa", "local"}))
                .satisfies(
                        ex -> {
                            String message = ex.getMessage();
                            assertThat(message).doesNotContain(WebBffRolePasswordPolicy.LOCAL_DEFAULT);
                            assertThat(message).doesNotContain(WebBffRolePasswordPolicy.TEST_DEFAULT);
                        });

        assertThatThrownBy(
                        () ->
                                WebBffRolePasswordPolicy.resolveForProfileMode(
                                        SpringProfilePolicy.Mode.DEPLOYMENT, null))
                .satisfies(
                        ex -> {
                            String message = ex.getMessage();
                            assertThat(message).doesNotContain(WebBffRolePasswordPolicy.LOCAL_DEFAULT);
                            assertThat(message).doesNotContain(WebBffRolePasswordPolicy.TEST_DEFAULT);
                        });
    }

    @Test
    void postProcessorRejectsNoActiveProfiles() {
        var environment = new org.springframework.core.env.StandardEnvironment();
        var postProcessor = new WebBffRolePasswordEnvironmentPostProcessor();
        assertThatThrownBy(() -> postProcessor.postProcessEnvironment(environment, new org.springframework.boot.SpringApplication()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("At least one Spring profile");
    }

    @Test
    void postProcessorRejectsMixedProfilesFromApplicationAdditionalProfilesOnly() {
        var environment = new org.springframework.core.env.StandardEnvironment();
        var application = new org.springframework.boot.SpringApplication();
        application.setAdditionalProfiles("metrics", "local");
        var postProcessor = new WebBffRolePasswordEnvironmentPostProcessor();
        assertThatThrownBy(() -> postProcessor.postProcessEnvironment(environment, application))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("only active profile");
    }

    @Test
    void postProcessorSetsPlaceholderForLocalOnly() {
        var environment = new org.springframework.core.env.StandardEnvironment();
        environment.setActiveProfiles("local");
        var postProcessor = new WebBffRolePasswordEnvironmentPostProcessor();
        assertThatCode(() -> postProcessor.postProcessEnvironment(environment, null)).doesNotThrowAnyException();
        assertThat(environment.getProperty("spring.flyway.placeholders.web_bff_role_password"))
                .isEqualTo(WebBffRolePasswordPolicy.LOCAL_DEFAULT);
    }

    @Test
    void postProcessorRejectsQaWithLocal() {
        var environment = new org.springframework.core.env.StandardEnvironment();
        var application = new org.springframework.boot.SpringApplication();
        application.setAdditionalProfiles("qa", "local");
        var postProcessor = new WebBffRolePasswordEnvironmentPostProcessor();
        assertThatThrownBy(() -> postProcessor.postProcessEnvironment(environment, application))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("only active profile");
    }

    @Test
    void collectActiveProfilesIncludesSpringApplicationAdditionalProfiles() {
        var environment = new org.springframework.core.env.StandardEnvironment();
        environment.setActiveProfiles("local");
        var application = new org.springframework.boot.SpringApplication();
        application.setAdditionalProfiles("qa");
        assertThat(SpringProfilePolicy.collectActiveProfiles(environment, application))
                .containsExactlyInAnyOrder("local", "qa");
    }
}