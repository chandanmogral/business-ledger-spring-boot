package com.loctell.businessledger.server.reports.export;

import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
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
import com.loctell.businessledger.server.reports.export.persistence.ReportExportJobRepository;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportLedgerScopeRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class ReportExportBusinessScopeIntegrationTest extends PostgresIntegrationSupport {

    private static final String SHOP_LEDGER = "Shop Counter Books";
    private static final String WAREHOUSE_LEDGER = "Warehouse Hidden Books";
    private static final String SHOP_REFERENCE = "ONLY-SHOP-ROW";
    private static final String WAREHOUSE_REFERENCE = "SECRET-WAREHOUSE-ROW";
    private static final long SHOP_PAISE = 11_101L;
    private static final long WAREHOUSE_PAISE = 22_202L;

    @Autowired ReportExportService exportService;
    @Autowired ReportExportProcessor exportProcessor;
    @Autowired ReportExportJobRepository jobRepository;
    @Autowired ReportExportLedgerScopeRepository ledgerScopeRepository;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired BusinessRepository businessRepository;
    @Autowired BusinessUserAssignmentRepository assignmentRepository;

    UUID orgId;
    UUID admin;
    UUID reader;
    UUID narrow;
    UUID shopBusinessId;
    UUID warehouseBusinessId;
    UUID shopLedgerId;
    UUID warehouseLedgerId;
    LocalDate day;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("scope-ad-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        reader = appUserRepository.insert("scope-rd-" + run + "@example.com", "Reader", UserStatus.ACTIVE).id();
        narrow = appUserRepository.insert("scope-nw-" + run + "@example.com", "Narrow", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("Scope " + run, "scope-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, reader, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, narrow, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        shopBusinessId = businessRepository.insert(orgId, "Shop Counter");
        warehouseBusinessId = businessRepository.insert(orgId, "Warehouse Hidden");
        assignmentRepository.assignActive(orgId, shopBusinessId, reader, BusinessRole.LEDGER_VIEWER);
        assignmentRepository.assignActive(orgId, warehouseBusinessId, reader, BusinessRole.LEDGER_VIEWER);
        assignmentRepository.assignActive(orgId, shopBusinessId, narrow, BusinessRole.LEDGER_VIEWER);
        shopLedgerId = seedReceivable(SHOP_LEDGER, "1000", "1100", "4000", "3100", "1150", shopBusinessId);
        warehouseLedgerId = seedReceivable(WAREHOUSE_LEDGER, "1010", "1110", "4010", "3110", "1160", warehouseBusinessId);
        day = LocalDate.of(2026, 3, 2);
        ledgerJournalService.postEvent(
                admin, orgId, shopLedgerId, EntryEventType.INVOICE, SHOP_PAISE, day, "shop sale", SHOP_REFERENCE, "shop-" + run);
        ledgerJournalService.postEvent(
                admin,
                orgId,
                warehouseLedgerId,
                EntryEventType.INVOICE,
                WAREHOUSE_PAISE,
                day,
                "warehouse sale",
                WAREHOUSE_REFERENCE,
                "ware-" + run);
    }

    @Test
    void selectedBusinessOverviewAndSearchContainOnlyThatBusiness() throws Exception {
        var overview =
                exportService.createJob(
                        reader,
                        orgId,
                        ReportExportType.OVERVIEW,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(null, null, null, null, null, List.of(shopBusinessId)),
                        "shop-ov-" + UUID.randomUUID());
        drain(overview.id());
        String overviewCsv = csv(reader, overview.id());
        assertThat(overviewCsv).contains(SHOP_LEDGER).contains(Long.toString(SHOP_PAISE));
        assertThat(overviewCsv).doesNotContain(WAREHOUSE_LEDGER).doesNotContain(Long.toString(WAREHOUSE_PAISE));
        assertThat(ledgerScopeRepository.findLedgerIds(overview.id())).containsExactly(shopLedgerId);

        var search =
                exportService.createJob(
                        reader,
                        orgId,
                        ReportExportType.ENTRY_SEARCH,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(day, day, null, null, null, List.of(shopBusinessId)),
                        "shop-search-" + UUID.randomUUID());
        drain(search.id());
        String searchCsv = csv(reader, search.id());
        assertThat(searchCsv).contains(SHOP_REFERENCE);
        assertThat(searchCsv).doesNotContain(WAREHOUSE_REFERENCE).doesNotContain(WAREHOUSE_LEDGER);
        assertThat(ledgerScopeRepository.findLedgerIds(search.id())).containsExactly(shopLedgerId);
    }

    @Test
    void outOfScopeBusinessIsDeniedWithoutNamesCountsOrAmounts() {
        assertThatThrownBy(
                        () ->
                                exportService.createJob(
                                        narrow,
                                        orgId,
                                        ReportExportType.OVERVIEW,
                                        ReportExportFormat.CSV,
                                        new ReportExportParameters(null, null, null, null, null, List.of(warehouseBusinessId)),
                                        "denied-" + UUID.randomUUID()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class)
                .hasMessage("Forbidden")
                .hasMessageNotContaining(WAREHOUSE_LEDGER)
                .hasMessageNotContaining("Warehouse Hidden")
                .hasMessageNotContaining(Long.toString(WAREHOUSE_PAISE))
                .hasMessageNotContaining("1");
    }

    @Test
    void revokingBusinessAssignmentDeniesCompletedExportStatusAndDownload() throws Exception {
        var job =
                exportService.createJob(
                        reader,
                        orgId,
                        ReportExportType.OVERVIEW,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(null, null, null, null, null, List.of(shopBusinessId)),
                        "revoke-" + UUID.randomUUID());
        drain(job.id());
        assertThat(exportService.getJob(reader, orgId, job.id()).status()).isEqualTo(ReportExportStatus.COMPLETED);

        assertThat(assignmentRepository.revokeActiveAssignment(orgId, shopBusinessId, reader)).isTrue();

        assertThatThrownBy(() -> exportService.getJob(reader, orgId, job.id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class)
                .hasMessage("Forbidden")
                .hasMessageNotContaining(SHOP_LEDGER)
                .hasMessageNotContaining(WAREHOUSE_LEDGER);
        assertThatThrownBy(() -> exportService.openDownload(reader, orgId, job.id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class)
                .hasMessage("Forbidden");

        String adminCsv = csv(admin, job.id());
        assertThat(adminCsv).contains(SHOP_LEDGER);
        assertThat(adminCsv).doesNotContain(WAREHOUSE_LEDGER);
    }

    private String csv(UUID caller, UUID jobId) throws Exception {
        try (var in = exportService.openDownload(caller, orgId, jobId).stream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void drain(UUID jobId) {
        for (int i = 0; i < 20; i++) {
            exportProcessor.processSingleJob();
            var row = jobRepository.findByOrganizationAndId(orgId, jobId).orElseThrow();
            if (row.status() == ReportExportStatus.COMPLETED || row.status() == ReportExportStatus.FAILED) {
                assertThat(row.status()).isEqualTo(ReportExportStatus.COMPLETED);
                return;
            }
        }
        throw new AssertionError("export did not finish: " + jobId);
    }

    private UUID seedReceivable(
            String displayName, String bankCode, String primaryCode, String salesCode, String openingCode, String clearingCode, UUID businessId) {
        var bank = account(bankCode, "Bank " + bankCode, GlAccountType.ASSET, NormalBalance.DEBIT);
        var primary = account(primaryCode, "AR " + primaryCode, GlAccountType.ASSET, NormalBalance.DEBIT);
        var sales = account(salesCode, "Sales " + salesCode, GlAccountType.REVENUE, NormalBalance.CREDIT);
        var opening = account(openingCode, "Open " + openingCode, GlAccountType.EQUITY, NormalBalance.CREDIT);
        var clearing = account(clearingCode, "Clear " + clearingCode, GlAccountType.ASSET, NormalBalance.DEBIT);
        return ledgerJournalService
                .createLedger(
                        admin,
                        orgId,
                        businessId,
                        displayName,
                        displayName,
                        LedgerDirection.RECEIVABLE,
                        bank.id(),
                        Map.of(
                                LedgerAccountRole.PRIMARY.name(),
                                primary.id(),
                                LedgerAccountRole.SALES.name(),
                                sales.id(),
                                LedgerAccountRole.OPENING_BALANCE.name(),
                                opening.id(),
                                LedgerAccountRole.CLEARING.name(),
                                clearing.id()))
                .id();
    }

    private com.loctell.businessledger.server.ledger.domain.GlAccount account(
            String code, String name, GlAccountType type, NormalBalance balance) {
        return chartOfAccountsService.createAccount(admin, orgId, code, name, type, balance, null);
    }
}
