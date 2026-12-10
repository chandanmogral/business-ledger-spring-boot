package com.loctell.businessledger.server.ledgers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.session.JwtTokenService;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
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
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 3C: ledger entry detail carries creator, posted time, reversal reason and account names. */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LedgerEntryDetailIntegrationTest extends PostgresIntegrationSupport {

    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired LedgerAccessGrantRepository ledgerAccessGrantRepository;
    @Autowired JwtTokenService jwtTokenService;
    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    UUID orgId;
    UUID otherOrgId;
    UUID admin;
    UUID viewer;
    UUID outsider;
    UUID ledgerId;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("ed-admin-" + run + "@example.com", "Asha Admin", UserStatus.ACTIVE).id();
        viewer = appUserRepository.insert("ed-view-" + run + "@example.com", "Vik Viewer", UserStatus.ACTIVE).id();
        outsider = appUserRepository.insert("ed-out-" + run + "@example.com", "Oscar Out", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("ED " + run, "ed-" + run, OrganizationStatus.ACTIVE);
        otherOrgId = organizationRepository.insert("ED other " + run, "ed-o-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, viewer, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(otherOrgId, outsider, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        UUID ar = account("1100", "Trade receivables", GlAccountType.ASSET, NormalBalance.DEBIT);
        UUID sales = account("4000", "Sales income", GlAccountType.REVENUE, NormalBalance.CREDIT);
        UUID opening = account("3100", "Opening equity", GlAccountType.EQUITY, NormalBalance.CREDIT);
        UUID clearing = account("1150", "Clearing", GlAccountType.ASSET, NormalBalance.DEBIT);
        ledgerId =
                ledgerJournalService
                        .createLedger(
                                admin,
                                orgId,
                                "Customer AR",
                                null,
                                LedgerDirection.RECEIVABLE,
                                Map.of(
                                        LedgerAccountRole.PRIMARY.name(), ar,
                                        LedgerAccountRole.SALES.name(), sales,
                                        LedgerAccountRole.OPENING_BALANCE.name(), opening,
                                        LedgerAccountRole.CLEARING.name(), clearing))
                        .id();
        ledgerAccessGrantRepository.grant(orgId, viewer, ledgerId, LedgerAccessLevel.VIEWER, admin);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void entryDetailAndHistoryExposeCreatorPostedAtReasonAndAccountNames() throws Exception {
        var posted =
                ledgerJournalService.postEvent(
                        admin,
                        orgId,
                        ledgerId,
                        EntryEventType.INVOICE,
                        12_500L,
                        LocalDate.of(2025, 1, 15),
                        "Invoice 7",
                        "INV-7",
                        "ed-post-" + UUID.randomUUID());
        var reversal =
                ledgerJournalService.reverseLedgerEntry(
                        admin,
                        orgId,
                        ledgerId,
                        posted.entry().id(),
                        "Undo invoice 7",
                        null,
                        "Duplicate invoice",
                        "ed-rev-" + UUID.randomUUID());

        JsonNode original = getJson(viewer, "/entries/" + posted.entry().id());
        assertThat(original.get("createdByUserId").asText()).isEqualTo(admin.toString());
        assertThat(original.get("createdByDisplayName").asText()).isEqualTo("Asha Admin");
        assertThat(original.get("postedByDisplayName").asText()).isEqualTo("Asha Admin");
        assertThat(original.get("entryDate").asText()).isEqualTo("2025-01-15");
        Instant postedAt = Instant.parse(original.get("postedAt").asText());
        assertThat(postedAt).isAfter(Instant.parse("2025-01-16T00:00:00Z"));
        assertThat(original.hasNonNull("createdAt")).isTrue();
        assertThat(original.get("reversedByEntryId").asText()).isEqualTo(reversal.entry().id().toString());
        assertThat(original.get("reversalReason").asText()).isEqualTo("Duplicate invoice");
        assertThat(original.toString()).doesNotContain("@example.com");
        JsonNode lines = original.get("lines");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).get("accountName").asText()).isEqualTo("Trade receivables");
        assertThat(lines.get(0).get("accountCode").asText()).isEqualTo("1100");
        assertThat(lines.get(1).get("accountName").asText()).isEqualTo("Sales income");

        JsonNode reversalJson = getJson(viewer, "/entries/" + reversal.entry().id());
        assertThat(reversalJson.get("reversesEntryId").asText()).isEqualTo(posted.entry().id().toString());
        assertThat(reversalJson.get("reversalReason").asText()).isEqualTo("Duplicate invoice");

        JsonNode history = getJson(viewer, "/entries?page=0&size=10");
        assertThat(history.get("entries")).hasSize(2);
        for (JsonNode entry : history.get("entries")) {
            assertThat(entry.get("createdByDisplayName").asText()).isEqualTo("Asha Admin");
            assertThat(entry.get("lines").get(0).hasNonNull("accountName")).isTrue();
        }
    }

    @Test
    void unreversedEntryHasNoReasonAndOtherOrganizationCannotReadIt() throws Exception {
        var posted =
                ledgerJournalService.postEvent(
                        admin,
                        orgId,
                        ledgerId,
                        EntryEventType.RECEIPT,
                        2_000L,
                        LocalDate.of(2025, 2, 1),
                        "Receipt",
                        null,
                        "ed-r-" + UUID.randomUUID());
        JsonNode json = getJson(admin, "/entries/" + posted.entry().id());
        assertThat(json.get("reversalReason").isNull()).isTrue();
        String token = jwtTokenService.issueAccessToken(outsider).token();
        mockMvc.perform(
                        get("/api/v1/organizations/" + orgId + "/ledgers/" + ledgerId + "/entries/" + posted.entry().id())
                                .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        get("/api/v1/organizations/" + otherOrgId + "/ledgers/" + ledgerId + "/entries/"
                                        + posted.entry().id())
                                .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    private JsonNode getJson(UUID user, String path) throws Exception {
        String token = jwtTokenService.issueAccessToken(user).token();
        String json =
                mockMvc.perform(
                                get("/api/v1/organizations/" + orgId + "/ledgers/" + ledgerId + path)
                                        .header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return objectMapper.readTree(json);
    }

    private UUID account(String code, String name, GlAccountType type, NormalBalance balance) {
        return chartOfAccountsService.createAccount(admin, orgId, code, name, type, balance, null).id();
    }
}
