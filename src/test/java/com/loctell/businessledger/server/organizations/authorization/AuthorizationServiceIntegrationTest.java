package com.loctell.businessledger.server.organizations.authorization;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccessLevel;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccessGrantRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.platform.persistence.PlatformAdminGrantRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class AuthorizationServiceIntegrationTest extends PostgresIntegrationSupport {

    @Autowired
    AuthorizationService authorizationService;

    @Autowired
    AppUserRepository appUserRepository;

    @Autowired
    OrganizationRepository organizationRepository;

    @Autowired
    OrganizationMembershipRepository membershipRepository;

    @Autowired
    LedgerRepository ledgerRepository;

    @Autowired
    LedgerAccessGrantRepository ledgerAccessGrantRepository;

    @Autowired
    PlatformAdminGrantRepository platformAdminGrantRepository;

    @Autowired
    JdbcClient jdbc;

    UUID userA;
    UUID org1;
    UUID org2;
    UUID ledger1;
    UUID ledger2;
    UUID viewer;
    UUID manager;
    UUID platformAdmin;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        userA = appUserRepository.insert("alice-" + run + "@example.com", "Alice", UserStatus.ACTIVE).id();
        viewer = appUserRepository.insert("viewer-" + run + "@example.com", "Viewer", UserStatus.ACTIVE).id();
        manager = appUserRepository.insert("manager-" + run + "@example.com", "Manager", UserStatus.ACTIVE).id();
        platformAdmin =
                appUserRepository.insert("platform-" + run + "@example.com", "Platform", UserStatus.ACTIVE).id();
        org1 = organizationRepository.insert("Org One " + run, "org-one-" + run, OrganizationStatus.ACTIVE);
        org2 = organizationRepository.insert("Org Two " + run, "org-two-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(org1, userA, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(org1, viewer, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(org1, manager, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(org2, userA, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        ledger1 = ledgerRepository.insert(org1);
        ledger2 = ledgerRepository.insert(org2);
        ledgerAccessGrantRepository.grant(org1, viewer, ledger1, LedgerAccessLevel.VIEWER, userA);
        ledgerAccessGrantRepository.grant(org1, manager, ledger1, LedgerAccessLevel.MANAGER, userA);
        jdbc.sql(
                        """
                        INSERT INTO app.platform_admin_grant (user_id, enabled)
                        VALUES (:userId, TRUE)
                        """)
                .param("userId", platformAdmin)
                .update();
    }

    @Test
    void orgAdminCanAccessAllOrgLedgers() {
        authorizationService.requireLedgerRead(userA, org1, ledger1);
        authorizationService.requireLedgerManage(userA, org1, ledger1);
    }

    @Test
    void viewerCanReadButNotManage() {
        authorizationService.requireLedgerRead(viewer, org1, ledger1);
        assertThatThrownBy(() -> authorizationService.requireLedgerManage(viewer, org1, ledger1))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void managerCanManageAssignedLedger() {
        authorizationService.requireLedgerManage(manager, org1, ledger1);
    }

    @Test
    void crossOrganizationLedgerRejected() {
        assertThatThrownBy(() -> authorizationService.requireLedgerRead(userA, org2, ledger1))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void platformAdminDoesNotGetImplicitLedgerAccess() {
        assertThatThrownBy(() -> authorizationService.requireLedgerRead(platformAdmin, org1, ledger1))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> authorizationService.requirePlatformAdmin(UUID.randomUUID()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        authorizationService.requirePlatformAdmin(platformAdmin);
    }

    @Test
    void suspendedUserRejected() {
        appUserRepository.updateStatus(viewer, UserStatus.SUSPENDED);
        assertThatThrownBy(() -> authorizationService.requireActiveUser(viewer))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }
}