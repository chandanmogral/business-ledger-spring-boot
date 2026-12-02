package com.loctell.businessledger.server.organizations;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.reports.OrganizationTimezoneSupport;
import com.loctell.businessledger.server.reports.ReportService;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class OrganizationTimezoneIntegrationTest extends PostgresIntegrationSupport {

    @Autowired OrganizationSettingsService settingsService;
    @Autowired ReportService reportService;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;

    UUID orgId;
    UUID otherOrgId;
    UUID admin;
    UUID member;
    UUID otherAdmin;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("tz-ad-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        member = appUserRepository.insert("tz-mb-" + run + "@example.com", "Member", UserStatus.ACTIVE).id();
        otherAdmin = appUserRepository.insert("tz-oa-" + run + "@example.com", "Oth", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("Tz " + run, "tz-" + run, OrganizationStatus.ACTIVE);
        otherOrgId = organizationRepository.insert("Other " + run, "oth-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, member, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(otherOrgId, otherAdmin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
    }

    @Test
    void orgAdminUpdatesTimezoneAndSemanticsReflectChange() {
        var updated = settingsService.updateTimezone(admin, orgId, "Europe/London");
        assertThat(updated.timezone()).isEqualTo("Europe/London");
        var semantics = reportService.dateSemantics(member, orgId);
        assertThat(semantics.organizationTimezone()).isEqualTo("Europe/London");
        assertThat(semantics.entryDateFieldMeaning()).contains("entry_date");
    }

    @Test
    void invalidTimezoneRejected() {
        assertThatThrownBy(() -> settingsService.updateTimezone(admin, orgId, "Not/AZone"))
                .isInstanceOf(LedgerValidationException.class);
        assertThat(organizationRepository.findTimezoneOrDefault(orgId))
                .isEqualTo(OrganizationTimezoneSupport.DEFAULT_TIMEZONE);
    }

    @Test
    void memberCannotUpdateTimezone() {
        assertThatThrownBy(() -> settingsService.updateTimezone(member, orgId, "America/New_York"))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void adminCannotUpdateOtherOrganization() {
        assertThatThrownBy(() -> settingsService.updateTimezone(otherAdmin, orgId, "America/New_York"))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void memberCanReadTimezoneSetting() {
        settingsService.updateTimezone(admin, orgId, "Australia/Sydney");
        assertThat(settingsService.getTimezone(member, orgId).timezone()).isEqualTo("Australia/Sydney");
    }
}