package com.loctell.businessledger.server.reports.export;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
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
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "business-ledger.report-exports.max-export-rows=12")
class ReportExportStreamingIntegrationTest extends PostgresIntegrationSupport {

    @Autowired ReportExportService exportService;
    @Autowired ReportExportProcessor exportProcessor;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;

    @Test
    void entrySearchExportStreamsMultiplePagesAndCapsRows() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 8);
        UUID admin = appUserRepository.insert("str-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        UUID orgId = organizationRepository.insert("Str " + run, "str-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        var bank =
                chartOfAccountsService.createAccount(
                        admin,
                        orgId,
                        "1000",
                        "Bank",
                        GlAccountType.ASSET,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                        null);
        var ar =
                chartOfAccountsService.createAccount(
                        admin,
                        orgId,
                        "1100",
                        "AR",
                        GlAccountType.ASSET,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                        null);
        var sales =
                chartOfAccountsService.createAccount(
                        admin,
                        orgId,
                        "4000",
                        "Sales",
                        GlAccountType.REVENUE,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                        null);
        var opening =
                chartOfAccountsService.createAccount(
                        admin,
                        orgId,
                        "3100",
                        "Open",
                        GlAccountType.EQUITY,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                        null);
        var clearing =
                chartOfAccountsService.createAccount(
                        admin,
                        orgId,
                        "1150",
                        "Clear",
                        GlAccountType.ASSET,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                        null);
        UUID ledgerId =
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
        LocalDate d = LocalDate.of(2025, 10, 1);
        for (int i = 0; i < 20; i++) {
            ledgerJournalService.postEvent(
                    admin,
                    orgId,
                    ledgerId,
                    EntryEventType.INVOICE,
                    100L + i,
                    d,
                    "bulk",
                    "STR-" + i,
                    "st-" + i + "-" + run);
        }
        var job =
                exportService.createJob(
                        admin,
                        orgId,
                        ReportExportType.ENTRY_SEARCH,
                        ReportExportFormat.CSV,
                        new ReportExportParameters(d, d, ledgerId, null, "STR-"),
                        "stream-" + run);
        for (int i = 0; i < 20; i++) {
            exportProcessor.processSingleJob();
            var status = exportService.getJob(admin, orgId, job.id()).status();
            if (status == ReportExportStatus.COMPLETED || status == ReportExportStatus.FAILED) {
                break;
            }
        }
        var completed = exportService.getJob(admin, orgId, job.id());
        assertThat(completed.status()).isEqualTo(ReportExportStatus.COMPLETED);
        assertThat(completed.rowCount()).isEqualTo(12);
        try (var in = exportService.openDownload(admin, orgId, job.id()).stream();
                var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            long lines = reader.lines().count();
            assertThat(lines).isEqualTo(13);
        }
    }
}