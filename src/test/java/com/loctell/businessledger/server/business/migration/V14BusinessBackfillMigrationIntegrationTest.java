package com.loctell.businessledger.server.business.migration;

import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.shared.config.WebBffRolePasswordPolicy;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.flyway.enabled=false")
class V14BusinessBackfillMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.6-bookworm")
            .withDatabaseName("v14_backfill")
            .withUsername("business_ledger")
            .withPassword("test_only");

    static final String ORG_ID = "11111111-1111-1111-1111-111111111111";
    static final String ADMIN_ID = "22222222-2222-2222-2222-222222222222";
    static final String MANAGER_ID = "33333333-3333-3333-3333-333333333333";
    static final String VIEWER_ID = "44444444-4444-4444-4444-444444444444";
    static final String NOGRANT_ID = "55555555-5555-5555-5555-555555555555";
    static final String LEDGER_A = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
    static final String LEDGER_B = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";

    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("WEB_BFF_DB_PASSWORD", () -> WebBffRolePasswordPolicy.TEST_DEFAULT);
    }

    @Autowired AuthorizationService authorizationService;

    @Autowired JdbcClient jdbc;

    @Test
    void v14MirrorsActiveGrantsWithoutWidening() {
        migrateThroughVersion("13");
        seedPreV14Data();
        migrateThroughVersion("14");

        assertThat(count("app.business")).isEqualTo(2);
        assertThat(count("app.business_user_assignment")).isEqualTo(2);

        assertAssignmentRole(MANAGER_ID, LEDGER_A, BusinessRole.LEDGER_LOGGER.name());
        assertAssignmentRole(VIEWER_ID, LEDGER_B, BusinessRole.LEDGER_VIEWER.name());
        assertThat(assignmentExists(NOGRANT_ID, LEDGER_A)).isFalse();
        migrateToLatest();

        jdbc.sql(
                        """
                        SELECT business_id FROM app.ledger
                        WHERE organization_id = :orgId AND id = :ledgerId
                        """)
                .param("orgId", UUID.fromString(ORG_ID))
                .param("ledgerId", UUID.fromString(LEDGER_A))
                .query(UUID.class)
                .single();

        authorizationService.requireLedgerRead(UUID.fromString(MANAGER_ID), UUID.fromString(ORG_ID), UUID.fromString(LEDGER_A));
        authorizationService.requireLedgerPost(UUID.fromString(MANAGER_ID), UUID.fromString(ORG_ID), UUID.fromString(LEDGER_A));
        authorizationService.requireLedgerManage(UUID.fromString(MANAGER_ID), UUID.fromString(ORG_ID), UUID.fromString(LEDGER_A));

        authorizationService.requireLedgerRead(UUID.fromString(VIEWER_ID), UUID.fromString(ORG_ID), UUID.fromString(LEDGER_B));
        assertThatThrownBy(() ->
                        authorizationService.requireLedgerPost(
                                UUID.fromString(VIEWER_ID), UUID.fromString(ORG_ID), UUID.fromString(LEDGER_B)))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);

        assertThatThrownBy(() ->
                        authorizationService.requireLedgerRead(
                                UUID.fromString(NOGRANT_ID), UUID.fromString(ORG_ID), UUID.fromString(LEDGER_A)))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);

        authorizationService.requireLedgerRead(UUID.fromString(ADMIN_ID), UUID.fromString(ORG_ID), UUID.fromString(LEDGER_A));
        authorizationService.requireLedgerManage(UUID.fromString(ADMIN_ID), UUID.fromString(ORG_ID), UUID.fromString(LEDGER_A));
    }

    private void migrateThroughVersion(String version) {
        Flyway flyway =
                Flyway.configure()
                        .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                        .locations("classpath:db/migration")
                        .placeholders(Map.of("web_bff_role_password", WebBffRolePasswordPolicy.TEST_DEFAULT))
                        .target(version)
                        .load();
        flyway.migrate();
    }

    private void migrateToLatest() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .placeholders(Map.of("web_bff_role_password", WebBffRolePasswordPolicy.TEST_DEFAULT))
                .load()
                .migrate();
    }

    private void seedPreV14Data() {
        jdbc.sql(
                        """
                        INSERT INTO app.organization (id, name, slug, status)
                        VALUES (:orgId, 'Backfill Org', 'backfill-org', 'ACTIVE')
                        """)
                .param("orgId", UUID.fromString(ORG_ID))
                .update();
        insertUser(ADMIN_ID, "admin@backfill.example");
        insertUser(MANAGER_ID, "manager@backfill.example");
        insertUser(VIEWER_ID, "viewer@backfill.example");
        insertUser(NOGRANT_ID, "nogrant@backfill.example");
        insertMembership(ADMIN_ID, "ORG_ADMIN");
        insertMembership(MANAGER_ID, "MEMBER");
        insertMembership(VIEWER_ID, "MEMBER");
        insertMembership(NOGRANT_ID, "MEMBER");
        insertLedger(LEDGER_A, "Ledger A", "Label A");
        insertLedger(LEDGER_B, "Ledger B", "Label B");
        jdbc.sql(
                        """
                        INSERT INTO app.ledger_access_grant (
                          organization_id, user_id, ledger_id, access_level
                        ) VALUES (:orgId, :userId, :ledgerId, 'MANAGER')
                        """)
                .param("orgId", UUID.fromString(ORG_ID))
                .param("userId", UUID.fromString(MANAGER_ID))
                .param("ledgerId", UUID.fromString(LEDGER_A))
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app.ledger_access_grant (
                          organization_id, user_id, ledger_id, access_level
                        ) VALUES (:orgId, :userId, :ledgerId, 'VIEWER')
                        """)
                .param("orgId", UUID.fromString(ORG_ID))
                .param("userId", UUID.fromString(VIEWER_ID))
                .param("ledgerId", UUID.fromString(LEDGER_B))
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app.ledger_access_grant (
                          organization_id, user_id, ledger_id, access_level, revoked_at
                        ) VALUES (:orgId, :userId, :ledgerId, 'MANAGER', NOW())
                        """)
                .param("orgId", UUID.fromString(ORG_ID))
                .param("userId", UUID.fromString(NOGRANT_ID))
                .param("ledgerId", UUID.fromString(LEDGER_A))
                .update();
    }

    private void insertUser(String id, String email) {
        jdbc.sql(
                        """
                        INSERT INTO app.app_user (id, login_email, display_name, status)
                        VALUES (:id, :email, :name, 'ACTIVE')
                        """)
                .param("id", UUID.fromString(id))
                .param("email", email)
                .param("name", email)
                .update();
    }

    private void insertMembership(String userId, String orgRole) {
        jdbc.sql(
                        """
                        INSERT INTO app.organization_membership (organization_id, user_id, org_role, status)
                        VALUES (:orgId, :userId, :role, 'ACTIVE')
                        """)
                .param("orgId", UUID.fromString(ORG_ID))
                .param("userId", UUID.fromString(userId))
                .param("role", orgRole)
                .update();
    }

    private void insertLedger(String ledgerId, String displayName, String businessLabel) {
        jdbc.sql(
                        """
                        INSERT INTO app.ledger (id, organization_id, status, display_name, business_label, direction)
                        VALUES (:id, :orgId, 'ACTIVE', :displayName, :businessLabel, 'RECEIVABLE')
                        """)
                .param("id", UUID.fromString(ledgerId))
                .param("orgId", UUID.fromString(ORG_ID))
                .param("displayName", displayName)
                .param("businessLabel", businessLabel)
                .update();
    }

    private long count(String table) {
        return jdbc.sql("SELECT COUNT(*) FROM " + table).query(Long.class).single();
    }

    private void assertAssignmentRole(String userId, String ledgerId, String expectedRole) {
        String role =
                jdbc.sql(
                                """
                                SELECT a.business_role
                                FROM app.business_user_assignment a
                                JOIN app.ledger l ON l.organization_id = a.organization_id AND l.business_id = a.business_id
                                WHERE a.organization_id = :orgId AND a.user_id = :userId AND l.id = :ledgerId
                                """)
                        .param("orgId", UUID.fromString(ORG_ID))
                        .param("userId", UUID.fromString(userId))
                        .param("ledgerId", UUID.fromString(ledgerId))
                        .query(String.class)
                        .single();
        assertThat(role).isEqualTo(expectedRole);
    }

    private boolean assignmentExists(String userId, String ledgerId) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM app.business_user_assignment a
                        JOIN app.ledger l ON l.organization_id = a.organization_id AND l.business_id = a.business_id
                        WHERE a.organization_id = :orgId AND a.user_id = :userId AND l.id = :ledgerId
                          AND a.status = 'ACTIVE' AND a.revoked_at IS NULL
                        """)
                .param("orgId", UUID.fromString(ORG_ID))
                .param("userId", UUID.fromString(userId))
                .param("ledgerId", UUID.fromString(ledgerId))
                .query(Long.class)
                .single()
                > 0;
    }
}