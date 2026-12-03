package com.loctell.businessledger.server.business;

import com.loctell.businessledger.server.business.authorization.BusinessCapabilityMatrix;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class AccessContextScopeIntegrationTest extends PostgresIntegrationSupport {

    @Autowired AccessContextService accessContextService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired LedgerRepository ledgerRepository;
    @Autowired JdbcClient jdbc;

    UUID userId;
    UUID orgId;
    UUID viewerBiz;
    UUID adminBiz;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        userId = appUserRepository.insert("scope-" + run + "@example.com", "Scope", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("Scope Org " + run, "scope-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, userId, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        UUID ledgerViewer = ledgerRepository.insert(orgId);
        UUID ledgerAdmin = ledgerRepository.insert(orgId);
        viewerBiz = ledgerRepository.findByOrganizationAndId(orgId, ledgerViewer).orElseThrow().businessId();
        adminBiz = ledgerRepository.findByOrganizationAndId(orgId, ledgerAdmin).orElseThrow().businessId();
        assign(orgId, userId, viewerBiz, BusinessRole.LEDGER_VIEWER);
        assign(orgId, userId, adminBiz, BusinessRole.BUSINESS_ADMIN);
    }

  @Test
    void perBusinessCapabilitiesSupportScopedNavigation() {
        var ctx = accessContextService.buildForUser(userId);
        var orgCtx = ctx.organizations().stream().filter(o -> o.organizationId().equals(orgId)).findFirst().orElseThrow();
        Map<UUID, List<String>> byBusiness =
                orgCtx.businesses().stream()
                        .collect(Collectors.toMap(AccessContextService.BusinessAccessView::businessId, AccessContextService.BusinessAccessView::capabilities));
        assertThat(byBusiness.get(viewerBiz)).doesNotContain(BusinessCapabilityMatrix.NAV_ADMIN, BusinessCapabilityMatrix.WRITE_TRANSFER);
        assertThat(byBusiness.get(adminBiz)).contains(BusinessCapabilityMatrix.NAV_ADMIN, BusinessCapabilityMatrix.WRITE_TRANSFER);

        List<String> viewerOnly =
                BusinessCapabilityMatrix.effectiveCapabilitiesForSelection(
                        OrgRole.MEMBER,
                        List.of(),
                        Map.of(viewerBiz, byBusiness.get(viewerBiz), adminBiz, byBusiness.get(adminBiz)),
                        List.of(viewerBiz));
        assertThat(viewerOnly).doesNotContain(BusinessCapabilityMatrix.NAV_ADMIN);

        List<String> union =
                BusinessCapabilityMatrix.effectiveCapabilitiesForSelection(
                        OrgRole.MEMBER,
                        List.of(),
                        Map.of(viewerBiz, byBusiness.get(viewerBiz), adminBiz, byBusiness.get(adminBiz)),
                        List.of(viewerBiz, adminBiz));
        assertThat(union).contains(BusinessCapabilityMatrix.NAV_ADMIN);
    }

    private void assign(UUID organizationId, UUID userId, UUID businessId, BusinessRole role) {
        jdbc.sql(
                        """
                        INSERT INTO app.business_user_assignment (
                          organization_id, business_id, user_id, business_role, status
                        ) VALUES (:organizationId, :businessId, :userId, :role, 'ACTIVE')
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .param("userId", userId)
                .param("role", role.name())
                .update();
    }
}