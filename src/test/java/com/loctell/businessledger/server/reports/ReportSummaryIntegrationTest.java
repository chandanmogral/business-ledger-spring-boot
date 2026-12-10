package com.loctell.businessledger.server.reports;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.session.JwtTokenService;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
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
import com.loctell.businessledger.server.reports.ReportService.BusinessTotals;
import com.loctell.businessledger.server.reports.ReportService.MonthTotals;
import com.loctell.businessledger.server.reports.ReportService.SummaryReport;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 3D: report aggregates computed in PostgreSQL, scoped to the caller's ledgers. */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReportSummaryIntegrationTest extends PostgresIntegrationSupport {

    static final LocalDate AS_OF = LocalDate.of(2026, 6, 15);
    static final LocalDate FROM = LocalDate.of(2026, 6, 1);
    static final LocalDate TO = LocalDate.of(2026, 6, 30);

    @Autowired ReportService reportService;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired LedgerAccessGrantRepository ledgerAccessGrantRepository;
    @Autowired JwtTokenService jwtTokenService;
    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcClient jdbc;

    String run;
    UUID org;
    UUID admin;
    UUID viewer;
    UUID outsider;
    UUID biz1;
    UUID biz2;
    UUID ra;
    UUID pa;
    UUID rb;

    @BeforeEach
    void seed() {
        run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("rs-a-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        viewer = appUserRepository.insert("rs-v-" + run + "@example.com", "Viewer", UserStatus.ACTIVE).id();
        outsider = appUserRepository.insert("rs-o-" + run + "@example.com", "Outsider", UserStatus.ACTIVE).id();
        org = organizationRepository.insert("RS " + run, "rs-" + run, OrganizationStatus.ACTIVE);
        UUID otherOrg = organizationRepository.insert("RS other " + run, "rs-o-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(org, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(org, viewer, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(otherOrg, outsider, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        Map<LedgerAccountRole, UUID> accounts = new HashMap<>();
        accounts.put(LedgerAccountRole.PRIMARY, account("1100", GlAccountType.ASSET, NormalBalance.DEBIT));
        accounts.put(LedgerAccountRole.SALES, account("4000", GlAccountType.REVENUE, NormalBalance.CREDIT));
        accounts.put(LedgerAccountRole.OPENING_BALANCE, account("3100", GlAccountType.EQUITY, NormalBalance.CREDIT));
        accounts.put(LedgerAccountRole.CLEARING, account("1150", GlAccountType.ASSET, NormalBalance.DEBIT));
        accounts.put(LedgerAccountRole.RETURNS, account("4100", GlAccountType.REVENUE, NormalBalance.CREDIT));
        accounts.put(LedgerAccountRole.EXPENSE, account("5000", GlAccountType.EXPENSE, NormalBalance.DEBIT));
        UUID ap = account("2100", GlAccountType.LIABILITY, NormalBalance.CREDIT);
        UUID ar2 = account("1110", GlAccountType.ASSET, NormalBalance.DEBIT);
        biz1 = business("Alpha");
        biz2 = business("Beta");
        ra = ledger(biz1, "RA", LedgerDirection.RECEIVABLE, accounts, accounts.get(LedgerAccountRole.PRIMARY));
        pa = ledger(biz1, "PA", LedgerDirection.PAYABLE, accounts, ap);
        rb = ledger(biz2, "RB", LedgerDirection.RECEIVABLE, accounts, ar2);
        ledgerAccessGrantRepository.grant(org, viewer, ra, LedgerAccessLevel.VIEWER, admin);

        post(ra, EntryEventType.OPENING, 100_000L, LocalDate.of(2026, 1, 10));
        post(ra, EntryEventType.INVOICE, 900L, LocalDate.of(2025, 12, 31));
        post(ra, EntryEventType.CREDIT_NOTE, 300L, LocalDate.of(2026, 5, 20));
        post(ra, EntryEventType.INVOICE, 5_000L, LocalDate.of(2026, 6, 5));
        post(ra, EntryEventType.RECEIPT, 2_000L, LocalDate.of(2026, 6, 6));
        var reversed = post(ra, EntryEventType.INVOICE, 700L, LocalDate.of(2026, 6, 7));
        ledgerJournalService.reverseLedgerEntry(
                admin, org, ra, reversed, "Undo", null, "Duplicate", "rs-rev-" + UUID.randomUUID());
        post(pa, EntryEventType.BILL, 3_000L, LocalDate.of(2026, 5, 10));
        post(pa, EntryEventType.PAYMENT, 1_000L, LocalDate.of(2026, 6, 10));
        post(pa, EntryEventType.DEBIT_NOTE, 200L, LocalDate.of(2026, 6, 11));
        post(rb, EntryEventType.INVOICE, 4_000L, LocalDate.of(2026, 6, 12));
        ledgerJournalService.transfer(
                admin, org, ra, rb, 1_500L, LocalDate.of(2026, 6, 13), "Move", null, "rs-x-" + UUID.randomUUID());
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void adminSummaryMatchesDocumentedSemantics() {
        SummaryReport report = reportService.summary(admin, org, FROM, TO, AS_OF, null);
        // Outstanding: RA 100000+900-300+5000-2000+700-700-1500 = 102100; RB 4000+1500 = 5500; PA 3000-1000-200.
        assertThat(report.receivablePaise()).isEqualTo(107_600L);
        assertThat(report.payablePaise()).isEqualTo(1_800L);
        assertThat(report.organizationTimezone()).isEqualTo("Asia/Kolkata");
        assertThat(report.asOfDate()).isEqualTo(AS_OF);
        assertThat(report.months()).extracting(MonthTotals::month)
                .containsExactly(
                        LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1), LocalDate.of(2026, 3, 1),
                        LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 1), LocalDate.of(2026, 6, 1));
        // January: opening is not activity. December 2025 is outside the window.
        assertThat(report.months().get(0).receivablePaise()).isZero();
        assertThat(report.months().get(4)).isEqualTo(new MonthTotals(LocalDate.of(2026, 5, 1), 300L, 3_000L));
        // June: 5000 + 2000 + 4000 + transfer out 1500 + transfer in 1500; reversed pair excluded.
        assertThat(report.months().get(5)).isEqualTo(new MonthTotals(LocalDate.of(2026, 6, 1), 14_000L, 1_200L));
        assertThat(report.businesses())
                .containsExactly(
                        new BusinessTotals(biz1, "Alpha " + run, 4, 5_000L, 2_000L, 0L, 0L, 1_000L, 200L),
                        new BusinessTotals(biz2, "Beta " + run, 1, 4_000L, 0L, 0L, 0L, 0L, 0L));
        assertThat(report.semantics()).contains("gross").contains("reversal");
    }

    @Test
    void wideRangeCountsCreditNotesAndBills() {
        SummaryReport report = reportService.summary(admin, org, LocalDate.of(2026, 5, 1), TO, AS_OF, List.of(biz1));
        assertThat(report.businesses())
                .containsExactly(new BusinessTotals(biz1, "Alpha " + run, 6, 5_000L, 2_000L, 300L, 3_000L, 1_000L, 200L));
        assertThat(report.receivablePaise()).isEqualTo(102_100L);
        assertThat(report.payablePaise()).isEqualTo(1_800L);
    }

    @Test
    void viewerSeesOnlyGrantedLedgersAndBusinessFilterNarrows() {
        SummaryReport viewerReport = reportService.summary(viewer, org, FROM, TO, AS_OF, null);
        assertThat(viewerReport.receivablePaise()).isEqualTo(102_100L);
        assertThat(viewerReport.payablePaise()).isZero();
        assertThat(viewerReport.businesses())
                .containsExactly(new BusinessTotals(biz1, "Alpha " + run, 2, 5_000L, 2_000L, 0L, 0L, 0L, 0L));
        assertThat(viewerReport.months().get(5).receivablePaise()).isEqualTo(5_000L + 2_000L + 1_500L);

        SummaryReport beta = reportService.summary(admin, org, FROM, TO, AS_OF, List.of(biz2));
        assertThat(beta.receivablePaise()).isEqualTo(5_500L);
        assertThat(beta.payablePaise()).isZero();
        assertThat(beta.businesses()).extracting(BusinessTotals::businessId).containsExactly(biz2);
        assertThatThrownBy(() -> reportService.summary(viewer, org, FROM, TO, AS_OF, List.of(biz2)))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void otherOrganizationAndBadRangesAreRejected() {
        assertThatThrownBy(() -> reportService.summary(outsider, org, FROM, TO, AS_OF, null))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> reportService.summary(admin, org, TO, FROM, AS_OF, null))
                .isInstanceOf(LedgerValidationException.class);
    }

    @Test
    void defaultAsOfIsTodayInOrganizationTimezoneAndHttpShape() throws Exception {
        SummaryReport report = reportService.summary(admin, org, FROM, TO, null, null);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        assertThat(report.asOfDate()).isEqualTo(today);
        assertThat(report.months().get(5).month()).isEqualTo(YearMonth.from(today).atDay(1));
        String token = jwtTokenService.issueAccessToken(admin).token();
        String json =
                mockMvc.perform(
                                get("/api/v1/organizations/" + org + "/reports/summary")
                                        .param("fromDate", FROM.toString())
                                        .param("toDate", TO.toString())
                                        .param("asOfDate", AS_OF.toString())
                                        .header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode node = objectMapper.readTree(json);
        assertThat(node.get("receivablePaise").asLong()).isEqualTo(107_600L);
        assertThat(node.get("months")).hasSize(6);
        assertThat(node.get("months").get(5).get("month").asText()).isEqualTo("2026-06-01");
        assertThat(node.get("businesses").get(0).get("invoicePaise").asLong()).isEqualTo(5_000L);
        String outsiderToken = jwtTokenService.issueAccessToken(outsider).token();
        mockMvc.perform(
                        get("/api/v1/organizations/" + org + "/reports/summary")
                                .param("fromDate", FROM.toString())
                                .param("toDate", TO.toString())
                                .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());
    }

    private UUID post(UUID ledgerId, EntryEventType type, long paise, LocalDate date) {
        return ledgerJournalService
                .postEvent(admin, org, ledgerId, type, paise, date, type.name(), null, "rs-" + UUID.randomUUID())
                .entry()
                .id();
    }

    private UUID account(String code, GlAccountType type, NormalBalance balance) {
        return chartOfAccountsService.createAccount(admin, org, code, "Acct " + code, type, balance, null).id();
    }

    private UUID business(String name) {
        return jdbc.sql(
                        """
                        INSERT INTO app.business (organization_id, name, status)
                        VALUES (:org, :name, 'ACTIVE') RETURNING id
                        """)
                .param("org", org)
                .param("name", name + " " + run)
                .query(UUID.class)
                .single();
    }

    private UUID ledger(
            UUID businessId,
            String name,
            LedgerDirection direction,
            Map<LedgerAccountRole, UUID> accounts,
            UUID primary) {
        Map<String, UUID> roles = new HashMap<>();
        accounts.forEach((role, id) -> roles.put(role.name(), id));
        roles.put(LedgerAccountRole.PRIMARY.name(), primary);
        return ledgerJournalService
                .createLedger(admin, org, businessId, name, null, direction, roles)
                .id();
    }
}
