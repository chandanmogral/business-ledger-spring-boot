package com.loctell.businessledger.server.business;

import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccessLevel;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccessGrantRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class BusinessAccessIntegrationTest extends PostgresIntegrationSupport {

    @Autowired AuthorizationService authorizationService;
    @Autowired AccessContextService accessContextService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired LedgerRepository ledgerRepository;
    @Autowired LedgerAccessGrantRepository ledgerAccessGrantRepository;
    @Autowired BusinessRepository businessRepository;
    @Autowired BusinessUserAssignmentRepository assignmentRepository;
    @Autowired JdbcClient jdbc;

    UUID admin;
    UUID logger;
    UUID viewer;
    UUID outsider;
    UUID org;
    UUID otherOrg;
    UUID ledger;
    UUID otherLedger;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("admin-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        logger = appUserRepository.insert("logger-" + run + "@example.com", "Logger", UserStatus.ACTIVE).id();
        viewer = appUserRepository.insert("viewer-" + run + "@example.com", "Viewer", UserStatus.ACTIVE).id();
        outsider = appUserRepository.insert("outsider-" + run + "@example.com", "Out", UserStatus.ACTIVE).id();
        org = organizationRepository.insert("Org " + run, "org-" + run, OrganizationStatus.ACTIVE);
        otherOrg = organizationRepository.insert("Other " + run, "other-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(org, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(org, logger, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(org, viewer, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        ledger = ledgerRepository.insert(org);
        otherLedger = ledgerRepository.insert(otherOrg);
        ledgerAccessGrantRepository.grant(org, logger, ledger, LedgerAccessLevel.MANAGER, admin);
        ledgerAccessGrantRepository.grant(org, viewer, ledger, LedgerAccessLevel.VIEWER, admin);
        assignBusinessRole(org, logger, ledger, BusinessRole.LEDGER_LOGGER);
        assignBusinessRole(org, viewer, ledger, BusinessRole.LEDGER_VIEWER);
    }

    private void assignBusinessRole(UUID organizationId, UUID userId, UUID ledgerId, BusinessRole role) {
        var ledger = ledgerRepository.findByOrganizationAndId(organizationId, ledgerId).orElseThrow();
        jdbc.sql(
                        """
                        INSERT INTO app.business_user_assignment (
                          organization_id, business_id, user_id, business_role, status
                        ) VALUES (:organizationId, :businessId, :userId, :role, 'ACTIVE')
                        ON CONFLICT (organization_id, business_id, user_id) DO UPDATE
                          SET business_role = EXCLUDED.business_role, status = 'ACTIVE', revoked_at = NULL
                        """)
                .param("organizationId", organizationId)
                .param("businessId", ledger.businessId())
                .param("userId", userId)
                .param("role", role.name())
                .update();
    }

    @Test
    void orgAdminSeesAllBusinessesInAccessContext() {
        var ctx = accessContextService.buildForUser(admin);
        var orgCtx = ctx.organizations().stream().filter(o -> o.organizationId().equals(org)).findFirst().orElseThrow();
        assertThat(orgCtx.businesses()).hasSizeGreaterThanOrEqualTo(1);
        assertThat(orgCtx.capabilities()).contains("admin.organization");
    }

    @Test
    void memberSeesOnlyAssignedBusinesses() {
        var businesses = businessRepository.listAccessibleToUser(org, viewer, false);
        assertThat(businesses).hasSize(1);
        assertThatThrownBy(() -> authorizationService.requireBusinessRead(outsider, org, businesses.get(0).id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void viewerCannotManageLedger() {
        assertThatThrownBy(() -> authorizationService.requireLedgerManage(viewer, org, ledger))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        authorizationService.requireLedgerRead(viewer, org, ledger);
    }

    @Test
    void loggerWithLegacyManagerGrantRetainsTransferRights() {
        authorizationService.requireLedgerManage(logger, org, ledger);
    }

    @Test
    void legacyManagerGrantAddsWriteCapabilitiesToAccessContext() {
        var ctx = accessContextService.buildForUser(logger);
        var orgCtx = ctx.organizations().stream().filter(o -> o.organizationId().equals(org)).findFirst().orElseThrow();
        var business =
                orgCtx.businesses().stream()
                        .filter(b -> b.businessId()
                                .equals(ledgerRepository.findByOrganizationAndId(org, ledger).orElseThrow().businessId()))
                        .findFirst()
                        .orElseThrow();
        assertThat(business.capabilities()).contains("write.ledger_entry", "write.transfer", "write.reversal", "nav.new_entry");
    }

    @Test
    void loggerAssignmentAloneAllowsPostButNotTransfer() {
        UUID loggerOnlyLedger = ledgerRepository.insert(org);
        assignBusinessRole(org, logger, loggerOnlyLedger, BusinessRole.LEDGER_LOGGER);
        authorizationService.requireLedgerPost(logger, org, loggerOnlyLedger);
        assertThatThrownBy(() -> authorizationService.requireLedgerManage(logger, org, loggerOnlyLedger))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void viewerGrantDeniesPostDespiteBusinessLoggerOnAnotherLedger() {
        UUID loggerLedger = ledgerRepository.insert(org);
        assignBusinessRole(org, logger, loggerLedger, BusinessRole.LEDGER_LOGGER);
        assertThatThrownBy(() -> authorizationService.requireLedgerPost(viewer, org, ledger))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        authorizationService.requireLedgerPost(logger, org, loggerLedger);
    }

    @Test
    void crossOrganizationBusinessIsForbidden() {
        var businesses = businessRepository.listAccessibleToUser(org, admin, true);
        UUID businessId = businesses.get(0).id();
        assertThatThrownBy(() -> authorizationService.requireBusinessRead(admin, otherOrg, businessId))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void revokedAssignmentStopsAuthorization() {
        jdbc.sql(
                        """
                        UPDATE app.business_user_assignment
                        SET status = 'REVOKED', revoked_at = NOW()
                        WHERE organization_id = :organizationId AND user_id = :userId
                        """)
                .param("organizationId", org)
                .param("userId", viewer)
                .update();
        UUID businessId =
                ledgerRepository.findByOrganizationAndId(org, ledger).orElseThrow().businessId();
        assertThatThrownBy(() -> authorizationService.requireBusinessRead(viewer, org, businessId))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }
}