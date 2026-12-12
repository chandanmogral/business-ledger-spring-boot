package com.loctell.businessledger.server.notification;

import com.loctell.businessledger.server.approvals.ApprovalPolicyService;
import com.loctell.businessledger.server.approvals.EntryApprovalService;
import com.loctell.businessledger.server.approvals.EntryApprovalService.SubmissionView;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.EventOutcome;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.notification.NotificationService.Inbox;
import com.loctell.businessledger.server.notification.NotificationService.NotificationView;
import com.loctell.businessledger.server.notification.domain.NotificationType;
import com.loctell.businessledger.server.notification.persistence.NotificationRepository;
import com.loctell.businessledger.server.organizations.OrganizationConfigurationService;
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

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class NotificationIntegrationTest extends PostgresIntegrationSupport {

    @Autowired NotificationService notificationService;
    @Autowired NotificationSettingsService settingsService;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired EntryApprovalService approvalService;
    @Autowired ApprovalPolicyService policyService;
    @Autowired OrganizationConfigurationService configurationService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired BusinessUserAssignmentRepository assignmentRepository;
    @Autowired JdbcClient jdbc;

    String run;
    UUID org;
    UUID orgAdmin;
    UUID orgAdmin2;
    UUID shopAdmin;
    UUID warehouseAdmin;
    UUID logger;
    UUID shop;
    UUID shopLedger;

    @BeforeEach
    void seed() {
        run = UUID.randomUUID().toString().substring(0, 8);
        org = organizationRepository.insert("Notify " + run, "notify-" + run, OrganizationStatus.ACTIVE);
        orgAdmin = member("org", OrgRole.ORG_ADMIN);
        orgAdmin2 = member("org2", OrgRole.ORG_ADMIN);
        shopAdmin = member("shop-admin", OrgRole.MEMBER);
        warehouseAdmin = member("wh-admin", OrgRole.MEMBER);
        logger = member("logger", OrgRole.MEMBER);
        shop = business("Shop");
        UUID warehouse = business("Warehouse");
        shopLedger = ledgerJournalService
                .createLedger(orgAdmin, org, shop, "Shop main " + run, null, LedgerDirection.RECEIVABLE, Map.of())
                .id();
        assignmentRepository.assignActive(org, shop, shopAdmin, BusinessRole.BUSINESS_ADMIN);
        assignmentRepository.assignActive(org, warehouse, warehouseAdmin, BusinessRole.BUSINESS_ADMIN);
        assignmentRepository.assignActive(org, shop, logger, BusinessRole.LEDGER_LOGGER);
        configurationService.update(orgAdmin, org, new OrganizationConfigurationService.ConfigurationChange(
                null, true, null, null, null, false));
    }

    @Test
    void nothingIsWrittenWhileNotificationsAreOff() {
        submit(25_000);
        assertThat(count()).isZero();
        assertThat(settingsService.get(orgAdmin, org).enabled()).isFalse();
        assertThat(settingsService.get(orgAdmin, org).types())
                .allSatisfy(type -> assertThat(type.enabled()).isTrue());
    }

    @Test
    void approvalRequestGoesToThoseWhoMayApproveWithTheAmount() {
        settingsService.update(orgAdmin, org, true, null);
        SubmissionView held = submit(2_500_000);

        // Without org admin override or requirement, only the business admins of that business may approve.
        List<NotificationView> shopInbox = inbox(shopAdmin).items();
        assertThat(shopInbox).singleElement().satisfies(n -> {
            assertThat(n.type()).isEqualTo("ENTRY_APPROVAL_REQUESTED");
            assertThat(n.title()).isEqualTo("₹25,000.00 invoice waiting for approval");
            assertThat(n.body()).isEqualTo("Shop main " + run + " · Shop " + run + " · from logger " + run);
            assertThat(n.link()).isEqualTo("/approvals");
            assertThat(n.subjectId()).isEqualTo(held.id());
            assertThat(n.businessId()).isEqualTo(shop);
            assertThat(n.readAt()).isNull();
        });
        assertThat(inbox(orgAdmin).items()).isEmpty();
        assertThat(inbox(warehouseAdmin).items()).isEmpty();
        assertThat(inbox(logger).items()).isEmpty();

        approvalService.approve(shopAdmin, org, held.id(), null);
        // The decision reaches the organization admins, not the approver who made it.
        assertThat(inbox(orgAdmin).items()).singleElement().satisfies(n -> {
            assertThat(n.type()).isEqualTo("ENTRY_APPROVED");
            assertThat(n.title()).isEqualTo("₹25,000.00 invoice approved and posted");
            assertThat(n.body()).endsWith("approved by shop-admin " + run);
        });
        assertThat(inbox(orgAdmin2).items()).hasSize(1);
        assertThat(inbox(shopAdmin).items()).hasSize(1);
    }

    @Test
    void orgAdminsAreAskedWhenTheRuleLetsThemApprove() {
        settingsService.update(orgAdmin, org, true, null);
        policyService.saveBusinessPolicy(orgAdmin, org, shop, "NONE", "ANY", true, List.of());
        SubmissionView held = submit(10_000);
        assertThat(inbox(orgAdmin).items()).extracting(NotificationView::type).containsExactly("ENTRY_APPROVAL_REQUESTED");
        assertThat(inbox(orgAdmin2).items()).hasSize(1);
        assertThat(inbox(shopAdmin).items()).isEmpty();

        approvalService.reject(orgAdmin, org, held.id(), "Wrong customer");
        assertThat(inbox(orgAdmin).items()).hasSize(1);
        assertThat(inbox(orgAdmin2).items()).extracting(NotificationView::type)
                .containsExactly("ENTRY_REJECTED", "ENTRY_APPROVAL_REQUESTED");
        assertThat(inbox(orgAdmin2).items().get(0).body()).doesNotContain("Wrong customer");
    }

    @Test
    void aTypeSwitchedOffIsSkipped() {
        settingsService.update(orgAdmin, org, true, Map.of("ENTRY_APPROVAL_REQUESTED", false));
        SubmissionView held = submit(10_000);
        assertThat(count()).isZero();
        approvalService.requestChanges(shopAdmin, org, held.id(), "Add the bill number");
        assertThat(inbox(orgAdmin).items()).singleElement().satisfies(n -> {
            assertThat(n.type()).isEqualTo("ENTRY_CHANGES_REQUESTED");
            assertThat(n.title()).isEqualTo("Changes asked on ₹100.00 invoice");
        });
        assertThat(settingsService.get(orgAdmin, org).types())
                .filteredOn(t -> t.type().equals("ENTRY_APPROVAL_REQUESTED"))
                .singleElement()
                .satisfies(t -> assertThat(t.enabled()).isFalse());
    }

    @Test
    void readingIsPerPerson() {
        settingsService.update(orgAdmin, org, true, null);
        notificationService.publishToOrganizationAdmins(org, null, NotificationType.MEMBER_JOINED, content("One"));
        notificationService.publishToOrganizationAdmins(org, null, NotificationType.MEMBER_JOINED, content("Two"));
        Inbox mine = inbox(orgAdmin);
        assertThat(mine.unreadCount()).isEqualTo(2);
        assertThat(mine.items()).extracting(NotificationView::title).containsExactly("Two", "One");

        // Someone else's id changes nothing.
        notificationService.markRead(orgAdmin2, org, mine.items().get(0).id());
        assertThat(inbox(orgAdmin).unreadCount()).isEqualTo(2);

        Inbox afterRead = notificationService.markRead(orgAdmin, org, mine.items().get(0).id());
        assertThat(afterRead.unreadCount()).isEqualTo(1);
        assertThat(afterRead.items().get(0).readAt()).isNotNull();
        assertThat(notificationService.markAllRead(orgAdmin, org).unreadCount()).isZero();
        assertThat(inbox(orgAdmin2).unreadCount()).isEqualTo(2);

        // Members not in the organization cannot read it.
        UUID outsider = appUserRepository.insert("out-" + run + "@example.com", "Out " + run, UserStatus.ACTIVE).id();
        assertThatThrownBy(() -> notificationService.recent(outsider, org, null, null))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void clearedNotificationsLeaveTheBellButStayListed() {
        settingsService.update(orgAdmin, org, true, null);
        for (String title : List.of("One", "Two", "Three")) {
            notificationService.publishToOrganizationAdmins(org, null, NotificationType.MEMBER_JOINED, content(title));
        }
        List<NotificationView> bell = inbox(orgAdmin).items();
        assertThat(bell).extracting(NotificationView::title).containsExactly("Three", "Two", "One");

        // Clearing one takes it off the bell, marks it read and lists it under cleared.
        Inbox afterClear = notificationService.clear(orgAdmin, org, bell.get(0).id());
        assertThat(afterClear.items()).extracting(NotificationView::title).containsExactly("Two", "One");
        assertThat(afterClear.unreadCount()).isEqualTo(2);
        Inbox cleared = notificationService.list(orgAdmin, org, NotificationRepository.View.CLEARED, null, null);
        assertThat(cleared.items()).singleElement().satisfies(n -> {
            assertThat(n.title()).isEqualTo("Three");
            assertThat(n.clearedAt()).isNotNull();
            assertThat(n.readAt()).isNotNull();
        });

        // Someone else cannot clear my notification.
        notificationService.clear(orgAdmin2, org, bell.get(1).id());
        assertThat(inbox(orgAdmin).items()).hasSize(2);

        // All of them, newest first, paged: older pages come with hasMore.
        Inbox firstPage = notificationService.list(orgAdmin, org, NotificationRepository.View.ALL, null, 2);
        assertThat(firstPage.items()).extracting(NotificationView::title).containsExactly("Three", "Two");
        assertThat(firstPage.hasMore()).isTrue();
        Inbox secondPage = notificationService.list(
                orgAdmin, org, NotificationRepository.View.ALL, firstPage.items().get(1).createdAt(), 2);
        assertThat(secondPage.items()).extracting(NotificationView::title).containsExactly("One");
        assertThat(secondPage.hasMore()).isFalse();

        Inbox empty = notificationService.clearAll(orgAdmin, org);
        assertThat(empty.items()).isEmpty();
        assertThat(empty.unreadCount()).isZero();
        assertThat(notificationService.list(orgAdmin, org, NotificationRepository.View.CLEARED, null, null).items())
                .hasSize(3);
        assertThat(inbox(orgAdmin2).items()).hasSize(3);
    }

    @Test
    void theActorAndInactiveMembersAreSkipped() {
        settingsService.update(orgAdmin, org, true, null);
        jdbc.sql("UPDATE app.organization_membership SET status = 'SUSPENDED' WHERE organization_id = :org AND user_id = :user")
                .param("org", org)
                .param("user", orgAdmin2)
                .update();
        int written = notificationService.publish(
                org, orgAdmin, NotificationType.MEMBER_JOINED, List.of(orgAdmin, orgAdmin2, shopAdmin), content("Hi"));
        assertThat(written).isEqualTo(1);
        assertThat(inbox(shopAdmin).items()).hasSize(1);
    }

    @Test
    void onlyOrganizationAdminsManageTheSwitches() {
        assertThatThrownBy(() -> settingsService.get(shopAdmin, org))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> settingsService.update(shopAdmin, org, true, null))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> settingsService.update(orgAdmin, org, true, Map.of("NOPE", true)))
                .isInstanceOf(LedgerValidationException.class);
        // A refused request changes nothing, not even the master switch.
        assertThat(settingsService.get(orgAdmin, org).enabled()).isFalse();
        assertThat(settingsService.update(orgAdmin, org, true, null).enabled()).isTrue();
        // The approval switch in the same configuration row is untouched.
        assertThat(configurationService.get(orgAdmin, org).ledgerLoggerEntryApprovalRequired()).isTrue();
    }

    private SubmissionView submit(long paise) {
        EventOutcome outcome = ledgerJournalService.submitOrPostEvent(
                logger, org, shopLedger, EntryEventType.INVOICE, paise, LocalDate.of(2026, 12, 1), "Invoice " + paise,
                null, "notify-" + UUID.randomUUID());
        assertThat(outcome).isInstanceOf(EventOutcome.Submitted.class);
        return ((EventOutcome.Submitted) outcome).submission();
    }

    private Inbox inbox(UUID user) {
        return notificationService.recent(user, org, null, null);
    }

    private int count() {
        return jdbc.sql("SELECT COUNT(*) FROM app.notification WHERE organization_id = :org")
                .param("org", org)
                .query(Integer.class)
                .single();
    }

    private static NotificationRepository.Content content(String title) {
        return new NotificationRepository.Content(title, null, "/admin", null, null);
    }

    private UUID member(String name, OrgRole role) {
        UUID id = appUserRepository.insert(name + "-" + run + "@example.com", name + " " + run, UserStatus.ACTIVE).id();
        membershipRepository.insert(org, id, role, MembershipStatus.ACTIVE);
        return id;
    }

    private UUID business(String name) {
        return jdbc.sql("INSERT INTO app.business (organization_id, name, status) VALUES (:org, :name, 'ACTIVE') RETURNING id")
                .param("org", org)
                .param("name", name + " " + run)
                .query(UUID.class)
                .single();
    }
}
