package com.loctell.businessledger.server.organizations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.business.BusinessAssignmentService;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.session.JwtTokenService;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 3E: org-scoped replacement of a member's selected ledgers after provisioning. */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LedgerAccessReplacementIntegrationTest extends PostgresIntegrationSupport {

    @Autowired OrganizationUserService organizationUserService;
    @Autowired AuthorizationService authorizationService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired BusinessUserAssignmentRepository assignmentRepository;
    @Autowired BusinessAssignmentService businessAssignmentService;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired JwtTokenService jwtTokenService;
    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcClient jdbc;

    String run;
    UUID org;
    UUID otherOrg;
    UUID orgAdmin;
    UUID businessAdmin;
    UUID otherOrgAdmin;
    UUID shop;
    UUID warehouse;
    UUID shopLedger;
    UUID shopOtherLedger;
    UUID warehouseLedger;
    UUID otherOrgLedger;
    UUID member;

    @BeforeEach
    void seed() {
        run = UUID.randomUUID().toString().substring(0, 8);
        orgAdmin = user("la-org-" + run, "Org Admin");
        businessAdmin = user("la-ba-" + run, "Biz Admin");
        otherOrgAdmin = user("la-oth-" + run, "Other Admin");
        org = organizationRepository.insert("LA " + run, "la-" + run, OrganizationStatus.ACTIVE);
        otherOrg = organizationRepository.insert("LA other " + run, "la-o-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(org, orgAdmin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(org, businessAdmin, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(otherOrg, otherOrgAdmin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        shop = business(org, "Shop");
        warehouse = business(org, "Warehouse");
        shopLedger = ledger(orgAdmin, org, shop, "Shop main");
        shopOtherLedger = ledger(orgAdmin, org, shop, "Shop other");
        warehouseLedger = ledger(orgAdmin, org, warehouse, "Warehouse main");
        otherOrgLedger = ledger(otherOrgAdmin, otherOrg, business(otherOrg, "Foreign"), "Foreign main");
        assignmentRepository.assignActive(org, shop, businessAdmin, BusinessRole.BUSINESS_ADMIN);
        member = user("la-mem-" + run, "Member");
        membershipRepository.insert(org, member, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        assignmentRepository.assignSelected(org, shop, member, BusinessRole.LEDGER_LOGGER, List.of(shopLedger));
        assignmentRepository.assignSelected(org, warehouse, member, BusinessRole.LEDGER_VIEWER, List.of(warehouseLedger));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void replacementIsExactAuditedAndRevokesImmediately() {
        authorizationService.requireLedgerPost(member, org, shopLedger);
        var result = replace(orgAdmin, member, shop, List.of(shopOtherLedger), key());
        assertThat(result.ledgerScope()).isEqualTo("SELECTED");
        assertThat(result.role()).isEqualTo("LEDGER_LOGGER");
        assertThat(result.ledgerIds()).containsExactly(shopOtherLedger);
        assertThatThrownBy(() -> authorizationService.requireLedgerRead(member, org, shopLedger))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        authorizationService.requireLedgerPost(member, org, shopOtherLedger);
        // Other businesses are untouched.
        authorizationService.requireLedgerRead(member, org, warehouseLedger);
        assertThat(audits("LEDGER_ACCESS_REPLACED")).isEqualTo(1);
        var both = replace(orgAdmin, member, shop, List.of(shopLedger, shopOtherLedger, shopLedger), key());
        assertThat(both.ledgerIds()).containsExactlyInAnyOrder(shopLedger, shopOtherLedger);
        authorizationService.requireLedgerRead(member, org, shopLedger);
        assertThat(audits("LEDGER_ACCESS_REPLACED")).isEqualTo(2);
        replace(orgAdmin, member, shop, List.of(shopOtherLedger, shopLedger), key());
        assertThat(audits("LEDGER_ACCESS_REPLACED")).as("no-op replacement is not audited").isEqualTo(2);
    }

    @Test
    void businessAdminIsLimitedToManagedBusinessAndNonAdminAssignments() {
        var result = replace(businessAdmin, member, shop, List.of(shopOtherLedger), key());
        assertThat(result.ledgerIds()).containsExactly(shopOtherLedger);
        assertThatThrownBy(() -> replace(businessAdmin, member, warehouse, List.of(warehouseLedger), key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> replace(businessAdmin, businessAdmin, shop, List.of(shopLedger), key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> replace(member, member, shop, List.of(shopLedger, shopOtherLedger), key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> replace(otherOrgAdmin, member, shop, List.of(shopLedger), key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void ledgersMustBelongToTheSameOrganizationAndBusiness() {
        assertThatThrownBy(() -> replace(orgAdmin, member, shop, List.of(warehouseLedger), key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> replace(orgAdmin, member, shop, List.of(otherOrgLedger), key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> replace(orgAdmin, member, shop, List.of(UUID.randomUUID()), key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> replace(orgAdmin, member, shop, List.of(), key()))
                .isInstanceOf(LedgerValidationException.class);
        UUID stranger = user("la-str-" + run, "Stranger");
        assertThatThrownBy(() -> replace(orgAdmin, stranger, shop, List.of(shopLedger), key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        UUID unassigned = user("la-un-" + run, "Unassigned");
        membershipRepository.insert(org, unassigned, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        assertThatThrownBy(() -> replace(orgAdmin, unassigned, shop, List.of(shopLedger), key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThat(assignmentRepository.listSelectedLedgers(org, member, shop)).containsExactly(shopLedger);
        assertThat(audits("LEDGER_ACCESS_REPLACED")).isZero();
    }

    @Test
    void reassigningARevokedMemberStartsAgainWithAllLedgers() {
        assertThat(assignmentRepository.findActiveScoped(org, member, shop).orElseThrow().ledgerScope())
                .isEqualTo("SELECTED");
        businessAssignmentService.revoke(orgAdmin, org, shop, member, "Test revoke");
        assertThat(assignmentRepository.findActiveScoped(org, member, shop)).isEmpty();

        businessAssignmentService.assign(orgAdmin, org, shop, member, BusinessRole.LEDGER_LOGGER);

        var scoped = assignmentRepository.findActiveScoped(org, member, shop).orElseThrow();
        assertThat(scoped.ledgerScope()).isEqualTo("ALL");
        assertThat(scoped.businessRole()).isEqualTo(BusinessRole.LEDGER_LOGGER);
        assertThat(assignmentRepository.listSelectedLedgers(org, member, shop)).isEmpty();
        assertThat(jdbc.sql(
                                """
                                SELECT COUNT(*) FROM app.business_assignment_ledger
                                WHERE organization_id = :org AND business_id = :shop AND user_id = :member
                                """)
                        .param("org", org)
                        .param("shop", shop)
                        .param("member", member)
                        .query(Long.class)
                        .single())
                .as("no leftover ledger rows from before the revocation")
                .isZero();
        authorizationService.requireLedgerPost(member, org, shopLedger);
        authorizationService.requireLedgerPost(member, org, shopOtherLedger);
    }

    @Test
    void anActiveAssignmentKeepsItsLedgerScopeWhenItsRoleChanges() {
        assertThat(assignmentRepository.assignActive(org, warehouse, member, BusinessRole.LEDGER_LOGGER))
                .isTrue();
        var scoped = assignmentRepository.findActiveScoped(org, member, warehouse).orElseThrow();
        assertThat(scoped.ledgerScope()).isEqualTo("SELECTED");
        assertThat(scoped.businessRole()).isEqualTo(BusinessRole.LEDGER_LOGGER);
        assertThat(assignmentRepository.listSelectedLedgers(org, member, warehouse))
                .containsExactly(warehouseLedger);
    }

    @Test
    void aFreshAssignmentHasAllLedgers() {
        UUID fresh = user("la-new-" + run, "Fresh");
        membershipRepository.insert(org, fresh, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        businessAssignmentService.assign(orgAdmin, org, shop, fresh, BusinessRole.LEDGER_VIEWER);
        assertThat(assignmentRepository.findActiveScoped(org, fresh, shop).orElseThrow().ledgerScope())
                .isEqualTo("ALL");
        assertThat(assignmentRepository.listSelectedLedgers(org, fresh, shop)).isEmpty();
    }

    @Test
    void allScopeIsNarrowedNeverWidened() {
        UUID wide = user("la-all-" + run, "Wide");
        membershipRepository.insert(org, wide, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        assignmentRepository.assignActive(org, shop, wide, BusinessRole.LEDGER_VIEWER);
        authorizationService.requireLedgerRead(wide, org, shopOtherLedger);
        var result = replace(orgAdmin, wide, shop, List.of(shopLedger), key());
        assertThat(result.ledgerScope()).isEqualTo("SELECTED");
        assertThatThrownBy(() -> authorizationService.requireLedgerRead(wide, org, shopOtherLedger))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void idempotentReplayAndConflict() {
        String key = key();
        var first = replace(orgAdmin, member, shop, List.of(shopOtherLedger), key);
        var replay = replace(orgAdmin, member, shop, List.of(shopOtherLedger), key);
        assertThat(replay).isEqualTo(first);
        assertThat(audits("LEDGER_ACCESS_REPLACED")).isEqualTo(1);
        assertThatThrownBy(() -> replace(orgAdmin, member, shop, List.of(shopLedger), key))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThat(assignmentRepository.listSelectedLedgers(org, member, shop)).containsExactly(shopOtherLedger);
    }

    @Test
    void httpPutRequiresKeyAndReturnsAssignment() throws Exception {
        String token = jwtTokenService.issueAccessToken(orgAdmin).token();
        String path = "/api/v1/organizations/" + org + "/users/" + member + "/assignments/" + shop + "/ledgers";
        String body = "{\"ledgerIds\":[\"" + shopOtherLedger + "\"]}";
        mockMvc.perform(put(path).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put(path).header("Authorization", "Bearer " + token).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ledgerIds\":[]}"))
                .andExpect(status().isBadRequest());
        String json =
                mockMvc.perform(put(path).header("Authorization", "Bearer " + token).header("Idempotency-Key", key())
                                .contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode node = objectMapper.readTree(json);
        assertThat(node.get("ledgerScope").asText()).isEqualTo("SELECTED");
        assertThat(node.get("ledgerIds").get(0).asText()).isEqualTo(shopOtherLedger.toString());
        String memberToken = jwtTokenService.issueAccessToken(member).token();
        mockMvc.perform(put(path).header("Authorization", "Bearer " + memberToken).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
    }

    private OrganizationUserService.DirectoryAssignment replace(
            UUID caller, UUID target, UUID businessId, List<UUID> ledgers, String key) {
        return organizationUserService.replaceLedgerAccess(caller, org, target, businessId, ledgers, key);
    }

    private int audits(String action) {
        return jdbc.sql("SELECT COUNT(*) FROM app.audit_event WHERE organization_id = :o AND action = :a")
                .param("o", org)
                .param("a", action)
                .query(Integer.class)
                .single();
    }

    private static String key() {
        return "la-" + UUID.randomUUID().toString().replace("-", "");
    }

    private UUID user(String prefix, String name) {
        return appUserRepository.insert(prefix + "@example.com", name, UserStatus.ACTIVE).id();
    }

    private UUID business(UUID organizationId, String name) {
        return jdbc.sql(
                        """
                        INSERT INTO app.business (organization_id, name, status)
                        VALUES (:org, :name, 'ACTIVE') RETURNING id
                        """)
                .param("org", organizationId)
                .param("name", name + " " + run)
                .query(UUID.class)
                .single();
    }

    private UUID ledger(UUID admin, UUID organizationId, UUID businessId, String name) {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        UUID ar = account(admin, organizationId, GlAccountType.ASSET, NormalBalance.DEBIT, "11" + suffix, "AR");
        UUID sales = account(admin, organizationId, GlAccountType.REVENUE, NormalBalance.CREDIT, "40" + suffix, "Sales");
        UUID opening = account(admin, organizationId, GlAccountType.EQUITY, NormalBalance.CREDIT, "31" + suffix, "Open");
        UUID clearing = account(admin, organizationId, GlAccountType.ASSET, NormalBalance.DEBIT, "15" + suffix, "Clear");
        return ledgerJournalService
                .createLedger(
                        admin,
                        organizationId,
                        businessId,
                        name + " " + run,
                        null,
                        LedgerDirection.RECEIVABLE,
                        Map.of(
                                LedgerAccountRole.PRIMARY.name(), ar,
                                LedgerAccountRole.SALES.name(), sales,
                                LedgerAccountRole.OPENING_BALANCE.name(), opening,
                                LedgerAccountRole.CLEARING.name(), clearing))
                .id();
    }

    private UUID account(UUID admin, UUID organizationId, GlAccountType type, NormalBalance balance, String code, String name) {
        return chartOfAccountsService.createAccount(admin, organizationId, code, name, type, balance, null).id();
    }
}
