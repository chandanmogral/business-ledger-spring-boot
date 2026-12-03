package com.loctell.businessledger.server.identity.webbff;

import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class WebBffDatabaseRoleIsolationIntegrationTest extends PostgresIntegrationSupport {

  private static final String BFF_PASSWORD = "test_web_bff_only";

  @Autowired DataSource dataSource;

  @Autowired JdbcClient jdbc;

  @Test
  void bffRoleCanCrudSessionRowsButNotReadAppSchema() throws Exception {
    byte[] tokenHash = new byte[] {1, 2, 3, 4};
    UUID userId = UUID.randomUUID();
    UUID familyId = UUID.randomUUID();
    try (Connection bff = openBffConnection()) {
      try (var ps = bff.prepareStatement(
          """
          INSERT INTO web_bff.session (
            token_hash, user_id, backend_refresh_family_id, credential_ciphertext,
            credential_key_id, csrf_token_hash, absolute_expires_at, idle_expires_at
          ) VALUES (?, ?, ?, ?, 'v1', ?, NOW() + INTERVAL '1 day', NOW() + INTERVAL '30 minutes')
          RETURNING id
          """)) {
        ps.setBytes(1, tokenHash);
        ps.setObject(2, userId);
        ps.setObject(3, familyId);
        ps.setBytes(4, new byte[] {9});
        ps.setBytes(5, new byte[] {8});
        var rs = ps.executeQuery();
        assertThat(rs.next()).isTrue();
        UUID sessionId = (UUID) rs.getObject("id");
        try (var revoke =
            bff.prepareStatement(
                "UPDATE web_bff.session SET revoked_at = NOW() WHERE id = ? AND revoked_at IS NULL")) {
          revoke.setObject(1, sessionId);
          assertThat(revoke.executeUpdate()).isEqualTo(1);
        }
      }
      assertThatThrownBy(
              () -> {
                try (var ps = bff.prepareStatement("SELECT count(*) FROM app.refresh_session")) {
                  ps.executeQuery();
                }
              })
          .isInstanceOf(SQLException.class);
      assertThatThrownBy(
              () -> {
                try (var ps = bff.prepareStatement("SELECT count(*) FROM app.app_user")) {
                  ps.executeQuery();
                }
              })
          .isInstanceOf(SQLException.class);
    }
  }

  private Connection openBffConnection() throws SQLException {
    String url;
    try (Connection probe = dataSource.getConnection()) {
      url = probe.getMetaData().getURL();
    }
    return DriverManager.getConnection(url, "web_bff_session", BFF_PASSWORD);
  }
}