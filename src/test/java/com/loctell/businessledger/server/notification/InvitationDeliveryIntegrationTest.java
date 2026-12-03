package com.loctell.businessledger.server.notification;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.notification.persistence.NotificationOutboxRepository;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.invitations.OrganizationInvitationService;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliveryCipher;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliveryKeyMaterial;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliverySecretRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.shared.security.TokenHashing;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class InvitationDeliveryIntegrationTest extends PostgresIntegrationSupport {

  @Autowired OrganizationInvitationService invitationService;
  @Autowired NotificationOutboxProcessor outboxProcessor;
  @Autowired RecordingEmailDeliveryGateway recordingGateway;
  @Autowired NotificationOutboxRepository outboxRepository;
  @Autowired InvitationDeliverySecretRepository secretRepository;
  @Autowired InvitationDeliveryCipher cipher;
  @Autowired InvitationDeliveryKeyMaterial keyMaterial;
  @Autowired AppUserRepository appUserRepository;
  @Autowired OrganizationRepository organizationRepository;
  @Autowired OrganizationMembershipRepository membershipRepository;
  @Autowired JdbcClient jdbc;

  UUID orgId;
  UUID adminId;

  @BeforeEach
  void seed() {
    recordingGateway.reset();
    jdbc.sql("DELETE FROM app.notification_outbox").update();
    jdbc.sql("DELETE FROM app.invitation_delivery_ciphertext").update();
    String run = UUID.randomUUID().toString().substring(0, 8);
    adminId = appUserRepository.insert("admin-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
    orgId = organizationRepository.insert("Org " + run, "org-" + run, OrganizationStatus.ACTIVE);
    membershipRepository.insert(orgId, adminId, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
  }

  @Test
  void ciphertextStoresActiveEncryptionKeyId() {
    var created =
        invitationService.createInvitation(adminId, orgId, "kid@example.com", "Kid", OrgRole.MEMBER);
    var secret = secretRepository.findByInvitationId(created.invitation().id()).orElseThrow();
    assertThat(secret.keyId()).isEqualTo(keyMaterial.activeKeyId());
    assertThat(secretRepository.countByKeyId(secret.keyId())).isEqualTo(1);
  }

  @Test
  void deliverySecretIsEncryptedAndNotInOutboxPayload() {
    var created =
        invitationService.createInvitation(adminId, orgId, "deliver@example.com", "Deliver", OrgRole.MEMBER);
    var secret = secretRepository.findByInvitationId(created.invitation().id()).orElseThrow();
    assertThat(secret.ciphertext()).isNotEmpty();
    assertThat(new String(secret.ciphertext(), StandardCharsets.UTF_8))
        .doesNotContain(created.invitationToken());
    var row = outboxRepository.listRecent(1).get(0);
    assertThat(row.payloadJson()).doesNotContain(created.invitationToken());
    assertThat(row.status()).isEqualTo("PENDING");
  }

  @Test
  void successfulDeliveryMarksSentAndDeletesSecret() {
    var created =
        invitationService.createInvitation(adminId, orgId, "sent@example.com", "Sent", OrgRole.MEMBER);
    awaitInvitationSent(created.invitation().id());
    assertThat(secretRepository.findByInvitationId(created.invitation().id())).isEmpty();
    assertThat(secretRepository.countByKeyId(keyMaterial.activeKeyId())).isZero();
    var req = recordingGateway.lastRequest().orElseThrow();
    assertThat(req.recipientEmail()).isEqualTo("sent@example.com");
    String tokenFromUrl = extractToken(req.invitationAcceptUrl());
    assertThat(TokenHashing.constantTimeEquals(
            TokenHashing.hashToken(tokenFromUrl), created.invitation().tokenHash()))
        .isTrue();
  }

  @Test
  void revokedInvitationCancelsOutboxAndRemovesSecret() {
    var created =
        invitationService.createInvitation(adminId, orgId, "revoked@example.com", "Rev", OrgRole.MEMBER);
    invitationService.revoke(adminId, orgId, created.invitation().id());
    assertThat(secretRepository.findByInvitationId(created.invitation().id())).isEmpty();
    outboxProcessor.processSingleMessage();
    String status =
        outboxRepository
            .findStatusByIdempotencyKey(
                NotificationOutboxRepository.invitationIdempotencyKey(created.invitation().id()))
            .orElseThrow();
    assertThat(status).isEqualTo("CANCELLED");
  }

  @Test
  void retryUsesSameDecryptedToken() {
    var created =
        invitationService.createInvitation(adminId, orgId, "retry@example.com", "Retry", OrgRole.MEMBER);
  var secretBefore = secretRepository.findByInvitationId(created.invitation().id()).orElseThrow();
    String firstDecrypt = cipher.decrypt(secretBefore.ciphertext(), secretBefore.keyId());
    awaitInvitationSent(created.invitation().id());
    String tokenFromUrl = extractToken(recordingGateway.lastRequest().orElseThrow().invitationAcceptUrl());
    assertThat(tokenFromUrl).isEqualTo(firstDecrypt);
  }

  void awaitInvitationSent(UUID invitationId) {
    String key = NotificationOutboxRepository.invitationIdempotencyKey(invitationId);
    for (int attempt = 0; attempt < 32; attempt++) {
      outboxProcessor.processSingleMessage();
      var status = outboxRepository.findStatusByIdempotencyKey(key);
      if (status.isPresent()) {
        if ("SENT".equals(status.get())) {
          return;
        }
        if ("CANCELLED".equals(status.get())) {
          throw new AssertionError("Unexpected CANCELLED for " + key);
        }
      }
    }
    throw new AssertionError("Timed out waiting for outbox SENT: " + key);
  }

  private static String extractToken(String url) {
    var components = UriComponentsBuilder.fromUriString(url).build();
    String raw = components.getQueryParams().getFirst("t");
    if (raw == null && components.getFragment() != null) {
      raw = UriComponentsBuilder.fromUriString("http://local/?" + components.getFragment())
              .build()
              .getQueryParams()
              .getFirst("t");
    }
    return URLDecoder.decode(raw, StandardCharsets.UTF_8);
  }
}