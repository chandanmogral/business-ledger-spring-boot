package com.loctell.businessledger.server.support;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.TestcontainersConfiguration;

/**
 * Single PostgreSQL container shared by all integration tests in this JVM.
 *
 * <p>Cross-run reuse is opt-in via {@code TESTCONTAINERS_REUSE_ENABLE=true} or {@code
 * testcontainers.reuse.enable=true} in {@code ~/.testcontainers.properties}; see docs/testing.md.
 */
public final class TestPostgresContainer {

  private static final PostgreSQLContainer<?> INSTANCE = buildContainer();

  static {
    INSTANCE.start();
  }

  private static PostgreSQLContainer<?> buildContainer() {
    PostgreSQLContainer<?> container =
        new PostgreSQLContainer<>("postgres:16.6-bookworm")
            .withDatabaseName("business_ledger_test")
            .withUsername("business_ledger")
            .withPassword("test_only");
    if (TestcontainersConfiguration.getInstance().environmentSupportsReuse()) {
      container.withReuse(true);
    }
    return container;
  }

  private TestPostgresContainer() {}

  public static PostgreSQLContainer<?> get() {
    return INSTANCE;
  }

  /** Whether Testcontainers will keep this container after the JVM exits (developer opt-in). */
  public static boolean crossRunReuseEnabled() {
    return TestcontainersConfiguration.getInstance().environmentSupportsReuse();
  }
}