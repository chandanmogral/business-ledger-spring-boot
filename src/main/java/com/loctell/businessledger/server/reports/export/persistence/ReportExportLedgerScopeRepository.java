package com.loctell.businessledger.server.reports.export.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public class ReportExportLedgerScopeRepository {

    private final JdbcClient jdbc;

    public ReportExportLedgerScopeRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void replaceScope(UUID organizationId, UUID exportJobId, List<UUID> ledgerIds) {
        jdbc.sql("DELETE FROM app.report_export_job_ledger_scope WHERE export_job_id = :jobId")
                .param("jobId", exportJobId)
                .update();
        if (ledgerIds.isEmpty()) {
            return;
        }
        for (UUID ledgerId : ledgerIds) {
            jdbc.sql(
                            """
                            INSERT INTO app.report_export_job_ledger_scope
                            (export_job_id, organization_id, ledger_id)
                            VALUES (:jobId, :orgId, :ledgerId)
                            ON CONFLICT DO NOTHING
                            """)
                    .param("jobId", exportJobId)
                    .param("orgId", organizationId)
                    .param("ledgerId", ledgerId)
                    .update();
        }
    }

    public List<UUID> findLedgerIds(UUID exportJobId) {
        return jdbc.sql(
                        """
                        SELECT ledger_id FROM app.report_export_job_ledger_scope
                        WHERE export_job_id = :jobId
                        ORDER BY ledger_id
                        """)
                .param("jobId", exportJobId)
                .query(UUID.class)
                .list();
    }
}