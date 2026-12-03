package com.loctell.businessledger.server.reports.export;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.reports.ReportService;
import com.loctell.businessledger.server.reports.export.csv.ReportCsvRenderer;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportJobRepository;
import com.loctell.businessledger.server.reports.export.storage.ReportExportStorage;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class ReportExportArtifactConcurrencyIntegrationTest extends PostgresIntegrationSupport {

    @Autowired ReportExportService exportService;
    @Autowired ReportService reportService;
    @Autowired ReportExportJobRepository jobRepository;
    @Autowired ReportExportStorage storage;
    @Autowired JdbcClient jdbc;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;

    UUID orgId;
    UUID admin;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("conc-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("Conc " + run, "conc-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        seedLedger(run);
    }

    @Test
    void staleWorkerCannotReplaceWinningAttemptArtifact() throws Exception {
        var job =
                exportService.createJob(
                        admin,
                        orgId,
                        ReportExportType.OVERVIEW,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(null, null, null, null, null),
                        "race-" + UUID.randomUUID());

        var workerA = jobRepository.claimNextPending().orElseThrow();
        UUID tokenA = workerA.processingClaimToken();
        Instant claimA = workerA.processingClaimedAt();
        try (var out = storage.openTempWriteStream(orgId, job.id(), tokenA, "csv")) {
            out.write("stale-worker".getBytes(StandardCharsets.UTF_8));
        }
        storage.publishTempArtifact(orgId, job.id(), tokenA, "csv");

        jdbc.sql(
                        """
                        UPDATE app.report_export_job
                        SET processing_claimed_at = NOW() - INTERVAL '2 hours'
                        WHERE id = :id
                        """)
                .param("id", job.id())
                .update();
        jobRepository.recoverStaleProcessing(60);

        var workerB = jobRepository.claimNextPending().orElseThrow();
        UUID tokenB = workerB.processingClaimToken();
        Instant claimB = workerB.processingClaimedAt();
        try (var out = storage.openTempWriteStream(orgId, job.id(), tokenB, "csv")) {
            var report = reportService.overview(admin, orgId, null);
            ReportCsvRenderer.renderOverview(out, report);
        }
        storage.publishTempArtifact(orgId, job.id(), tokenB, "csv");
        String keyB = ReportExportStorage.finalStorageKey(job.id(), tokenB, "csv");
        long sizeB = Files.size(storage.resolvePath(orgId, keyB));
        assertThat(
                        jobRepository.markCompletedIfClaimValid(
                                job.id(), claimB, tokenB, keyB, "text/csv", 2, sizeB, Instant.now()))
                .isTrue();

        String keyA = ReportExportStorage.finalStorageKey(job.id(), tokenA, "csv");
        assertThat(
                        jobRepository.markCompletedIfClaimValid(
                                job.id(), claimA, tokenA, keyA, "text/csv", 1, 1, Instant.now()))
                .isFalse();

        storage.deleteAttemptArtifacts(orgId, job.id(), tokenA, "csv");

        var row = jobRepository.findByOrganizationAndId(orgId, job.id()).orElseThrow();
        assertThat(row.status()).isEqualTo(ReportExportStatus.COMPLETED);
        assertThat(row.artifactStorageKey()).isEqualTo(keyB);
        assertThat(storage.artifactExists(orgId, keyB)).isTrue();
        assertThat(storage.artifactExists(orgId, keyA)).isFalse();

        try (var in = exportService.openDownload(admin, orgId, job.id()).stream()) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).contains("ledger_id");
        }
    }

    private void seedLedger(String run) {
        var bank =
                chartOfAccountsService.createAccount(
                        admin,
                        orgId,
                        "1000",
                        "Bank",
                        GlAccountType.ASSET,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                        null);
        var ar =
                chartOfAccountsService.createAccount(
                        admin,
                        orgId,
                        "1100",
                        "AR",
                        GlAccountType.ASSET,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                        null);
        var sales =
                chartOfAccountsService.createAccount(
                        admin,
                        orgId,
                        "4000",
                        "Sales",
                        GlAccountType.REVENUE,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                        null);
        var opening =
                chartOfAccountsService.createAccount(
                        admin,
                        orgId,
                        "3100",
                        "Open",
                        GlAccountType.EQUITY,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                        null);
        var clearing =
                chartOfAccountsService.createAccount(
                        admin,
                        orgId,
                        "1150",
                        "Clear",
                        GlAccountType.ASSET,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                        null);
        ledgerJournalService.createLedger(
                admin,
                orgId,
                "AR",
                "Biz",
                LedgerDirection.RECEIVABLE,
                bank.id(),
                Map.of(
                        LedgerAccountRole.PRIMARY.name(),
                        ar.id(),
                        LedgerAccountRole.SALES.name(),
                        sales.id(),
                        LedgerAccountRole.OPENING_BALANCE.name(),
                        opening.id(),
                        LedgerAccountRole.CLEARING.name(),
                        clearing.id()));
    }
}