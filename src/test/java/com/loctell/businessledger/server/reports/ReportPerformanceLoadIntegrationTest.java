package com.loctell.businessledger.server.reports;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.persistence.JournalEntryRepository;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Optional higher-volume benchmark ({@code mvn -Pperformance test}). Not a production p95 SLA measurement.
 */
@Tag("performance")
@SpringBootTest
@ActiveProfiles("test")
class ReportPerformanceLoadIntegrationTest extends PostgresIntegrationSupport {

    private static final Logger log = LoggerFactory.getLogger(ReportPerformanceLoadIntegrationTest.class);
    private static final int ENTRY_COUNT = 1_000;

    @Autowired ReportService reportService;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired JournalEntryRepository journalEntryRepository;

    UUID orgId;
    UUID admin;
    UUID ledgerId;
    LocalDate from;
    LocalDate to;

    @BeforeEach
    void seedVolume() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("load-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("Load " + run, "load-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        var bank =
                chartOfAccountsService.createAccount(
                        admin, orgId, "1000", "Bank", GlAccountType.ASSET,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT, null);
        var ar =
                chartOfAccountsService.createAccount(
                        admin, orgId, "1100", "AR", GlAccountType.ASSET,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT, null);
        var sales =
                chartOfAccountsService.createAccount(
                        admin, orgId, "4000", "Sales", GlAccountType.REVENUE,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT, null);
        var opening =
                chartOfAccountsService.createAccount(
                        admin, orgId, "3100", "Open", GlAccountType.EQUITY,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT, null);
        var clearing =
                chartOfAccountsService.createAccount(
                        admin, orgId, "1150", "Clear", GlAccountType.ASSET,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT, null);
        ledgerId =
                ledgerJournalService
                        .createLedger(
                                admin,
                                orgId,
                                "AR",
                                "Load",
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
        from = LocalDate.of(2024, 1, 1);
        to = LocalDate.of(2024, 12, 31);
        for (int i = 0; i < ENTRY_COUNT; i++) {
            LocalDate day = from.plusDays(i % 365);
            ledgerJournalService.postEvent(
                    admin,
                    orgId,
                    ledgerId,
                    EntryEventType.INVOICE,
                    100L + i,
                    day,
                    "=load",
                    "L-" + i,
                    "load-" + run + "-" + i);
        }
    }

    @Test
    void reportQueriesAtThousandEntryVolume() {
        long t0 = System.nanoTime();
        var overview = reportService.overview(admin, orgId, null);
        long overviewMs = (System.nanoTime() - t0) / 1_000_000;
        assertThat(overview.ledgers()).isNotEmpty();

        String textPattern = ReportTextSearch.toIlikePattern("L-");
        int pageSize = 25;
        t0 = System.nanoTime();
        var search =
                reportService.searchEntries(admin, orgId, from, to, null, null, null, "L-", 0, pageSize);
        long searchMs = (System.nanoTime() - t0) / 1_000_000;
        assertThat(search.totalCount()).isGreaterThanOrEqualTo(ENTRY_COUNT);

        t0 = System.nanoTime();
        reportService.ledgerActivity(admin, orgId, ledgerId, from, to, null);
        long activityMs = (System.nanoTime() - t0) / 1_000_000;

        List<String> planLines =
                journalEntryRepository.explainSearchPostedInLedgers(
                        orgId,
                        List.of(ledgerId),
                        from,
                        to,
                        null,
                        null,
                        textPattern,
                        pageSize,
                        0);
        String planText = ReportPerformanceExplainSupport.formatPlan(planLines);
        String indexUsed =
                ReportPerformanceExplainSupport.primaryIndexFromPlan(planLines).orElse("(no index scan in plan)");

        log.info(
                "phase5_load_profile measured_query=searchEntries(org,date+text,visible_ledgers) entries_posted={} "
                        + "overview_ms={} search_page_ms={} activity_ms={} search_index={} plan={}",
                ENTRY_COUNT,
                overviewMs,
                searchMs,
                activityMs,
                indexUsed,
                planText.length() > 500 ? planText.substring(0, 500) : planText);
    }
}