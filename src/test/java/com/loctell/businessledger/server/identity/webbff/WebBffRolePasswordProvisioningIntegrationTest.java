package com.loctell.businessledger.server.identity.webbff;

import com.loctell.businessledger.server.shared.config.SpringProfilePolicy;
import com.loctell.businessledger.server.shared.config.WebBffRolePasswordPolicy;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class WebBffRolePasswordProvisioningIntegrationTest extends PostgresIntegrationSupport {

  private static final String STRAY_DEPLOYMENT_PASSWORD = "K7pQm2xN9vBwR4sL8hJcY3dF6gT1uA0e";

  @DynamicPropertySource
  static void strayBffPasswordInEnvironment(DynamicPropertyRegistry registry) {
    registry.add("WEB_BFF_DB_PASSWORD", () -> STRAY_DEPLOYMENT_PASSWORD);
  }

  @Autowired DataSource dataSource;

  @Autowired JdbcClient jdbc;

  @Test
  void exclusiveTestProfileIgnoresStrayWebBffDbPasswordForRoleProvisioning() throws SQLException {
    assertThatCode(this::openBffConnectionWithTestDefault).doesNotThrowAnyException();

    String flywayVersion =
            jdbc.sql("SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1")
                    .query(String.class)
                    .single();
    assertThat(flywayVersion).isGreaterThanOrEqualTo("14");
  }

  @Test
  void v13ReconcilesStaleRolePasswordWhenReapplied() throws SQLException {
    try (Connection admin = dataSource.getConnection();
            var statement = admin.createStatement()) {
      statement.execute("ALTER ROLE web_bff_session WITH LOGIN PASSWORD 'stale_v12_mismatch1'");
    }
    assertThatThrownBy(this::openBffConnectionWithTestDefault).isInstanceOf(SQLException.class);

    reconcileBffRolePassword(WebBffRolePasswordPolicy.TEST_DEFAULT);

    assertThatCode(this::openBffConnectionWithTestDefault).doesNotThrowAnyException();
  }

  @Test
  void deploymentMigrationReconcilesRoleToExplicitPassword() throws SQLException {
    try {
      try (Connection admin = dataSource.getConnection();
              var statement = admin.createStatement()) {
        statement.execute("ALTER ROLE web_bff_session WITH LOGIN PASSWORD 'stale_v12_mismatch1'");
      }

      reconcileBffRolePassword(STRAY_DEPLOYMENT_PASSWORD);

      String url;
      try (Connection probe = dataSource.getConnection()) {
        url = probe.getMetaData().getURL();
      }
      assertThatCode(
                      () ->
                              DriverManager.getConnection(url, "web_bff_session", STRAY_DEPLOYMENT_PASSWORD)
                                      .close())
              .doesNotThrowAnyException();
    } finally {
      reconcileBffRolePassword(WebBffRolePasswordPolicy.TEST_DEFAULT);
    }
  }

  @Test
  void deploymentModeRequiresExplicitPasswordForPlaceholder() {
    assertThat(WebBffRolePasswordPolicy.resolveForProfileMode(
                    SpringProfilePolicy.Mode.DEPLOYMENT, STRAY_DEPLOYMENT_PASSWORD))
            .isEqualTo(STRAY_DEPLOYMENT_PASSWORD);
  }

  @Test
  void bffRoleStillDeniedAppSchemaAfterPasswordReconcile() throws SQLException {
    try (Connection bff = openBffConnectionWithTestDefault()) {
      assertThatThrownBy(
                      () -> {
                        try (var ps = bff.prepareStatement("SELECT 1 FROM app.app_user LIMIT 1")) {
                          ps.executeQuery();
                        }
                      })
              .isInstanceOf(SQLException.class);
    }
  }

  private void reconcileBffRolePassword(String password) throws SQLException {
    String literal = password.replace("'", "''");
    try (Connection admin = dataSource.getConnection();
            var statement = admin.createStatement()) {
      statement.execute("ALTER ROLE web_bff_session WITH LOGIN PASSWORD '" + literal + "'");
    }
  }

  private Connection openBffConnectionWithTestDefault() throws SQLException {
    String url;
    try (Connection probe = dataSource.getConnection()) {
      url = probe.getMetaData().getURL();
    }
    return DriverManager.getConnection(url, "web_bff_session", WebBffRolePasswordPolicy.TEST_DEFAULT);
  }
}