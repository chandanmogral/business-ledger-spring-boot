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
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportJobRepository;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportLedgerScopeRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class ReportExportEntrySearchStatusAccessIntegrationTest extends PostgresIntegrationSupport {

    @Autowired ReportExportService exportService;
    @Autowired ReportExportProcessor exportProcessor;
    @Autowired ReportExportJobRepository jobRepository;
    @Autowired ReportExportLedgerScopeRepository ledgerScopeRepository;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired LedgerAccessGrantRepository ledgerAccessGrantRepository;
    @Autowired JdbcClient jdbc;

    UUID orgId;
    UUID admin;
    UUID manager;
    UUID viewer;
    UUID receivableLedgerId;
    UUID payableLedgerId;
    LocalDate exportDay;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("stat-ad-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        manager = appUserRepository.insert("stat-mg-" + run + "@example.com", "Mgr", UserStatus.ACTIVE).id();
        viewer = appUserRepository.insert("stat-vw-" + run + "@example.com", "View", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("Stat " + run, "stat-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, manager, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, viewer, OrgRole.MEMBER, MembershipStatus.ACTIVE);

        receivableLedgerId = seedReceivableLedger(run);
        payableLedgerId = seedPayableLedger(run);
        ledgerAccessGrantRepository.grant(orgId, manager, receivableLedgerId, LedgerAccessLevel.MANAGER, admin);
        ledgerAccessGrantRepository.grant(orgId, manager, payableLedgerId, LedgerAccessLevel.MANAGER, admin);

        exportDay = LocalDate.of(2025, 11, 12);
        ledgerJournalService.postEvent(
                admin,
                orgId,
                receivableLedgerId,
                EntryEventType.INVOICE,
                5_000L,
                exportDay,
                "=stat",
                "INV-R",
                "stat-r-" + run);
        ledgerJournalService.postEvent(
                admin,
                orgId,
                payableLedgerId,
                EntryEventType.BILL,
                3_000L,
                exportDay,
                "=stat",
                "BILL-P",
                "stat-p-" + run);
    }

    @Test
    void requesterCanPollPendingProcessingAndFailedWithoutPersistedScope() {
        var job =
                exportService.createJob(
                        manager,
                        orgId,
                        ReportExportType.ENTRY_SEARCH,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(exportDay, exportDay, null, null, null),
                        "poll-" + UUID.randomUUID());

        assertThat(ledgerScopeRepository.findLedgerIds(job.id())).isEmpty();
        assertThat(exportService.getJob(manager, orgId, job.id()).status()).isEqualTo(ReportExportStatus.PENDING);

        jobRepository.claimNextPending();
        assertThat(exportService.getJob(manager, orgId, job.id()).status()).isEqualTo(ReportExportStatus.PROCESSING);
        assertThat(ledgerScopeRepository.findLedgerIds(job.id())).isEmpty();

        jdbc.sql(
                        """
                        UPDATE app.report_export_job
                        SET status = 'FAILED',
                            processing_claimed_at = NULL,
                            processing_claim_token = NULL,
                            next_attempt_at = NOW(),
                            last_error = 'injected for status test'
                        WHERE id = :id
                        """)
                .param("id", job.id())
                .update();
        var failed = exportService.getJob(manager, orgId, job.id());
        assertThat(failed.status()).isEqualTo(ReportExportStatus.FAILED);
        assertThat(failed.lastError()).contains("injected");
        assertThat(ledgerScopeRepository.findLedgerIds(job.id())).isEmpty();
    }

    @Test
    void completedEntrySearchStatusAndDownloadDeniedAfterScopeGrantRevoked() throws Exception {
        var job =
                exportService.createJob(
                        manager,
                        orgId,
                        ReportExportType.ENTRY_SEARCH,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(exportDay, exportDay, null, null, null),
                        "done-" + UUID.randomUUID());
        drainExportJob(job.id());
        assertThat(ledgerScopeRepository.findLedgerIds(job.id())).hasSize(2);

        jdbc.sql(
                        """
                        UPDATE app.ledger_access_grant
                        SET revoked_at = NOW()
                        WHERE organization_id = :orgId AND user_id = :userId AND ledger_id = :ledgerId
                        """)
                .param("orgId", orgId)
                .param("userId", manager)
                .param("ledgerId", payableLedgerId)
                .update();

        assertThatThrownBy(() -> exportService.getJob(manager, orgId, job.id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> exportService.openDownload(manager, orgId, job.id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThat(exportService.getJob(admin, orgId, job.id()).status()).isEqualTo(ReportExportStatus.COMPLETED);
        try (var ignored = exportService.openDownload(admin, orgId, job.id()).stream()) {
            assertThat(ignored.readAllBytes().length).isGreaterThan(0);
        }
    }

    @Test
    void unrelatedMemberForbiddenFromRequesterJob() {
        var job =
                exportService.createJob(
                        manager,
                        orgId,
                        ReportExportType.ENTRY_SEARCH,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(exportDay, exportDay, receivableLedgerId, null, null),
                        null);
        assertThatThrownBy(() -> exportService.getJob(viewer, orgId, job.id()))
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
        throw new AssertionError("export did not finish: " + jobId);
    }

    private UUID seedReceivableLedger(String run) {
        var bank = asset("1000", "Bank");
        var ar = asset("1100", "AR");
        var sales = revenue("4000", "Sales");
        var opening = equity("3100", "Open");
        var clearing = asset("1150", "Clear");
        return ledgerJournalService
                .createLedger(
                        admin,
                        orgId,
                        "AR",
                        "Recv",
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

    private UUID seedPayableLedger(String run) {
        var bank = asset("1010", "BankP");
        var ap = liability("2000", "AP");
        var exp = expense("5000", "Exp");
        var opening = equity("3200", "OpenP");
        var clearing = asset("1160", "ClrP");
        return ledgerJournalService
                .createLedger(
                        admin,
                        orgId,
                        "AP",
                        "Pay",
                        LedgerDirection.PAYABLE,
                        bank.id(),
                        Map.of(
                                LedgerAccountRole.PRIMARY.name(),
                                ap.id(),
                                LedgerAccountRole.EXPENSE.name(),
                                exp.id(),
                                LedgerAccountRole.OPENING_BALANCE.name(),
                                opening.id(),
                                LedgerAccountRole.CLEARING.name(),
                                clearing.id()))
                .id();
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

    private com.loctell.businessledger.server.ledger.domain.GlAccount liability(String code, String name) {
        return chartOfAccountsService.createAccount(
                admin,
                orgId,
                code,
                name,
                GlAccountType.LIABILITY,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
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

    private com.loctell.businessledger.server.ledger.domain.GlAccount expense(String code, String name) {
        return chartOfAccountsService.createAccount(
                admin,
                orgId,
                code,
                name,
                GlAccountType.EXPENSE,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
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