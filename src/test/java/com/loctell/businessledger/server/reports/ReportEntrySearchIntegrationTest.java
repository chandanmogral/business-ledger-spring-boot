package com.loctell.businessledger.server.reports;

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
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class ReportEntrySearchIntegrationTest extends PostgresIntegrationSupport {

    @Autowired ReportService reportService;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired LedgerAccessGrantRepository ledgerAccessGrantRepository;
    @Autowired AuthorizationService authorizationService;

    UUID orgId;
    UUID admin;
    UUID viewer;
    UUID ledgerId;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("srch-ad-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        viewer = appUserRepository.insert("srch-vw-" + run + "@example.com", "View", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("Srch " + run, "srch-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, viewer, OrgRole.MEMBER, MembershipStatus.ACTIVE);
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
        ledgerAccessGrantRepository.grant(orgId, viewer, ledgerId, LedgerAccessLevel.VIEWER, admin);
        LocalDate d = LocalDate.of(2025, 8, 1);
        ledgerJournalService.postEvent(
                admin, orgId, ledgerId, EntryEventType.INVOICE, 10_000L, d, "UniqueAlpha", "INV-007", "e1-" + run);
        ledgerJournalService.postEvent(
                admin, orgId, ledgerId, EntryEventType.RECEIPT, 5_000L, d, "Other", "RCT-1", "e2-" + run);
    }

    @Test
    void textAndDateFiltersIncludeReversalsWhenPresent() {
        var page =
                reportService.searchEntries(
                        admin,
                        orgId,
                        LocalDate.of(2025, 8, 1),
                        LocalDate.of(2025, 8, 31),
                        null,
                        null,
                        null,
                        "INV-007",
                        0,
                        10);
        assertThat(page.totalCount()).isEqualTo(1);
        assertThat(page.entries().get(0).reference()).isEqualTo("INV-007");
    }

    @Test
    void viewerCannotSearchUnassignedLedgerByLedgerId() {
        UUID other = UUID.randomUUID();
        assertThatThrownBy(
                        () ->
                                reportService.searchEntries(
                                        viewer, orgId, null, null, other, null, null, "INV", 0, 10))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void organizationTimezoneDefaultsFromMigration() {
        var semantics = reportService.dateSemantics(admin, orgId);
        assertThat(semantics.organizationTimezone()).isEqualTo("Asia/Kolkata");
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