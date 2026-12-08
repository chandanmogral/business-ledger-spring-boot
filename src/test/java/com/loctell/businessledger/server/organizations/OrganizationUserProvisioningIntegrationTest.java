package com.loctell.businessledger.server.organizations;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.password.PasswordAuthenticationService;
import com.loctell.businessledger.server.identity.password.PasswordChangeService;
import com.loctell.businessledger.server.identity.password.PasswordCredentialRepository;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccessGrantRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.reports.ReportService;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OrganizationUserProvisioningIntegrationTest extends PostgresIntegrationSupport {

    @Autowired OrganizationUserService organizationUserService;
    @Autowired AuthorizationService authorizationService;
    @Autowired PasswordAuthenticationService passwordAuthenticationService;
    @Autowired PasswordChangeService passwordChangeService;
    @Autowired PasswordCredentialRepository passwordCredentialRepository;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired BusinessUserAssignmentRepository assignmentRepository;
    @Autowired LedgerRepository ledgerRepository;
    @Autowired LedgerAccessGrantRepository ledgerAccessGrantRepository;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired ReportService reportService;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired com.loctell.businessledger.server.identity.session.JwtTokenService jwtTokenService;
    @Autowired com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService webAuthnPasskeyService;

    UUID orgAdmin;
    UUID businessAdmin;
    UUID org;
    UUID otherOrg;
    UUID shop;
    UUID warehouse;
    UUID shopLedger;
    UUID shopOtherLedger;
    UUID warehouseLedger;
    String slug;
    String run;

    @BeforeEach
    void seed() {
        run = UUID.randomUUID().toString().substring(0, 8);
        slug = "users-" + run;
        orgAdmin = appUserRepository.insert("org-" + run + "@example.com", "Org Admin", UserStatus.ACTIVE).id();
        businessAdmin = appUserRepository.insert("ba-" + run + "@example.com", "Biz Admin", UserStatus.ACTIVE).id();
        org = organizationRepository.insert("Users " + run, slug, OrganizationStatus.ACTIVE);
        otherOrg = organizationRepository.insert("Other " + run, "other-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(org, orgAdmin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(org, businessAdmin, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        UUID bank = account(GlAccountType.ASSET, NormalBalance.DEBIT, "1000", "Bank");
        UUID ar = account(GlAccountType.ASSET, NormalBalance.DEBIT, "1100", "AR");
        UUID sales = account(GlAccountType.REVENUE, NormalBalance.CREDIT, "4000", "Sales");
        UUID opening = account(GlAccountType.EQUITY, NormalBalance.CREDIT, "3100", "Opening");
        UUID clearing = account(GlAccountType.ASSET, NormalBalance.DEBIT, "1150", "Clearing");
        shop = business("Shop");
        warehouse = business("Warehouse");
        shopLedger = ledger(shop, "Shop main", bank, ar, sales, opening, clearing);
        shopOtherLedger = ledger(shop, "Shop other", bank, ar, sales, opening, clearing);
        warehouseLedger = ledger(warehouse, "Warehouse main", bank, ar, sales, opening, clearing);
        assignmentRepository.assignActive(org, shop, businessAdmin, BusinessRole.BUSINESS_ADMIN);
    }

    @Test
    void orgAdminListsOnlyItsOrganizationAndBusinessAdminSeesManagedAssignments() {
        var created = provision(shop, shopLedger, BusinessRole.LEDGER_VIEWER, "viewer", "Viewer");
        provision(warehouse, warehouseLedger, BusinessRole.LEDGER_LOGGER, "logger", "Logger");
        var orgList = organizationUserService.list(orgAdmin, org);
        assertThat(orgList).extracting(OrganizationUserService.DirectoryUser::username).contains("viewer" + run, "logger" + run);
        assertThatThrownBy(() -> organizationUserService.list(orgAdmin, otherOrg))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        var businessList = organizationUserService.list(businessAdmin, org);
        assertThat(businessList).extracting(OrganizationUserService.DirectoryUser::userId).contains(created.userId());
        assertThat(businessList).extracting(OrganizationUserService.DirectoryUser::username).doesNotContain("logger" + run);
        assertThat(businessList.stream().flatMap(user -> user.assignments().stream()))
                .allMatch(row -> row.businessId().equals(shop));
        assertThatThrownBy(() -> organizationUserService.list(created.userId(), org))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> organizationUserService.provision(
                        businessAdmin, org, command(shop, shopLedger, BusinessRole.LEDGER_VIEWER, "nope", "Nope"), key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void provisionedAccountIsHashedMemberWithSelectedScopeAndDistinctRoles() {
        var viewer = provision(shop, shopLedger, BusinessRole.LEDGER_VIEWER, "viewer", "Ada");
        var logger =
                organizationUserService.provision(
                        orgAdmin,
                        org,
                        new OrganizationUserService.ProvisionCommand(
                                "Lin",
                                "Logger",
                                "9876543210",
                                null,
                                "lin-" + run + "@example.com",
                                "1 Market",
                                null,
                                "Bengaluru",
                                "KA",
                                "560001",
                                "lin" + run,
                                "initial-password-1",
                                List.of(
                                        new OrganizationUserService.AssignmentCommand(
                                                shop, BusinessRole.LEDGER_LOGGER.name(), List.of(shopLedger)),
                                        new OrganizationUserService.AssignmentCommand(
                                                warehouse, BusinessRole.LEDGER_VIEWER.name(), List.of(warehouseLedger)))),
                        key());
        var credential = passwordCredentialRepository.findByUserId(viewer.userId()).orElseThrow();
        assertThat(credential.passwordHash()).doesNotContain("initial-password-1");
        assertThat(credential.passwordHash()).startsWith("$2");
        assertThat(credential.mustChange()).isTrue();
        assertThat(membershipRepository.findActiveMembershipsForUser(viewer.userId()))
                .singleElement()
                .extracting(row -> row.orgRole())
                .isEqualTo(OrgRole.MEMBER);
        var login = passwordAuthenticationService.authenticate("viewer" + run, slug, "initial-password-1");
        assertThat(login.passwordChangeRequired()).isTrue();
        assertThat(passwordCredentialRepository.findByUserId(viewer.userId()).orElseThrow().mustChange()).isTrue();
        assertThat(assignmentRepository.findActiveScoped(org, logger.userId(), shop).orElseThrow().ledgerScope())
                .isEqualTo("SELECTED");
        assertThat(assignmentRepository.findActiveScoped(org, logger.userId(), warehouse).orElseThrow().businessRole())
                .isEqualTo(BusinessRole.LEDGER_VIEWER);
    }

    @Test
    void duplicateIdentityDoesNotResetAndForeignLedgerIsRejected() {
        var created = provision(shop, shopLedger, BusinessRole.LEDGER_VIEWER, "ada", "Ada");
        String hash = passwordCredentialRepository.findByUserId(created.userId()).orElseThrow().passwordHash();
        assertThatThrownBy(() -> provision(shop, shopLedger, BusinessRole.LEDGER_VIEWER, "ada", "Ada"))
                .isInstanceOf(com.loctell.businessledger.server.ledger.LedgerValidationException.class);
        assertThat(passwordCredentialRepository.findByUserId(created.userId()).orElseThrow().passwordHash()).isEqualTo(hash);
        UUID foreign = ledgerRepository.insert(otherOrg);
        assertThatThrownBy(() -> provision(shop, foreign, BusinessRole.LEDGER_VIEWER, "new", "New"))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> provision(shop, warehouseLedger, BusinessRole.LEDGER_LOGGER, "cross", "Cross"))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void selectedScopeBoundsReadPostTransferReportsAndLegacyGrants() {
        var viewer = provision(shop, shopLedger, BusinessRole.LEDGER_VIEWER, "viewer", "View");
        var logger = provision(shop, shopLedger, BusinessRole.LEDGER_LOGGER, "logger", "Log");
        ledgerAccessGrantRepository.grant(
                org, viewer.userId(), shopOtherLedger, com.loctell.businessledger.server.ledgers.domain.LedgerAccessLevel.MANAGER, orgAdmin);
        authorizationService.requireLedgerRead(viewer.userId(), org, shopLedger);
        assertThatThrownBy(() -> authorizationService.requireLedgerRead(viewer.userId(), org, shopOtherLedger))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> authorizationService.requireLedgerPost(viewer.userId(), org, shopLedger))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        String postedKey = key();
        ledgerJournalService.postEvent(
                logger.userId(),
                org,
                shopLedger,
                EntryEventType.INVOICE,
                100L,
                LocalDate.of(2026, 1, 2),
                "Scoped",
                null,
                postedKey);
        assertThatThrownBy(() -> authorizationService.requireLedgerRead(logger.userId(), org, shopOtherLedger))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> ledgerJournalService.postEvent(
                        logger.userId(), org, shopOtherLedger, EntryEventType.INVOICE, 100L, LocalDate.of(2026, 1, 2), "No", null, key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> authorizationService.requireLedgerManage(logger.userId(), org, shopLedger))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThat(ledgerRepository.listVisibleToUser(org, logger.userId(), false)).extracting(row -> row.id()).containsOnly(shopLedger);
        assertThat(reportService.visibleLedgerIdsForExport(logger.userId(), org, List.of())).containsExactly(shopLedger);
        assertThat(reportService.overview(logger.userId(), org, List.of()).ledgers()).extracting(row -> row.ledgerId()).containsOnly(shopLedger);
        ledgerJournalService.ledgerHistory(logger.userId(), org, shopLedger, null, null, null, 0, 20);
        assertThatThrownBy(() -> ledgerJournalService.ledgerHistory(logger.userId(), org, shopOtherLedger, null, null, null, 0, 20))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> reportService.searchEntries(
                        logger.userId(), org, null, null, shopOtherLedger, List.of(), null, null, 0, 20))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        var status = ledgerJournalService.lookupIdempotencyWriteStatus(logger.userId(), org, postedKey);
        assertThat(status.status()).isEqualTo("committed");
        assertThat(ledgerJournalService.lookupIdempotencyWriteStatus(viewer.userId(), org, postedKey).ledgerId()).isEqualTo(shopLedger);
        assertThat(ledgerJournalService.lookupIdempotencyWriteStatus(logger.userId(), org, key()).status()).isEqualTo("unknown");

        UUID legacy = appUserRepository.insert("legacy-" + run + "@example.com", "Legacy", UserStatus.ACTIVE).id();
        membershipRepository.insert(org, legacy, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        assignmentRepository.assignActive(org, shop, legacy, BusinessRole.LEDGER_VIEWER);
        assertThat(ledgerRepository.listVisibleToUser(org, legacy, false))
                .extracting(row -> row.id())
                .contains(shopLedger, shopOtherLedger);
    }

    @Test
    void passwordChangeClearsMustChangeAndPasskeyOptionsStayAvailable() throws Exception {
        var created = provision(shop, shopLedger, BusinessRole.LEDGER_VIEWER, "ada", "Ada");
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(
                        new com.loctell.businessledger.server.shared.security.AuthenticatedUser(created.userId()), null, List.of()));
        passwordChangeService.changePassword("initial-password-1", "replacement-password", null, null);
        assertThat(passwordCredentialRepository.findByUserId(created.userId()).orElseThrow().mustChange()).isFalse();
        SecurityContextHolder.clearContext();
        assertThat(webAuthnPasskeyService.beginAuthentication("http://127.0.0.1:8080")).containsKey("publicKey");
    }

    @Test
    void createResponseOmitsPasswordEvenWhenConfirmPasswordIsSubmitted() throws Exception {
        String body =
                """
                {"firstName":"Ada","lastName":"Lovelace","phonePrimary":"9876543210","email":"ada-%s@example.com",
                 "addressLine1":"1 Market","city":"Bengaluru","stateRegion":"KA","postalCode":"560001",
                 "username":"ada%s","password":"initial-password-1","confirmPassword":"initial-password-1",
                 "assignments":[{"businessId":"%s","role":"LEDGER_VIEWER","ledgerIds":["%s"]}]}
                """
                        .formatted(run, run, shop, shopLedger);
        String token = jwtTokenService.issueAccessToken(orgAdmin).token();
        String json =
                mockMvc.perform(
                                post("/api/v1/organizations/" + org + "/users")
                                        .header("Authorization", "Bearer " + token)
                                        .header("Idempotency-Key", key())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(json).doesNotContain("initial-password-1").doesNotContain("confirmPassword").doesNotContain("$2");
        var parsed = objectMapper.readTree(json);
        assertThat(parsed.get("passwordChangeRequired").asBoolean()).isTrue();
        assertThat(parsed.get("organizationSlug").asText()).isEqualTo(slug);
        SecurityContextHolder.clearContext();
    }

    private String lastKey;

    private OrganizationUserService.ProvisionedUser provision(
            UUID businessId, UUID ledgerId, BusinessRole role, String username, String firstName) {
        return organizationUserService.provision(
                orgAdmin, org, command(businessId, ledgerId, role, username, firstName), key());
    }

    private OrganizationUserService.ProvisionCommand command(
            UUID businessId, UUID ledgerId, BusinessRole role, String username, String firstName) {
        return new OrganizationUserService.ProvisionCommand(
                firstName,
                "User",
                "9876543210",
                null,
                username + "-" + run + "@example.com",
                "1 Market",
                null,
                "Bengaluru",
                "KA",
                "560001",
                username + run,
                "initial-password-1",
                List.of(new OrganizationUserService.AssignmentCommand(businessId, role.name(), List.of(ledgerId))));
    }

    private String key() {
        lastKey = "user-" + UUID.randomUUID().toString().replace("-", "");
        return lastKey;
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

    private UUID ledger(UUID businessId, String name, UUID bank, UUID ar, UUID sales, UUID opening, UUID clearing) {
        return ledgerJournalService
                .createLedger(
                        orgAdmin,
                        org,
                        businessId,
                        name + " " + run,
                        null,
                        LedgerDirection.RECEIVABLE,
                        bank,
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

    private UUID account(GlAccountType type, NormalBalance balance, String code, String name) {
        return chartOfAccountsService
                .createAccount(orgAdmin, org, code + run.substring(0, 4), name + run, type, balance, null)
                .id();
    }
}
