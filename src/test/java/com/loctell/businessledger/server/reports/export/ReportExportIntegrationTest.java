package com.loctell.businessledger.server.reports.export;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccessLevel;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccessGrantRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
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

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class ReportExportIntegrationTest extends PostgresIntegrationSupport {

    @Autowired ReportExportService exportService;
    @Autowired ReportExportProcessor exportProcessor;
    @Autowired ReportExportJobRepository jobRepository;
    @Autowired ReportExportStorage storage;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired LedgerAccessGrantRepository ledgerAccessGrantRepository;
    @Autowired JdbcClient jdbc;

    UUID orgId;
    UUID admin;
    UUID viewer;
    UUID manager;
    UUID ledgerId;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("exp-ad-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        viewer = appUserRepository.insert("exp-vw-" + run + "@example.com", "View", UserStatus.ACTIVE).id();
        manager = appUserRepository.insert("exp-mg-" + run + "@example.com", "Mgr", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("Exp " + run, "exp-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, viewer, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, manager, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        var bank = asset("1000", "Bank");
        var ar = asset("1100", "AR");
        var sales = revenue("4000", "Sales");
        var opening = equity("3100", "Open");
        var clearing = asset("1150", "Clear");
        ledgerId =
                ledgerJournalService
                        .createLedger(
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
                                        clearing.id()))
                        .id();
        ledgerAccessGrantRepository.grant(orgId, manager, ledgerId, LedgerAccessLevel.MANAGER, admin);
        LocalDate d = LocalDate.of(2025, 9, 1);
        ledgerJournalService.postEvent(
                admin, orgId, ledgerId, EntryEventType.INVOICE, 12_000L, d, "=danger", "INV-1", "ex-" + run);
    }

    @Test
    void csvExportJobCompletesWithOverview() throws Exception {
        var job =
                exportService.createJob(
                        admin,
                        orgId,
                        ReportExportType.OVERVIEW,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(null, null, null, null, null),
                        "ov-" + UUID.randomUUID());
        assertThat(job.status()).isEqualTo(ReportExportStatus.PENDING);
        drainExportJob(job.id());
        var completed = exportService.getJob(admin, orgId, job.id());
        assertThat(completed.status()).isEqualTo(ReportExportStatus.COMPLETED);
        assertThat(completed.rowCount()).isGreaterThan(0);
        try (var in = exportService.openDownload(admin, orgId, job.id()).stream();
                var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String header = reader.readLine();
            assertThat(header).startsWith("ledger_id,display_name,balance_paise");
            assertThat(reader.lines().anyMatch(line -> line.contains("12000"))).isTrue();
        }
    }

    @Test
    void idempotentExportRequestReturnsSameJob() {
        String key = "idem-" + UUID.randomUUID();
        var first =
                exportService.createJob(
                        admin,
                        orgId,
                        ReportExportType.OVERVIEW,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(null, null, null, null, null),
                        key);
        var second =
                exportService.createJob(
                        admin,
                        orgId,
                        ReportExportType.OVERVIEW,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(null, null, null, null, null),
                        key);
        assertThat(second.id()).isEqualTo(first.id());
    }

    @Test
    void idempotencyKeyConflictOnDifferentParameters() {
        String key = "conf-" + UUID.randomUUID();
        exportService.createJob(
                admin,
                orgId,
                ReportExportType.OVERVIEW,
                ReportExportFormat.CSV,
                new ReportExportParameters(null, null, null, null, null),
                key);
        assertThatThrownBy(
                        () ->
                                exportService.createJob(
                                        admin,
                                        orgId,
                                        ReportExportType.OVERVIEW,
                                        ReportExportFormat.CSV,
                                        new ReportExportParameters(
                                                LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31), null, null, null),
                                        key))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void idempotencyKeyConflictOnDifferentRequester() {
        String key = "req-" + UUID.randomUUID();
        exportService.createJob(
                admin,
                orgId,
                ReportExportType.OVERVIEW,
                ReportExportFormat.CSV,
                new ReportExportParameters(null, null, null, null, null),
                key);
        assertThatThrownBy(
                        () ->
                                exportService.createJob(
                                        manager,
                                        orgId,
                                        ReportExportType.OVERVIEW,
                                        ReportExportFormat.CSV,
                                        new ReportExportParameters(null, null, null, null, null),
                                        key))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void idempotencyKeyConflictOnDifferentReportType() {
        String key = "type-" + UUID.randomUUID();
        exportService.createJob(
                admin,
                orgId,
                ReportExportType.OVERVIEW,
                ReportExportFormat.CSV,
                new ReportExportParameters(null, null, null, null, null),
                key);
        assertThatThrownBy(
                        () ->
                                exportService.createJob(
                                        admin,
                                        orgId,
                                        ReportExportType.ENTRY_SEARCH,
                                        ReportExportFormat.CSV,
                                        new ReportExportParameters(
                                                null, null, ledgerId, null, "INV"),
                                        key))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void concurrentIdenticalIdempotentCreatesResolveToOneJob() throws Exception {
        String key = "conc-" + UUID.randomUUID();
        var params = new ReportExportParameters(null, null, null, null, null);
        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<UUID>> tasks = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                tasks.add(
                        () ->
                                exportService
                                        .createJob(
                                                admin,
                                                orgId,
                                                ReportExportType.OVERVIEW,
                                                ReportExportFormat.CSV,
                                                params,
                                                key)
                                        .id());
            }
            List<Future<UUID>> results = pool.invokeAll(tasks);
            UUID first = results.get(0).get();
            UUID second = results.get(1).get();
            assertThat(first).isEqualTo(second);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void failedExportWithPartialArtifactRetriesSuccessfully() throws Exception {
        var job =
                exportService.createJob(
                        admin,
                        orgId,
                        ReportExportType.OVERVIEW,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(null, null, null, null, null),
                        "retry-" + UUID.randomUUID());
        var failedClaim = jobRepository.claimNextPending().orElseThrow();
        UUID failedToken = failedClaim.processingClaimToken();
        try (var os = storage.openTempWriteStream(orgId, job.id(), failedToken, "csv")) {
            os.write("partial".getBytes(StandardCharsets.UTF_8));
        }
        jdbc.sql(
                        """
                        UPDATE app.report_export_job
                        SET status = 'FAILED',
                            processing_claimed_at = NULL,
                            next_attempt_at = NOW(),
                            last_error = 'injected failure'
                        WHERE id = :id
                        """)
                .param("id", job.id())
                .update();
        drainExportJob(job.id());
        assertThat(exportService.getJob(admin, orgId, job.id()).status()).isEqualTo(ReportExportStatus.COMPLETED);
        try (var in = exportService.openDownload(admin, orgId, job.id()).stream();
                var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            assertThat(reader.readLine()).startsWith("ledger_id");
        }
    }

    @Test
    void staleWorkerCannotOverwriteJobCompletion() {
        var job =
                exportService.createJob(
                        admin,
                        orgId,
                        ReportExportType.OVERVIEW,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(null, null, null, null, null),
                        "stale-" + UUID.randomUUID());
        var firstClaim = jobRepository.claimNextPending().orElseThrow();
        assertThat(firstClaim.id()).isEqualTo(job.id());
        UUID staleToken = firstClaim.processingClaimToken();
        Instant staleClaim = firstClaim.processingClaimedAt();
        jdbc.sql(
                        """
                        UPDATE app.report_export_job
                        SET processing_claimed_at = NOW() - INTERVAL '1 hour'
                        WHERE id = :id
                        """)
                .param("id", job.id())
                .update();
        jobRepository.recoverStaleProcessing(60);
        var secondClaim = jobRepository.claimNextPending().orElseThrow();
        assertThat(secondClaim.id()).isEqualTo(job.id());
        UUID freshToken = secondClaim.processingClaimToken();
        Instant freshClaim = secondClaim.processingClaimedAt();
        assertThat(
                        jobRepository.markCompletedIfClaimValid(
                                job.id(),
                                staleClaim,
                                staleToken,
                                ReportExportStorage.finalStorageKey(job.id(), staleToken, "csv"),
                                "text/csv",
                                1,
                                1,
                                Instant.now()))
                .isFalse();
        assertThat(
                        jobRepository.markCompletedIfClaimValid(
                                job.id(),
                                freshClaim,
                                freshToken,
                                ReportExportStorage.finalStorageKey(job.id(), freshToken, "csv"),
                                "text/csv",
                                1,
                                1,
                                Instant.now()))
                .isTrue();
    }

    @Test
    void viewerCannotDownloadAnotherUsersExport() {
        var job =
                exportService.createJob(
                        admin,
                        orgId,
                        ReportExportType.OVERVIEW,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(null, null, null, null, null),
                        null);
        drainExportJob(job.id());
        assertThatThrownBy(() -> exportService.getJob(viewer, orgId, job.id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void requesterCannotDownloadAfterMembershipRevoked() {
        var job =
                exportService.createJob(
                        manager,
                        orgId,
                        ReportExportType.OVERVIEW,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(null, null, null, null, null),
                        null);
        drainExportJob(job.id());
        jdbc.sql(
                        """
                        UPDATE app.organization_membership
                        SET status = 'REVOKED'
                        WHERE organization_id = :orgId AND user_id = :userId
                        """)
                .param("orgId", orgId)
                .param("userId", manager)
                .update();
        assertThatThrownBy(() -> exportService.openDownload(manager, orgId, job.id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void orgAdminCanDownloadAfterRequesterMembershipRevoked() throws Exception {
        var job =
                exportService.createJob(
                        manager,
                        orgId,
                        ReportExportType.OVERVIEW,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(null, null, null, null, null),
                        null);
        drainExportJob(job.id());
        jdbc.sql(
                        """
                        UPDATE app.organization_membership
                        SET status = 'REVOKED'
                        WHERE organization_id = :orgId AND user_id = :userId
                        """)
                .param("orgId", orgId)
                .param("userId", manager)
                .update();
        assertThat(exportService.getJob(admin, orgId, job.id()).status()).isEqualTo(ReportExportStatus.COMPLETED);
        try (var in = exportService.openDownload(admin, orgId, job.id()).stream()) {
            assertThat(in.readAllBytes().length).isGreaterThan(0);
        }
    }

    @Test
    void ledgerActivityDownloadRequiresCurrentLedgerAccess() {
        LocalDate d = LocalDate.of(2025, 9, 1);
        var job =
                exportService.createJob(
                        manager,
                        orgId,
                        ReportExportType.LEDGER_ACTIVITY,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(d, d, ledgerId, null, null),
                        null);
        drainExportJob(job.id());
        jdbc.sql(
                        """
                        UPDATE app.ledger_access_grant
                        SET revoked_at = NOW()
                        WHERE organization_id = :orgId AND user_id = :userId AND ledger_id = :ledgerId
                        """)
                .param("orgId", orgId)
                .param("userId", manager)
                .param("ledgerId", ledgerId)
                .update();
        assertThatThrownBy(() -> exportService.openDownload(manager, orgId, job.id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    private void drainExportJob(UUID jobId) {
        for (int i = 0; i < 20; i++) {
            exportProcessor.processSingleJob();
            var row = jobRepository.findByOrganizationAndId(orgId, jobId).orElseThrow();
            if (row.status() == ReportExportStatus.COMPLETED || row.status() == ReportExportStatus.FAILED) {
                return;
            }
        }
        throw new AssertionError("Export job did not reach terminal state: " + jobId);
    }

    private com.loctell.businessledger.server.ledger.domain.GlAccount asset(String code, String name) {
        return chartOfAccountsService.createAccount(
                admin,
                orgId,
                code,
                name,
                GlAccountType.ASSET,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                null);
    }

    private com.loctell.businessledger.server.ledger.domain.GlAccount revenue(String code, String name) {
        return chartOfAccountsService.createAccount(
                admin,
                orgId,
                code,
                name,
                GlAccountType.REVENUE,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                null);
    }

    private com.loctell.businessledger.server.ledger.domain.GlAccount equity(String code, String name) {
        return chartOfAccountsService.createAccount(
                admin,
                orgId,
                code,
                name,
                GlAccountType.EQUITY,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                null);
    }
}