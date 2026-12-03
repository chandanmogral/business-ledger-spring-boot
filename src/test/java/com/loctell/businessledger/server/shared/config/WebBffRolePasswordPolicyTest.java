package com.loctell.businessledger.server.shared.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebBffRolePasswordPolicyTest {

    @Test
    void deploymentRejectsMissingPassword() {
        assertThatThrownBy(() ->
                        WebBffRolePasswordPolicy.resolveForProfileMode(SpringProfilePolicy.Mode.DEPLOYMENT, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("WEB_BFF_DB_PASSWORD");
    }

    @Test
    void deploymentRejectsKnownLocalDefault() {
        assertThatThrownBy(() -> WebBffRolePasswordPolicy.resolveForProfileMode(
                        SpringProfilePolicy.Mode.DEPLOYMENT, WebBffRolePasswordPolicy.LOCAL_DEFAULT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("default");
    }

    @Test
    void localAllowsDefaultWhenUnset() {
        String resolved =
                WebBffRolePasswordPolicy.resolveForProfileMode(SpringProfilePolicy.Mode.LOCAL_ONLY, null);
        assertThat(resolved).isEqualTo(WebBffRolePasswordPolicy.LOCAL_DEFAULT);
    }

    @Test
    void testAllowsDefaultWhenUnset() {
        String resolved =
                WebBffRolePasswordPolicy.resolveForProfileMode(SpringProfilePolicy.Mode.TEST_ONLY, null);
        assertThat(resolved).isEqualTo(WebBffRolePasswordPolicy.TEST_DEFAULT);
    }

    @Test
    void rejectsPasswordWithSqlMetacharacters() {
        assertThatThrownBy(() -> WebBffRolePasswordPolicy.validateSqlSafeFormat("strong'; DROP ROLE web_bff_session;--"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("WEB_BFF_DB_PASSWORD");
    }

    @Test
    void acceptsStrongProductionPassword() {
        assertThatCode(() -> WebBffRolePasswordPolicy.resolveForProfileMode(
                        SpringProfilePolicy.Mode.DEPLOYMENT, "K7pQm2xN9vBwR4sL8hJcY3dF6gT1uA0e"))
                .doesNotThrowAnyException();
    }
}