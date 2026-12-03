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
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class WebBffRefreshLockIntegrationTest extends PostgresIntegrationSupport {

  private static final String BFF_PASSWORD = "test_web_bff_only";

  @Autowired DataSource dataSource;

  @Autowired JdbcClient jdbc;

  @Test
  void concurrentRefreshLockAcquisitionAllowsOnlyOneWinner() throws Exception {
    UUID sessionId = insertSessionRow();
    Instant lockUntil = Instant.now().plusSeconds(10);
  String lockSql =
      """
      UPDATE web_bff.session
      SET refresh_locked_until = ?
      WHERE id = ?
        AND revoked_at IS NULL
        AND (refresh_locked_until IS NULL OR refresh_locked_until < NOW())
      """;

    Callable<Integer> attempt =
        () -> {
          try (Connection bff = openBffConnection();
              var ps = bff.prepareStatement(lockSql)) {
            ps.setTimestamp(1, Timestamp.from(lockUntil));
            ps.setObject(2, sessionId);
            return ps.executeUpdate();
          }
        };

    var pool = Executors.newFixedThreadPool(2);
    Future<Integer> f1 = pool.submit(attempt);
    Future<Integer> f2 = pool.submit(attempt);
    AtomicInteger wins = new AtomicInteger();
    for (Future<Integer> f : java.util.List.of(f1, f2)) {
      wins.addAndGet(f.get(5, TimeUnit.SECONDS));
    }
    pool.shutdownNow();
    assertThat(wins.get()).isEqualTo(1);
  }

  private UUID insertSessionRow() {
    return jdbc.sql(
            """
            INSERT INTO web_bff.session (
              token_hash, user_id, backend_refresh_family_id, credential_ciphertext,
              credential_key_id, csrf_token_hash, absolute_expires_at, idle_expires_at
            ) VALUES (:tokenHash, :userId, :familyId, :cipher, 'v1', :csrf,
                      NOW() + INTERVAL '1 day', NOW() + INTERVAL '30 minutes')
            RETURNING id
            """)
        .param("tokenHash", new byte[] {2, 4, 6})
        .param("userId", UUID.randomUUID())
        .param("familyId", UUID.randomUUID())
        .param("cipher", new byte[] {1})
        .param("csrf", new byte[] {7})
        .query(UUID.class)
        .single();
  }

  private Connection openBffConnection() throws Exception {
    String url;
    try (Connection probe = dataSource.getConnection()) {
      url = probe.getMetaData().getURL();
    }
    return DriverManager.getConnection(url, "web_bff_session", BFF_PASSWORD);
  }
}