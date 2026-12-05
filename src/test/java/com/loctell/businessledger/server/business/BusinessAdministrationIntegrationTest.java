package com.loctell.businessledger.server.business;

import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.domain.BusinessStatus;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class BusinessAdministrationIntegrationTest extends PostgresIntegrationSupport {

    @Autowired BusinessAdministrationService businessAdministrationService;
    @Autowired BusinessAssignmentService businessAssignmentService;
    @Autowired AccessContextService accessContextService;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;

    UUID orgAdmin;
    UUID businessAdmin;
    UUID member;
    UUID orgA;
    UUID orgB;
    UUID bank;
    UUID ar;
    UUID sales;
    UUID opening;
    UUID clearing;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        orgAdmin = appUserRepository.insert("oa-" + run + "@example.com", "Org Admin", UserStatus.ACTIVE).id();
        businessAdmin = appUserRepository.insert("ba-" + run + "@example.com", "Biz Admin", UserStatus.ACTIVE).id();
        member = appUserRepository.insert("mem-" + run + "@example.com", "Member", UserStatus.ACTIVE).id();
        orgA = organizationRepository.insert("OrgA " + run, "orga-" + run, OrganizationStatus.ACTIVE);
        orgB = organizationRepository.insert("OrgB " + run, "orgb-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgA, orgAdmin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgA, businessAdmin, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgA, member, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgB, member, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        ar = asset("1100", "AR");
        sales = revenue("4000", "Sales");
        opening = equity("3100", "Opening");
        bank = asset("1000", "Bank");
        clearing = asset("1150", "Clearing");
    }

    @Test
    void orgAdminCreatesBusinessAndLedgerBoundToBusiness() {
        var business = businessAdministrationService.createBusiness(orgAdmin, orgA, "Retail Shop");
        assertThat(business.status()).isEqualTo(BusinessStatus.ACTIVE);
        var ledger =
                ledgerJournalService.createLedger(
                        orgAdmin,
                        orgA,
                        business.id(),
                        "Main ledger",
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
                                clearing));
        assertThat(ledger.businessId()).isEqualTo(business.id());
        assertThat(ledger.id()).isNotEqualTo(business.id());
    }

    @Test
    void businessAdminCannotGrantBusinessAdminOrManageUnassignedBusiness() {
        var shop = businessAdministrationService.createBusiness(orgAdmin, orgA, "Shop");
        var warehouse = businessAdministrationService.createBusiness(orgAdmin, orgA, "Warehouse");
        businessAssignmentService.assign(orgAdmin, orgA, shop.id(), businessAdmin, BusinessRole.BUSINESS_ADMIN);
        assertThatThrownBy(() ->
                        businessAssignmentService.assign(
                                businessAdmin, orgA, shop.id(), member, BusinessRole.BUSINESS_ADMIN))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        businessAssignmentService.assign(businessAdmin, orgA, shop.id(), member, BusinessRole.LEDGER_VIEWER);
        assertThatThrownBy(() ->
                        businessAssignmentService.assign(
                                businessAdmin, orgA, warehouse.id(), member, BusinessRole.LEDGER_VIEWER))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> businessAdministrationService.createBusiness(businessAdmin, orgA, "Nope"))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void crossOrganizationBusinessIdIsDenied() {
        var businessB = businessAdministrationService.createBusiness(member, orgB, "B only");
        assertThatThrownBy(() ->
                        businessAssignmentService.listAssignmentsForBusiness(orgAdmin, orgA, businessB.id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void revocationRemovesBusinessFromAccessContext() {
        var shop = businessAdministrationService.createBusiness(orgAdmin, orgA, "Shop");
        businessAssignmentService.assign(orgAdmin, orgA, shop.id(), member, BusinessRole.LEDGER_VIEWER);
        assertThat(accessContextService.buildForUser(member).organizations().stream()
                        .filter(o -> o.organizationId().equals(orgA))
                        .findFirst()
                        .orElseThrow()
                        .businesses())
                .extracting(b -> b.businessId())
                .contains(shop.id());
        businessAssignmentService.revoke(orgAdmin, orgA, shop.id(), member, "test");
        assertThat(accessContextService.buildForUser(member).organizations().stream()
                        .filter(o -> o.organizationId().equals(orgA))
                        .findFirst()
                        .orElseThrow()
                        .businesses())
                .extracting(b -> b.businessId())
                .doesNotContain(shop.id());
    }

    private UUID asset(String code, String name) {
        return chartOfAccountsService
                .createAccount(
                        orgAdmin,
                        orgA,
                        code,
                        name,
                        GlAccountType.ASSET,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                        null)
                .id();
    }

    private UUID revenue(String code, String name) {
        return chartOfAccountsService
                .createAccount(
                        orgAdmin,
                        orgA,
                        code,
                        name,
                        GlAccountType.REVENUE,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                        null)
                .id();
    }

    private UUID equity(String code, String name) {
        return chartOfAccountsService
                .createAccount(
                        orgAdmin,
                        orgA,
                        code,
                        name,
                        GlAccountType.EQUITY,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                        null)
                .id();
    }
}