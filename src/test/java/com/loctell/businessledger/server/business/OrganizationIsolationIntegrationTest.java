package com.loctell.businessledger.server.business;

import com.loctell.businessledger.server.business.domain.BusinessStatus;
import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OrganizationIsolationIntegrationTest extends PostgresIntegrationSupport {

    @Autowired MockMvc mockMvc;
    @Autowired AccessContextService accessContextService;
    @Autowired AuthorizationService authorizationService;
    @Autowired BusinessRepository businessRepository;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired LedgerRepository ledgerRepository;
    @Autowired SessionTokenService sessionTokenService;
    @Autowired JdbcClient jdbc;

    UUID orgA;
    UUID orgB;
    UUID adminA;
    UUID dualUser;
    UUID noAccessUser;
    UUID ledgerA;
    UUID ledgerB;
    UUID businessA;
    UUID businessB;
    UUID archivedBusinessA;
    String adminAToken;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        orgA = organizationRepository.insert("Isolation A " + run, "iso-a-" + run, OrganizationStatus.ACTIVE);
        orgB = organizationRepository.insert("Isolation B " + run, "iso-b-" + run, OrganizationStatus.ACTIVE);
        adminA = appUserRepository.insert("admin-a-" + run + "@example.com", "Admin A", UserStatus.ACTIVE).id();
        dualUser = appUserRepository.insert("dual-" + run + "@example.com", "Dual", UserStatus.ACTIVE).id();
        noAccessUser =
                appUserRepository.insert("stranger-" + run + "@example.com", "Stranger", UserStatus.ACTIVE).id();
        membershipRepository.insert(orgA, adminA, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgA, dualUser, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgB, dualUser, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        ledgerA = ledgerRepository.insert(orgA);
        ledgerB = ledgerRepository.insert(orgB);
        UUID archivedLedger = ledgerRepository.insert(orgA);
        businessA = ledgerRepository.findByOrganizationAndId(orgA, ledgerA).orElseThrow().businessId();
        businessB = ledgerRepository.findByOrganizationAndId(orgB, ledgerB).orElseThrow().businessId();
        archivedBusinessA =
                ledgerRepository.findByOrganizationAndId(orgA, archivedLedger).orElseThrow().businessId();
        jdbc.sql("UPDATE app.business SET status = 'ARCHIVED' WHERE id = :id")
                .param("id", archivedBusinessA)
                .update();
        adminAToken = sessionTokenService.issueForUser(adminA).accessToken();
    }

    @Test
    void orgAdminASeesOnlyOrgABusinessesInAccessContext() {
        var ctx = accessContextService.buildForUser(adminA);
        assertThat(ctx.organizations()).hasSize(1);
        var orgCtx = ctx.organizations().get(0);
        assertThat(orgCtx.organizationId()).isEqualTo(orgA);
        Set<UUID> businessIds =
                orgCtx.businesses().stream()
                        .map(AccessContextService.BusinessAccessView::businessId)
                        .collect(Collectors.toSet());
        assertThat(businessIds).contains(businessA);
        assertThat(businessIds).doesNotContain(businessB);
        assertThat(businessIds).doesNotContain(archivedBusinessA);
    }

    @Test
    void crossOrganizationBusinessIdForbiddenOnDetailEndpoint() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/{organizationId}/businesses/{businessId}", orgA, businessB)
                        .header("Authorization", "Bearer " + adminAToken))
                .andExpect(status().isForbidden());
        assertThatThrownBy(() -> authorizationService.requireBusinessRead(adminA, orgA, businessB))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void crossOrganizationLedgerDetailForbiddenViaHttp() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/{organizationId}/ledgers/{ledgerId}", orgA, ledgerB)
                        .header("Authorization", "Bearer " + adminAToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.ledgerId").doesNotExist())
                .andExpect(jsonPath("$.displayName").doesNotExist())
                .andExpect(jsonPath("$.balancePaise").doesNotExist())
                .andExpect(jsonPath("$.direction").doesNotExist());
    }

    @Test
    void crossOrganizationLedgerReadForbiddenUnderOrgAPath() {
        assertThatThrownBy(() -> authorizationService.requireLedgerRead(adminA, orgA, ledgerB))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void orgBNotAccessibleWithoutMembership() throws Exception {
        var ctx = accessContextService.buildForUser(adminA);
        assertThat(ctx.organizations().stream().map(AccessContextService.OrganizationAccessContext::organizationId))
                .doesNotContain(orgB);
        mockMvc.perform(get("/api/v1/organizations/{organizationId}/businesses", orgB)
                        .header("Authorization", "Bearer " + adminAToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void dualMemberCanAccessBothOrganizationsSeparately() {
        var ctx = accessContextService.buildForUser(dualUser);
        assertThat(ctx.organizations()).hasSize(2);
        var ctxA = ctx.organizations().stream()
                .filter(o -> o.organizationId().equals(orgA))
                .findFirst()
                .orElseThrow();
        var ctxB = ctx.organizations().stream()
                .filter(o -> o.organizationId().equals(orgB))
                .findFirst()
                .orElseThrow();
        assertThat(ctxA.businesses().stream().map(AccessContextService.BusinessAccessView::businessId))
                .contains(businessA)
                .doesNotContain(businessB);
        assertThat(ctxB.businesses()).isEmpty();
    }

    @Test
    void inactiveBusinessesExcludedFromOrgAdminList() {
        var active = businessRepository.listAccessibleToUser(orgA, adminA, true);
        assertThat(active.stream().map(BusinessRepository.BusinessRow::id)).contains(businessA);
        assertThat(active.stream().map(BusinessRepository.BusinessRow::id)).doesNotContain(archivedBusinessA);
        assertThat(active.stream().map(BusinessRepository.BusinessRow::status))
                .doesNotContain(BusinessStatus.ARCHIVED);
    }

    @Test
    void orgAdminBusinessListEndpointMatchesAccessContextScope() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/{organizationId}/businesses", orgA)
                        .header("Authorization", "Bearer " + adminAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.businessId=='" + businessA + "')]").exists())
                .andExpect(jsonPath("$[?(@.businessId=='" + businessB + "')]").doesNotExist());
    }

    @Test
    void strangerHasNoOrganizationExposure() {
        var ctx = accessContextService.buildForUser(noAccessUser);
        assertThat(ctx.organizations()).isEmpty();
    }
}