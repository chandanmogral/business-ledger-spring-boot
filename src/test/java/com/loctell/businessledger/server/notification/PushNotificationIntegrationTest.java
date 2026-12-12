package com.loctell.businessledger.server.notification;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.notification.DeviceRegistrationService.DeviceView;
import com.loctell.businessledger.server.notification.domain.NotificationType;
import com.loctell.businessledger.server.notification.persistence.NotificationRepository;
import com.loctell.businessledger.server.notification.push.PushDeliveryGateway;
import com.loctell.businessledger.server.notification.push.PushMessage;
import com.loctell.businessledger.server.notification.push.PushOutboxProcessor;
import com.loctell.businessledger.server.notification.push.PushResult;
import com.loctell.businessledger.server.notification.push.RecordingPushDeliveryGateway;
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

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class PushNotificationIntegrationTest extends PostgresIntegrationSupport {

    @Autowired NotificationService notificationService;
    @Autowired NotificationSettingsService settingsService;
    @Autowired DeviceRegistrationService deviceService;
    @Autowired PushOutboxProcessor pushProcessor;
    @Autowired PushDeliveryGateway gateway;
    @Autowired SessionTokenService sessionTokenService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired JdbcClient jdbc;

    RecordingPushDeliveryGateway recorder;
    String run;
    UUID org;
    UUID admin;
    UUID admin2;

    @BeforeEach
    void seed() {
        recorder = (RecordingPushDeliveryGateway) gateway;
        recorder.reset();
        drain();
        run = UUID.randomUUID().toString().substring(0, 8);
        org = organizationRepository.insert("Push " + run, "push-" + run, OrganizationStatus.ACTIVE);
        admin = member("admin", OrgRole.ORG_ADMIN);
        admin2 = member("admin2", OrgRole.ORG_ADMIN);
        settingsService.update(admin, org, true, null);
    }

    @Test
    void aNotificationIsPushedToEachSignedInDeviceOnce() {
        signIn(admin);
        signIn(admin2);
        register(admin, token("phone"), "ANDROID");
        register(admin, token("tablet"), "IOS");
        register(admin2, token("other"), "ANDROID");

        notificationService.publishToOrganizationAdmins(org, null, NotificationType.MEMBER_JOINED, content("Asha joined"));
        drain();

        assertThat(mine()).extracting(PushMessage::token)
                .containsExactlyInAnyOrder(token("phone"), token("tablet"), token("other"));
        PushMessage push = mine().stream().filter(m -> m.token().equals(token("phone"))).findFirst().orElseThrow();
        assertThat(push.title()).isEqualTo("Asha joined");
        assertThat(push.data()).containsEntry("organizationId", org.toString())
                .containsEntry("type", "MEMBER_JOINED")
                .containsEntry("link", "/admin")
                .containsKey("notificationId");

        // Running the worker again sends nothing more.
        recorder.reset();
        drain();
        assertThat(mine()).isEmpty();
    }

    @Test
    void theActorSignedOutPeopleAndRemovedDevicesGetNoPush() {
        signIn(admin);
        signIn(admin2);
        register(admin, token("actor"), "ANDROID");
        // admin2 removed one device and kept the other; "signed-out" has a device but no live session.
        DeviceView removed = register(admin2, token("removed"), "ANDROID");
        register(admin2, token("kept"), "WEB");
        deviceService.remove(admin2, removed.id(), "removed");
        UUID signedOut = member("signed-out", OrgRole.ORG_ADMIN);
        register(signedOut, token("signed-out"), "ANDROID");

        notificationService.publishToOrganizationAdmins(org, admin, NotificationType.MEMBER_JOINED, content("Hi"));
        drain();

        assertThat(mine()).extracting(PushMessage::token).containsExactly(token("kept"));
    }

    @Test
    void nothingIsQueuedWhenNoRecipientHasADevice() {
        signIn(admin);
        notificationService.publishToOrganizationAdmins(org, null, NotificationType.MEMBER_JOINED, content("Quiet"));
        assertThat(jdbc.sql("""
                        SELECT COUNT(*) FROM app.notification_outbox
                        WHERE message_type = 'PUSH_NOTIFICATION' AND created_at > NOW() - INTERVAL '1 minute'
                          AND payload->>'notificationIds' IN (SELECT id::text FROM app.notification WHERE organization_id = :org)
                        """)
                .param("org", org)
                .query(Long.class)
                .single()).isZero();
    }

    @Test
    void anInvalidTokenIsRevokedAndAPassingFailureIsRetriedWithoutDuplicates() {
        signIn(admin);
        register(admin, token("good"), "ANDROID");
        DeviceView dead = register(admin, token("dead"), "ANDROID");
        register(admin, token("flaky"), "IOS");
        recorder.answer(token("dead"), PushResult.INVALID_TOKEN);
        recorder.answer(token("flaky"), PushResult.RETRY);

        notificationService.publish(org, null, NotificationType.MEMBER_JOINED, List.of(admin), content("Retry me"));
        drain();
        assertThat(mine()).extracting(PushMessage::token).containsExactly(token("good"));
        assertThat(deviceService.list(admin)).extracting(DeviceView::id).doesNotContain(dead.id());
        String status = pushStatus();
        assertThat(status).isEqualTo("FAILED");

        // Firebase recovers: the retry reaches only the device that was missed.
        recorder.reset();
        jdbc.sql("UPDATE app.notification_outbox SET next_attempt_at = NOW() WHERE message_type = 'PUSH_NOTIFICATION' AND status = 'FAILED'")
                .update();
        drain();
        assertThat(mine()).extracting(PushMessage::token).containsExactly(token("flaky"));
        assertThat(pushStatus()).isEqualTo("SENT");
    }

    @Test
    void aNotificationReadOrClearedBeforeSendingIsNotPushed() {
        signIn(admin);
        register(admin, token("late"), "ANDROID");
        notificationService.publish(org, null, NotificationType.MEMBER_JOINED, List.of(admin), content("Seen already"));
        notificationService.markAllRead(admin, org);
        drain();
        assertThat(mine()).isEmpty();
    }

    @Test
    void aTokenMovesToWhoeverRegistersItAndBadInputIsRefused() {
        DeviceView first = register(admin, token("shared"), "android");
        assertThat(first.platform()).isEqualTo("ANDROID");
        DeviceView second = register(admin2, token("shared"), "ANDROID");
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(deviceService.list(admin)).isEmpty();
        assertThat(deviceService.list(admin2)).extracting(DeviceView::id).containsExactly(first.id());

        // Someone else cannot remove it.
        deviceService.remove(admin, first.id(), "removed");
        assertThat(deviceService.list(admin2)).hasSize(1);

        assertThatThrownBy(() -> register(admin, " ", "ANDROID")).isInstanceOf(LedgerValidationException.class);
        assertThatThrownBy(() -> register(admin, token("x"), "BLACKBERRY")).isInstanceOf(LedgerValidationException.class);
        assertThatThrownBy(() -> register(admin, "has space", "ANDROID")).isInstanceOf(LedgerValidationException.class);
    }

    private void drain() {
        while (pushProcessor.processPending(50) > 0) {
            // keep going until nothing is due
        }
    }

    private String pushStatus() {
        return jdbc.sql("""
                        SELECT o.status FROM app.notification_outbox o
                        WHERE o.message_type = 'PUSH_NOTIFICATION'
                          AND EXISTS (SELECT 1 FROM app.notification n
                                      WHERE n.organization_id = :org AND o.payload->>'notificationIds' LIKE '%' || n.id::text || '%')
                        """)
                .param("org", org)
                .query(String.class)
                .single();
    }

    /** Pushes recorded for this test's devices only. */
    private List<PushMessage> mine() {
        return recorder.sent().stream().filter(m -> m.token().endsWith(run)).toList();
    }

    private String token(String name) {
        return "fcm-" + name + "-" + run;
    }

    private DeviceView register(UUID user, String token, String platform) {
        return deviceService.register(user, token, platform, "1.0.0", "Test phone");
    }

    private void signIn(UUID user) {
        sessionTokenService.issueForUser(user);
    }

    private static NotificationRepository.Content content(String title) {
        return new NotificationRepository.Content(title, null, "/admin", null, null);
    }

    private UUID member(String name, OrgRole role) {
        UUID id = appUserRepository.insert(name + "-" + run + "@example.com", name + " " + run, UserStatus.ACTIVE).id();
        membershipRepository.insert(org, id, role, MembershipStatus.ACTIVE);
        return id;
    }
}
