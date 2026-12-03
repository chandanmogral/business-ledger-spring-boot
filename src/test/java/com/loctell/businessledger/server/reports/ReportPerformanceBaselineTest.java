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

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class ReportPerformanceBaselineTest extends PostgresIntegrationSupport {

    private static final Logger log = LoggerFactory.getLogger(ReportPerformanceBaselineTest.class);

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

    @BeforeEach
    void seedVolume() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("perf-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("Perf " + run, "perf-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        var bank = chartOfAccountsService.createAccount(
                admin, orgId, "1000", "Bank", GlAccountType.ASSET,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT, null);
        var ar = chartOfAccountsService.createAccount(
                admin, orgId, "1100", "AR", GlAccountType.ASSET,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT, null);
        var sales = chartOfAccountsService.createAccount(
                admin, orgId, "4000", "Sales", GlAccountType.REVENUE,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT, null);
        var opening = chartOfAccountsService.createAccount(
                admin, orgId, "3100", "Open", GlAccountType.EQUITY,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT, null);
        var clearing = chartOfAccountsService.createAccount(
                admin, orgId, "1150", "Clear", GlAccountType.ASSET,
                com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT, null);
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
        LocalDate start = LocalDate.of(2024, 1, 1);
        for (int i = 0; i < 200; i++) {
            ledgerJournalService.postEvent(
                    admin,
                    orgId,
                    ledgerId,
                    EntryEventType.INVOICE,
                    100L + i,
                    start.plusDays(i % 28),
                    "bulk",
                    "REF-" + i,
                    "perf-" + i + "-" + run);
        }
    }

    @Test
    void recordsSearchAndExplainPlan() {
        LocalDate from = LocalDate.of(2024, 1, 1);
        LocalDate to = LocalDate.of(2024, 12, 31);
        String textPattern = ReportTextSearch.toIlikePattern("REF-");
        int pageSize = 50;
        long started = System.nanoTime();
        var search =
                reportService.searchEntries(admin, orgId, from, to, ledgerId, null, null, "REF-", 0, pageSize);
        long searchMs = (System.nanoTime() - started) / 1_000_000;
        assertThat(search.totalCount()).isGreaterThan(50);
        List<String> planLines =
                journalEntryRepository.explainSearchPostedInLedgers(
                        orgId,
                        List.of(ledgerId),
                        from,
                        to,
                        ledgerId,
                        null,
                        textPattern,
                        pageSize,
                        0);
        String planText = ReportPerformanceExplainSupport.formatPlan(planLines);
        String indexUsed =
                ReportPerformanceExplainSupport.primaryIndexFromPlan(planLines).orElse("(no index scan in plan)");
        log.info(
                "Report baseline: measured_query=searchEntries(org,date+ledger+text), entries_matched={}, search_ms={}, index={}, plan={}",
                search.totalCount(),
                searchMs,
                indexUsed,
                planText.length() > 400 ? planText.substring(0, 400) : planText);
        assertThat(searchMs).isLessThan(5000);
    }
}