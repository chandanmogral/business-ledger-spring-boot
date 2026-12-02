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
class ReportExportEntrySearchScopeIntegrationTest extends PostgresIntegrationSupport {

    @Autowired ReportExportService exportService;
    @Autowired ReportExportProcessor exportProcessor;
    @Autowired ReportExportJobRepository jobRepository;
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
    UUID receivableLedgerId;
    UUID payableLedgerId;
    LocalDate exportDay;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("scope-ad-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        manager = appUserRepository.insert("scope-mg-" + run + "@example.com", "Mgr", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("Scope " + run, "scope-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, manager, OrgRole.MEMBER, MembershipStatus.ACTIVE);

        var bank = asset("1000", "Bank");
        var ar = asset("1100", "AR");
        var sales = revenue("4000", "Sales");
        var opening = equity("3100", "Open");
        var clearing = asset("1150", "Clear");
        receivableLedgerId =
                ledgerJournalService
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

        var ap = liability("2000", "AP");
        var purchases = expense("5000", "Purch");
        var openPay = equity("3200", "OpenP");
        var clearPay = asset("1160", "ClrP");
        payableLedgerId =
                ledgerJournalService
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
                                        purchases.id(),
                                        LedgerAccountRole.OPENING_BALANCE.name(),
                                        openPay.id(),
                                        LedgerAccountRole.CLEARING.name(),
                                        clearPay.id()))
                        .id();

        ledgerAccessGrantRepository.grant(orgId, manager, receivableLedgerId, LedgerAccessLevel.MANAGER, admin);
        ledgerAccessGrantRepository.grant(orgId, manager, payableLedgerId, LedgerAccessLevel.MANAGER, admin);

        exportDay = LocalDate.of(2025, 10, 2);
        ledgerJournalService.postEvent(
                admin,
                orgId,
                receivableLedgerId,
                EntryEventType.INVOICE,
                5_000L,
                exportDay,
                "=scope",
                "INV-R",
                "ex-r-" + run);
        ledgerJournalService.postEvent(
                admin,
                orgId,
                payableLedgerId,
                EntryEventType.BILL,
                3_000L,
                exportDay,
                "=scope",
                "BILL-P",
                "ex-p-" + run);
    }

    @Test
    void entrySearchDownloadDeniedWhenAnyScopedLedgerRevoked() throws Exception {
        var multiLedgerJob =
                exportService.createJob(
                        manager,
                        orgId,
                        ReportExportType.ENTRY_SEARCH,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(exportDay, exportDay, null, null, null),
                        "multi-" + UUID.randomUUID());
        drainExportJob(multiLedgerJob.id());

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

        assertThatThrownBy(() -> exportService.getJob(manager, orgId, multiLedgerJob.id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> exportService.openDownload(manager, orgId, multiLedgerJob.id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);

        var singleLedgerJob =
                exportService.createJob(
                        manager,
                        orgId,
                        ReportExportType.ENTRY_SEARCH,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(exportDay, exportDay, receivableLedgerId, null, null),
                        "single-" + UUID.randomUUID());
        drainExportJob(singleLedgerJob.id());
        assertThat(exportService.getJob(manager, orgId, singleLedgerJob.id()).status())
                .isEqualTo(ReportExportStatus.COMPLETED);
        try (var ignored = exportService.openDownload(manager, orgId, singleLedgerJob.id()).stream()) {
            assertThat(ignored.readAllBytes().length).isGreaterThan(0);
        }

        assertThat(exportService.getJob(admin, orgId, multiLedgerJob.id()).status())
                .isEqualTo(ReportExportStatus.COMPLETED);
        try (var ignored = exportService.openDownload(admin, orgId, multiLedgerJob.id()).stream()) {
            assertThat(ignored.readAllBytes().length).isGreaterThan(0);
        }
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