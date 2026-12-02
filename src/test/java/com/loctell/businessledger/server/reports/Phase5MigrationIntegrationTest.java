package com.loctell.businessledger.server.reports;

import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class Phase5MigrationIntegrationTest extends PostgresIntegrationSupport {

    @Autowired JdbcClient jdbc;

    @Test
    void phase5SchemaThroughV10Present() {
        String timezone =
                jdbc.sql(
                                """
                                SELECT column_default
                                FROM information_schema.columns
                                WHERE table_schema = 'app'
                                  AND table_name = 'organization'
                                  AND column_name = 'timezone'
                                """)
                        .query(String.class)
                        .single();
        assertThat(timezone).contains("Asia/Kolkata");
        Integer jobTable =
                jdbc.sql(
                                """
                                SELECT COUNT(*) FROM information_schema.tables
                                WHERE table_schema = 'app' AND table_name = 'report_export_job'
                                """)
                        .query(Integer.class)
                        .single();
        assertThat(jobTable).isEqualTo(1);
        Integer claimTokenColumn =
                jdbc.sql(
                                """
                                SELECT COUNT(*) FROM information_schema.columns
                                WHERE table_schema = 'app'
                                  AND table_name = 'report_export_job'
                                  AND column_name = 'processing_claim_token'
                                """)
                        .query(Integer.class)
                        .single();
        assertThat(claimTokenColumn).isEqualTo(1);
        Integer scopeTable =
                jdbc.sql(
                                """
                                SELECT COUNT(*) FROM information_schema.tables
                                WHERE table_schema = 'app'
                                  AND table_name = 'report_export_job_ledger_scope'
                                """)
                        .query(Integer.class)
                        .single();
        assertThat(scopeTable).isEqualTo(1);
        String flyway =
                jdbc.sql("SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1")
                        .query(String.class)
                        .single();
        assertThat(flyway).isGreaterThanOrEqualTo("10");
    }
}