package com.loctell.businessledger.server.reports;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class ReportIntegrationTest extends PostgresIntegrationSupport {

    @Autowired ReportService reportService;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;

    UUID orgId;
    UUID admin;
    UUID ledgerId;
    UUID secondLedgerId;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("rpt-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("Rpt " + run, "rpt-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        UUID bank =
                chartOfAccountsService
                        .createAccount(
                                admin,
                                orgId,
                                "1000",
                                "Bank",
                                GlAccountType.ASSET,
                                com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                                null)
                        .id();
        UUID ar =
                chartOfAccountsService
                        .createAccount(
                                admin,
                                orgId,
                                "1100",
                                "AR",
                                GlAccountType.ASSET,
                                com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                                null)
                        .id();
        UUID sales =
                chartOfAccountsService
                        .createAccount(
                                admin,
                                orgId,
                                "4000",
                                "Sales",
                                GlAccountType.REVENUE,
                                com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                                null)
                        .id();
        UUID opening =
                chartOfAccountsService
                        .createAccount(
                                admin,
                                orgId,
                                "3100",
                                "Opening",
                                GlAccountType.EQUITY,
                                com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                                null)
                        .id();
        UUID clearing =
                chartOfAccountsService
                        .createAccount(
                                admin,
                                orgId,
                                "1150",
                                "Clearing",
                                GlAccountType.ASSET,
                                com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                                null)
                        .id();
        ledgerId =
                ledgerJournalService
                        .createLedger(
                                admin,
                                orgId,
                                "AR Ledger",
                                "Biz",
                                LedgerDirection.RECEIVABLE,
Map.of(
                                        LedgerAccountRole.PRIMARY.name(),
                                        ar,
                                        LedgerAccountRole.SALES.name(),
                                        sales,
                                        LedgerAccountRole.OPENING_BALANCE.name(),
                                        opening,
                                        LedgerAccountRole.CLEARING.name(),
                                        clearing))
                        .id();
        secondLedgerId =
                ledgerJournalService
                        .createLedger(
                                admin,
                                orgId,
                                "AR Ledger Two",
                                "Biz2",
                                LedgerDirection.RECEIVABLE,
Map.of(
                                        LedgerAccountRole.PRIMARY.name(),
                                        ar,
                                        LedgerAccountRole.SALES.name(),
                                        sales,
                                        LedgerAccountRole.OPENING_BALANCE.name(),
                                        opening,
                                        LedgerAccountRole.CLEARING.name(),
                                        clearing))
                        .id();
    }

    @Test
    void overviewExposesBusinessIdAndBusinessScopeFilter() {
        var ledger = ledgerJournalService.getLedger(admin, orgId, ledgerId).ledger();
        assertThat(ledger.businessId()).isNotNull();
        var overview = reportService.overview(admin, orgId, null);
        assertThat(overview.ledgers().get(0).businessId()).isEqualTo(ledger.businessId());
        var scoped = reportService.overview(admin, orgId, List.of(ledger.businessId()));
        assertThat(scoped.ledgers()).hasSize(1);
        assertThatThrownBy(() -> reportService.overview(admin, orgId, List.of(UUID.randomUUID())))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void overviewReconcilesToLedgerBalances() {
        LocalDate d = LocalDate.of(2025, 7, 10);
        ledgerJournalService.postEvent(
                admin, orgId, ledgerId, EntryEventType.INVOICE, 20_000L, d, "Inv", null, "rpt-" + UUID.randomUUID());
        var overview = reportService.overview(admin, orgId, null);
        assertThat(overview.totalBalancePaise()).isEqualTo(20_000L);
        assertThat(overview.ledgers()).hasSize(2);
        assertThat(
                        overview.ledgers().stream()
                                .filter(row -> row.ledgerId().equals(ledgerId))
                                .findFirst()
                                .orElseThrow()
                                .balancePaise())
                .isEqualTo(20_000L);
    }

    @Test
    void organizationActivityHonorsBusinessScope() {
        LocalDate d = LocalDate.of(2025, 7, 20);
        ledgerJournalService.postEvent(
                admin, orgId, ledgerId, EntryEventType.INVOICE, 10_000L, d, "A", null, "oa1-" + UUID.randomUUID());
        ledgerJournalService.postEvent(
                admin, orgId, secondLedgerId, EntryEventType.INVOICE, 20_000L, d, "B", null, "oa2-" + UUID.randomUUID());
        var all = reportService.organizationActivity(admin, orgId, d, d, null);
        assertThat(all.entryCount()).isEqualTo(2);
        UUID scopedBusiness =
                ledgerJournalService.getLedger(admin, orgId, ledgerId).ledger().businessId();
        var scoped = reportService.organizationActivity(admin, orgId, d, d, List.of(scopedBusiness));
        assertThat(scoped.entryCount()).isEqualTo(1);
        assertThat(scoped.netPrimaryPaiseMovement()).isEqualTo(10_000L);
        assertThatThrownBy(() -> reportService.organizationActivity(admin, orgId, d, d, List.of(UUID.randomUUID())))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void activityReportIncludesReversalInRange() {
        LocalDate d = LocalDate.of(2025, 7, 15);
        var posted =
                ledgerJournalService.postEvent(
                        admin, orgId, ledgerId, EntryEventType.INVOICE, 30_000L, d, "A", null, "act-" + UUID.randomUUID());
        ledgerJournalService.reverseLedgerEntry(
                admin, orgId, ledgerId, posted.entry().id(), "Rev", null, "Fix", "act-rev-" + UUID.randomUUID());
        // Phase 4: the reversal is dated today in the organization time zone, not on the original date.
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        var originalDay = reportService.ledgerActivity(admin, orgId, ledgerId, d, d, null);
        assertThat(originalDay.entryCount()).isEqualTo(1);
        var activity =
                reportService.ledgerActivity(admin, orgId, ledgerId, d, today.plusDays(1), null);
        assertThat(activity.entryCount()).isEqualTo(2);
        assertThat(activity.netPrimaryPaiseMovement()).isZero();
        assertThat(ledgerJournalService.getLedger(admin, orgId, ledgerId).balancePaise()).isZero();
    }
}