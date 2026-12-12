package com.loctell.businessledger.server.reminders;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.notification.NotificationSettingsService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.reminders.ReminderService.CreateReminder;
import com.loctell.businessledger.server.reminders.ReminderService.ReminderView;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class ReminderIntegrationTest extends PostgresIntegrationSupport {

    @Autowired ReminderService reminderService;
    @Autowired ReminderDispatcher dispatcher;
    @Autowired NotificationSettingsService settingsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired JdbcClient jdbc;

    String run;
    UUID org;
    UUID admin;
    UUID admin2;
    UUID member;

    @BeforeEach
    void seed() {
        run = UUID.randomUUID().toString().substring(0, 8);
        org = organizationRepository.insert("Remind " + run, "remind-" + run, OrganizationStatus.ACTIVE);
        admin = member("admin", OrgRole.ORG_ADMIN);
        admin2 = member("admin2", OrgRole.ORG_ADMIN);
        member = member("member", OrgRole.MEMBER);
    }

    @Test
    void aDueReminderNotifiesEveryAdminEvenWithNotificationsOffAndMovesOn() {
        ReminderView created = reminderService.create(admin, org, daily("Review payments"));
        assertThat(created.status()).isEqualTo("SCHEDULED");
        assertThat(settingsService.get(admin, org).enabled()).isFalse();

        Instant due = created.nextRunAt();
        makeDue(created.id());
        int sent = dispatcher.dispatchDue(due);
        assertThat(sent).isGreaterThanOrEqualTo(1);

        assertThat(notifications(admin)).isEqualTo(1);
        assertThat(notifications(admin2)).isEqualTo(1);
        assertThat(notifications(member)).isZero();
        ReminderView after = reminderService.list(admin, org).items().get(0);
        assertThat(after.sentCount()).isEqualTo(1);
        assertThat(after.nextRunAt()).isEqualTo(due.plus(Duration.ofDays(1)));
    }

    @Test
    void aOneTimeReminderCompletesAfterItIsSent() {
        ReminderView created = reminderService.create(admin, org, new CreateReminder(
                "Emission test", "Car KA-01", "ONCE", null, LocalDate.now().plusDays(3).toString(), "10:00", null));
        makeDue(created.id());
        dispatcher.dispatchDue(created.nextRunAt());
        ReminderView after = reminderService.list(admin, org).items().get(0);
        assertThat(after.status()).isEqualTo("COMPLETED");
        assertThatThrownBy(() -> reminderService.resume(admin, org, created.id()))
                .isInstanceOf(ReminderException.class);
    }

    @Test
    void pausedRemindersAreNotSent() {
        ReminderView created = reminderService.create(admin, org, daily("Paused"));
        reminderService.pause(admin, org, created.id());
        makeDue(created.id());
        dispatcher.dispatchDue(Instant.now());
        assertThat(notifications(admin)).isZero();
        assertThat(reminderService.resume(admin, org, created.id()).status()).isEqualTo("SCHEDULED");
    }

    @Test
    void validationAndAccess() {
        assertThatThrownBy(() -> reminderService.create(admin, org, new CreateReminder(
                        "Past", null, "ONCE", null, "2020-01-01", "09:00", null)))
                .isInstanceOf(ReminderException.class);
        assertThatThrownBy(() -> reminderService.create(admin, org, new CreateReminder(
                        " ", null, "DAILY", 1, "2020-01-01", "09:00", null)))
                .isInstanceOf(ReminderException.class);
        assertThatThrownBy(() -> reminderService.list(member, org)).isNotInstanceOf(ReminderException.class);
        assertThatThrownBy(() -> reminderService.create(member, org, daily("Nope")))
                .isNotInstanceOf(ReminderException.class);
        ReminderView created = reminderService.create(admin, org, daily("Delete me"));
        reminderService.delete(admin, org, created.id());
        assertThat(reminderService.list(admin, org).items()).isEmpty();
        assertThat(settingsService.get(admin, org).types())
                .noneMatch(type -> type.type().equals("REMINDER_DUE"));
    }

    private CreateReminder daily(String title) {
        return new CreateReminder(title, null, "DAILY", 1, LocalDate.now().toString(), "09:00", null);
    }

    /** Moves the next occurrence into the past so the dispatcher picks it up now. */
    private void makeDue(UUID reminderId) {
        jdbc.sql("UPDATE app.reminder SET next_run_at = :at WHERE id = :id")
                .param("at", Timestamp.from(Instant.now().minusSeconds(5)))
                .param("id", reminderId)
                .update();
    }

    private int notifications(UUID recipient) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM app.notification
                        WHERE organization_id = :org AND recipient_user_id = :user AND notification_type = 'REMINDER_DUE'
                        """)
                .param("org", org)
                .param("user", recipient)
                .query(Integer.class)
                .single();
    }

    private UUID member(String name, OrgRole role) {
        UUID id = appUserRepository.insert(name + "-" + run + "@example.com", name + " " + run, UserStatus.ACTIVE).id();
        membershipRepository.insert(org, id, role, MembershipStatus.ACTIVE);
        return id;
    }
}
