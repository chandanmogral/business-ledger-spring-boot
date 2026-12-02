package com.loctell.businessledger.server.reports.export;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccessLevel;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccessGrantRepository;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.reports.ReportService;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportJobRepository;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportLedgerScopeRepository;
import com.loctell.businessledger.server.reports.export.storage.ReportExportStorage;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class ReportExportEntrySearchScopeConsistencyIntegrationTest extends PostgresIntegrationSupport {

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

    @MockitoSpyBean ReportService reportService;

    @MockitoSpyBean ReportExportLedgerScopeRepository ledgerScopeRepository;

    @AfterEach
    void resetSpies() {
        Mockito.reset(reportService, ledgerScopeRepository);
    }

    @Test
    void fixedScopeAcrossPagesWhenGrantRevokedMidExportFailsClosed() throws Exception {
        Seed seed = seedTwoLedgerManager("rev");
        for (int i = 0; i < 30; i++) {
            ledgerJournalService.postEvent(
                    seed.admin,
                    seed.orgId,
                    seed.receivableLedgerId,
                    EntryEventType.INVOICE,
                    100L + i,
                    seed.day,
                    "=rev",
                    "INV-" + i,
                    "rev-r-" + i);
        }

        AtomicInteger keysetCalls = new AtomicInteger();
        doAnswer(
                        invocation -> {
                            if (keysetCalls.incrementAndGet() == 2) {
                                jdbc.sql(
                                                """
                                                UPDATE app.ledger_access_grant
                                                SET revoked_at = NOW()
                                                WHERE organization_id = :orgId AND user_id = :userId
                                                  AND ledger_id = :ledgerId
                                                """)
                                        .param("orgId", seed.orgId)
                                        .param("userId", seed.manager)
                                        .param("ledgerId", seed.payableLedgerId)
                                        .update();
                            }
                            return invocation.callRealMethod();
                        })
                .when(reportService)
                .searchEntriesKeysetForExportWithLedgerScope(
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        anyInt(),
                        anyList());

        var job =
                exportService.createJob(
                        seed.manager,
                        seed.orgId,
                        ReportExportType.ENTRY_SEARCH,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(seed.day, seed.day, null, null, null),
                        "rev-" + UUID.randomUUID());
        drainExportJob(seed.orgId, job.id());

        var row = jobRepository.findByOrganizationAndId(seed.orgId, job.id()).orElseThrow();
        assertThat(row.status()).isEqualTo(ReportExportStatus.FAILED);
        assertThat(ledgerScopeRepository.findLedgerIds(job.id())).isEmpty();
        assertThat(keysetCalls.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void grantAddedMidExportCannotWidenArtifactLedgerRows() throws Exception {
        Seed seed = seedManagerWithReceivableOnly("add");
        for (int i = 0; i < 28; i++) {
            ledgerJournalService.postEvent(
                    seed.admin,
                    seed.orgId,
                    seed.receivableLedgerId,
                    EntryEventType.INVOICE,
                    50L + i,
                    seed.day,
                    "=add",
                    "A-" + i,
                    "add-r-" + i);
        }
        ledgerJournalService.postEvent(
                seed.admin,
                seed.orgId,
                seed.payableLedgerId,
                EntryEventType.BILL,
                7_777L,
                seed.day,
                "=add",
                "P-ONLY",
                "add-p-" + UUID.randomUUID());

        AtomicInteger keysetCalls = new AtomicInteger();
        doAnswer(
                        invocation -> {
                            if (keysetCalls.incrementAndGet() == 2) {
                                ledgerAccessGrantRepository.grant(
                                        seed.orgId,
                                        seed.manager,
                                        seed.payableLedgerId,
                                        LedgerAccessLevel.MANAGER,
                                        seed.admin);
                            }
                            return invocation.callRealMethod();
                        })
                .when(reportService)
                .searchEntriesKeysetForExportWithLedgerScope(
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        anyInt(),
                        anyList());

        var job =
                exportService.createJob(
                        seed.manager,
                        seed.orgId,
                        ReportExportType.ENTRY_SEARCH,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(seed.day, seed.day, null, null, null),
                        "add-" + UUID.randomUUID());
        drainExportJob(seed.orgId, job.id());

        assertThat(exportService.getJob(seed.manager, seed.orgId, job.id()).status())
                .isEqualTo(ReportExportStatus.COMPLETED);
        List<UUID> persistedScope = ledgerScopeRepository.findLedgerIds(job.id());
        assertThat(persistedScope).containsExactly(seed.receivableLedgerId);
        Set<UUID> ledgerIdsInCsv = readLedgerIdsFromCsv(seed.manager, seed.orgId, job.id());
        assertThat(ledgerIdsInCsv).containsOnly(seed.receivableLedgerId);
    }

    @Test
    void scopePersistenceFailureLeavesNoCompletedJobWithoutScope() {
        Seed seed = seedAdminOverview("sf");
        ledgerJournalService.postEvent(
                seed.admin,
                seed.orgId,
                seed.receivableLedgerId,
                EntryEventType.INVOICE,
                100L,
                seed.day,
                "=sf",
                "SF",
                "sf-" + UUID.randomUUID());

        doThrow(new RuntimeException("injected scope failure"))
                .when(ledgerScopeRepository)
                .replaceScope(any(), any(), anyList());

        var job =
                exportService.createJob(
                        seed.admin,
                        seed.orgId,
                        ReportExportType.ENTRY_SEARCH,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(seed.day, seed.day, null, null, null),
                        "sf-" + UUID.randomUUID());
        exportProcessor.processSingleJob();

        var row = jobRepository.findByOrganizationAndId(seed.orgId, job.id()).orElseThrow();
        assertThat(row.status()).isNotEqualTo(ReportExportStatus.COMPLETED);
        assertThat(ledgerScopeRepository.findLedgerIds(job.id())).isEmpty();
        if (row.artifactStorageKey() != null) {
            assertThat(storage.artifactExists(seed.orgId, row.artifactStorageKey())).isFalse();
        }
    }

    @Test
    void staleWorkerCannotCommitEntrySearchCompletionOrScope() throws Exception {
        Seed seed = seedAdminOverview("st");
        ledgerJournalService.postEvent(
                seed.admin,
                seed.orgId,
                seed.receivableLedgerId,
                EntryEventType.INVOICE,
                100L,
                seed.day,
                "=st",
                "ST",
                "st-" + UUID.randomUUID());

        var job =
                exportService.createJob(
                        seed.admin,
                        seed.orgId,
                        ReportExportType.ENTRY_SEARCH,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(seed.day, seed.day, null, null, null),
                        "st-" + UUID.randomUUID());

        var workerA = jobRepository.claimNextPending().orElseThrow();
        UUID tokenA = workerA.processingClaimToken();
        Instant claimA = workerA.processingClaimedAt();

        jdbc.sql(
                        """
                        UPDATE app.report_export_job
                        SET processing_claimed_at = NOW() - INTERVAL '2 hours'
                        WHERE id = :id
                        """)
                .param("id", job.id())
                .update();
        jobRepository.recoverStaleProcessing(60);

        exportProcessor.processSingleJob();

        var completed = jobRepository.findByOrganizationAndId(seed.orgId, job.id()).orElseThrow();
        assertThat(completed.status()).isEqualTo(ReportExportStatus.COMPLETED);
        List<UUID> scopeAfterWin = ledgerScopeRepository.findLedgerIds(job.id());
        assertThat(scopeAfterWin)
                .containsExactlyInAnyOrder(seed.receivableLedgerId, seed.payableLedgerId);

        String staleKey = ReportExportStorage.finalStorageKey(job.id(), tokenA, "csv");
        assertThat(
                        jobRepository.markCompletedIfClaimValid(
                                job.id(), claimA, tokenA, staleKey, "text/csv", 1, 1, Instant.now()))
                .isFalse();
        assertThat(completed.artifactStorageKey()).isNotEqualTo(staleKey);
        assertThat(ledgerScopeRepository.findLedgerIds(job.id())).containsExactlyElementsOf(scopeAfterWin);
    }

    private Set<UUID> readLedgerIdsFromCsv(UUID caller, UUID orgId, UUID jobId) throws Exception {
        Set<UUID> ids = new HashSet<>();
        try (var in = exportService.openDownload(caller, orgId, jobId).stream();
                var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            reader.readLine();
            String line;
            while ((line = reader.readLine()) != null) {
                String ledgerColumn = line.split(",", 3)[1];
                if (!ledgerColumn.isBlank()) {
                    ids.add(UUID.fromString(ledgerColumn));
                }
            }
        }
        return ids;
    }

    private void drainExportJob(UUID orgId, UUID jobId) {
        for (int i = 0; i < 30; i++) {
            exportProcessor.processSingleJob();
            var row = jobRepository.findByOrganizationAndId(orgId, jobId).orElseThrow();
            if (row.status() == ReportExportStatus.COMPLETED || row.status() == ReportExportStatus.FAILED) {
                return;
            }
        }
        throw new AssertionError("Export job did not reach terminal state: " + jobId);
    }

    private record Seed(
            UUID admin,
            UUID manager,
            UUID orgId,
            UUID receivableLedgerId,
            UUID payableLedgerId,
            LocalDate day) {}

    private Seed seedTwoLedgerManager(String run) {
        String suffix = run + "-" + UUID.randomUUID().toString().substring(0, 6);
        UUID admin = appUserRepository.insert("t-ad-" + suffix + "@example.com", "Admin", UserStatus.ACTIVE).id();
        UUID manager = appUserRepository.insert("t-mg-" + suffix + "@example.com", "Mgr", UserStatus.ACTIVE).id();
        UUID orgId = organizationRepository.insert("Two " + suffix, "two-" + suffix, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, manager, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        UUID receivableLedgerId = seedReceivableLedger(admin, orgId, suffix);
        UUID payableLedgerId = seedPayableLedger(admin, orgId, suffix);
        ledgerAccessGrantRepository.grant(orgId, manager, receivableLedgerId, LedgerAccessLevel.MANAGER, admin);
        ledgerAccessGrantRepository.grant(orgId, manager, payableLedgerId, LedgerAccessLevel.MANAGER, admin);
        return new Seed(admin, manager, orgId, receivableLedgerId, payableLedgerId, LocalDate.of(2025, 11, 5));
    }

    private Seed seedManagerWithReceivableOnly(String run) {
        String suffix = run + "-" + UUID.randomUUID().toString().substring(0, 6);
        UUID admin = appUserRepository.insert("a-ad-" + suffix + "@example.com", "Admin", UserStatus.ACTIVE).id();
        UUID manager = appUserRepository.insert("a-mg-" + suffix + "@example.com", "Mgr", UserStatus.ACTIVE).id();
        UUID orgId = organizationRepository.insert("Add " + suffix, "add-" + suffix, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, manager, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        UUID receivableLedgerId = seedReceivableLedger(admin, orgId, suffix);
        UUID payableLedgerId = seedPayableLedger(admin, orgId, suffix);
        ledgerAccessGrantRepository.grant(orgId, manager, receivableLedgerId, LedgerAccessLevel.MANAGER, admin);
        return new Seed(admin, manager, orgId, receivableLedgerId, payableLedgerId, LocalDate.of(2025, 11, 7));
    }

    private Seed seedAdminOverview(String run) {
        String suffix = run + "-" + UUID.randomUUID().toString().substring(0, 6);
        UUID admin = appUserRepository.insert("s-ad-" + suffix + "@example.com", "Admin", UserStatus.ACTIVE).id();
        UUID orgId = organizationRepository.insert("One " + suffix, "one-" + suffix, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        UUID receivableLedgerId = seedReceivableLedger(admin, orgId, suffix);
        UUID payableLedgerId = seedPayableLedger(admin, orgId, suffix);
        return new Seed(admin, admin, orgId, receivableLedgerId, payableLedgerId, LocalDate.of(2025, 11, 8));
    }

    private UUID seedReceivableLedger(UUID admin, UUID orgId, String run) {
        var bank = asset(admin, orgId, "1000", "Bank");
        var ar = asset(admin, orgId, "1100", "AR");
        var sales = revenue(admin, orgId, "4000", "Sales");
        var opening = equity(admin, orgId, "3100", "Open");
        var clearing = asset(admin, orgId, "1150", "Clear");
        return ledgerJournalService
                .createLedger(
                        admin,
                        orgId,
                        "AR",
                        "Recv-" + run,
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
    }

    private UUID seedPayableLedger(UUID admin, UUID orgId, String run) {
        var bank = asset(admin, orgId, "1010", "BankP");
        var ap = liability(admin, orgId, "2000", "AP");
        var expense = expense(admin, orgId, "5000", "Exp");
        var opening = equity(admin, orgId, "3200", "OpenP");
        var clearing = asset(admin, orgId, "1160", "ClrP");
        return ledgerJournalService
                .createLedger(
                        admin,
                        orgId,
                        "AP",
                        "Pay-" + run,
                        LedgerDirection.PAYABLE,
                        bank.id(),
                        Map.of(
                                LedgerAccountRole.PRIMARY.name(),
                                ap.id(),
                                LedgerAccountRole.EXPENSE.name(),
                                expense.id(),
                                LedgerAccountRole.OPENING_BALANCE.name(),
                                opening.id(),
                                LedgerAccountRole.CLEARING.name(),
                                clearing.id()))
                .id();
    }

    private com.loctell.businessledger.server.ledger.domain.GlAccount asset(
            UUID admin, UUID orgId, String code, String name) {
        return chartOfAccountsService.createAccount(
                admin,
                orgId,
                code,
                name,
                GlAccountType.ASSET,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                null);
    }

    private com.loctell.businessledger.server.ledger.domain.GlAccount liability(
            UUID admin, UUID orgId, String code, String name) {
        return chartOfAccountsService.createAccount(
                admin,
                orgId,
                code,
                name,
                GlAccountType.LIABILITY,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                null);
    }

    private com.loctell.businessledger.server.ledger.domain.GlAccount revenue(
            UUID admin, UUID orgId, String code, String name) {
        return chartOfAccountsService.createAccount(
                admin,
                orgId,
                code,
                name,
                GlAccountType.REVENUE,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                null);
    }

    private com.loctell.businessledger.server.ledger.domain.GlAccount expense(
            UUID admin, UUID orgId, String code, String name) {
        return chartOfAccountsService.createAccount(
                admin,
                orgId,
                code,
                name,
                GlAccountType.EXPENSE,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                null);
    }

    private com.loctell.businessledger.server.ledger.domain.GlAccount equity(
            UUID admin, UUID orgId, String code, String name) {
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