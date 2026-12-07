package com.loctell.businessledger.server.business;

import com.loctell.businessledger.server.business.domain.BusinessStatus;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.invitations.domain.InvitationStatus;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import com.loctell.businessledger.server.notification.NotificationOutboxProcessor;
import com.loctell.businessledger.server.notification.persistence.NotificationOutboxRepository;
import com.loctell.businessledger.server.organizations.invitations.InvitationAcceptanceService;
import com.loctell.businessledger.server.organizations.invitations.OrganizationInvitationService;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliverySecretRepository;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationIdempotencyReplayRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class AdminCreateIdempotencyIntegrationTest extends PostgresIntegrationSupport {

    @Autowired BusinessAdministrationService businessAdministrationService;
    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired OrganizationInvitationService invitationService;
    @Autowired InvitationAcceptanceService acceptanceService;
    @Autowired NotificationOutboxProcessor outboxProcessor;
    @Autowired NotificationOutboxRepository outboxRepository;
    @Autowired InvitationDeliverySecretRepository deliverySecretRepository;
    @Autowired InvitationIdempotencyReplayRepository replayRepository;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired JdbcClient jdbc;

    UUID orgAdmin;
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
        orgAdmin = appUserRepository.insert("idem-" + run + "@example.com", "Org Admin", UserStatus.ACTIVE).id();
        orgA = organizationRepository.insert("IdemA " + run, "idema-" + run, OrganizationStatus.ACTIVE);
        orgB = organizationRepository.insert("IdemB " + run, "idemb-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgA, orgAdmin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgB, orgAdmin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        ar = account("1100", "AR", GlAccountType.ASSET, NormalBalance.DEBIT);
        sales = account("4000", "Sales", GlAccountType.REVENUE, NormalBalance.CREDIT);
        opening = account("3100", "Opening", GlAccountType.EQUITY, NormalBalance.CREDIT);
        bank = account("1000", "Bank", GlAccountType.ASSET, NormalBalance.DEBIT);
        clearing = account("1150", "Clearing", GlAccountType.ASSET, NormalBalance.DEBIT);
    }

    @Test
    void identicalBusinessRetryReturnsSameRowAndOneAudit() {
        String key = "business-key-" + UUID.randomUUID();
        var first = businessAdministrationService.createBusiness(orgAdmin, orgA, "Shop", key);
        var second = businessAdministrationService.createBusiness(orgAdmin, orgA, "Shop", key);
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.status()).isEqualTo(BusinessStatus.ACTIVE);
        assertThat(auditCount("BUSINESS_CREATED", first.id())).isEqualTo(1);
    }

    @Test
    void changedBusinessPayloadOrOrganizationConflicts() {
        String key = "business-key-" + UUID.randomUUID();
        businessAdministrationService.createBusiness(orgAdmin, orgA, "Shop", key);
        assertThatThrownBy(() -> businessAdministrationService.createBusiness(orgAdmin, orgA, "Other", key))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThatThrownBy(() -> businessAdministrationService.createBusiness(orgAdmin, orgB, "Shop", key))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void concurrentBusinessCreatesOneResource() throws Exception {
        String key = "business-race-" + UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<UUID> left = pool.submit(() -> {
                start.await();
                return businessAdministrationService.createBusiness(orgAdmin, orgA, "Race", key).id();
            });
            Future<UUID> right = pool.submit(() -> {
                start.await();
                return businessAdministrationService.createBusiness(orgAdmin, orgA, "Race", key).id();
            });
            start.countDown();
            assertThat(left.get()).isEqualTo(right.get());
            assertThat(auditCount("BUSINESS_CREATED", left.get())).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void sameKeyUsedForADifferentOperationConflicts() {
        String key = "operation-key-" + UUID.randomUUID();
        var business = businessAdministrationService.createBusiness(orgAdmin, orgA, "Shop", key);
        assertThatThrownBy(() -> createLedger(business.id(), key)).isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void identicalLedgerRetryDoesNotInsertAnotherLedger() {
        var business = businessAdministrationService.createBusiness(orgAdmin, orgA, "Bound");
        String key = "ledger-key-" + UUID.randomUUID();
        var first = createLedger(business.id(), key);
        var second = createLedger(business.id(), key);
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.businessId()).isEqualTo(business.id());
        assertThat(second.id()).isNotEqualTo(business.id());
        assertThat(auditCount("LEDGER_CREATED", first.id())).isEqualTo(1);
    }

    @Test
    void invitationRetryReturnsSameTokenUntilRevoked() {
        String key = "invite-key-" + UUID.randomUUID();
        var first = invitationService.createInvitation(
                orgAdmin, orgA, "person@example.com", "Person", OrgRole.MEMBER, key);
        var second = invitationService.createInvitation(
                orgAdmin, orgA, "person@example.com", "Person", OrgRole.MEMBER, key);
        assertThat(second.invitation().id()).isEqualTo(first.invitation().id());
        assertThat(second.invitationToken()).isEqualTo(first.invitationToken());
        assertThat(invitationService.listPending(orgAdmin, orgA).toString()).doesNotContain(first.invitationToken());
        invitationService.revoke(orgAdmin, orgA, first.invitation().id());
        assertThatThrownBy(() ->
                        invitationService.createInvitation(
                                orgAdmin, orgA, "person@example.com", "Person", OrgRole.MEMBER, key))
                .isInstanceOf(IdempotencyConflictException.class);
        var replacement = invitationService.createInvitation(
                orgAdmin, orgA, "person@example.com", "Person", OrgRole.MEMBER, "invite-new-" + UUID.randomUUID());
        assertThat(replacement.invitation().id()).isNotEqualTo(first.invitation().id());
        assertThat(replayRepository.findByInvitationId(first.invitation().id())).isEmpty();
    }

    @Test
    void deliveredInvitationRetryReturnsSameTokenAfterDeliveryCiphertextIsRemoved() {
        String key = "invite-delivered-" + UUID.randomUUID();
        var first = invitationService.createInvitation(
                orgAdmin, orgA, "delivered@example.com", "Delivered", OrgRole.MEMBER, key);
        awaitInvitationSent(first.invitation().id());
        assertThat(deliverySecretRepository.findByInvitationId(first.invitation().id())).isEmpty();
        var replay = replayRepository.findByInvitationId(first.invitation().id()).orElseThrow();
        assertThat(new String(replay.ciphertext(), StandardCharsets.UTF_8)).doesNotContain(first.invitationToken());
        assertThat(outboxRepository.listRecent(20).toString()).doesNotContain(first.invitationToken());
        var second = invitationService.createInvitation(
                orgAdmin, orgA, "delivered@example.com", "Delivered", OrgRole.MEMBER, key);
        assertThat(second.invitation().id()).isEqualTo(first.invitation().id());
        assertThat(second.invitationToken()).isEqualTo(first.invitationToken());
        assertThat(invitationService.listPending(orgAdmin, orgA).toString()).doesNotContain(first.invitationToken());
    }

    @Test
    void supersededExpiredAndAcceptedInvitationRetriesConflictAndClearReplay() {
        String supersededKey = "invite-super-" + UUID.randomUUID();
        var superseded = invitationService.createInvitation(
                orgAdmin, orgA, "cycle@example.com", "Cycle", OrgRole.MEMBER, supersededKey);
        invitationService.createInvitation(
                orgAdmin, orgA, "cycle@example.com", "Cycle", OrgRole.MEMBER, "invite-replace-" + UUID.randomUUID());
        assertThat(replayRepository.findByInvitationId(superseded.invitation().id())).isEmpty();
        assertThatThrownBy(() ->
                        invitationService.createInvitation(
                                orgAdmin, orgA, "cycle@example.com", "Cycle", OrgRole.MEMBER, supersededKey))
                .isInstanceOf(IdempotencyConflictException.class);

        String expiredKey = "invite-expired-" + UUID.randomUUID();
        var expired = invitationService.createInvitation(
                orgAdmin, orgA, "expired@example.com", "Expired", OrgRole.MEMBER, expiredKey);
        jdbc.sql("UPDATE app.organization_invitation SET expires_at = NOW() - INTERVAL '1 minute' WHERE id = :id")
                .param("id", expired.invitation().id())
                .update();
        assertThatThrownBy(() ->
                        invitationService.createInvitation(
                                orgAdmin, orgA, "expired@example.com", "Expired", OrgRole.MEMBER, expiredKey))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThat(replayRepository.findByInvitationId(expired.invitation().id())).isEmpty();

        String acceptedKey = "invite-accepted-" + UUID.randomUUID();
        var accepted = invitationService.createInvitation(
                orgAdmin, orgA, "accepted@example.com", "Accepted", OrgRole.MEMBER, acceptedKey);
        acceptanceService.acceptAndIssueSession(
                accepted.invitation(),
                new WebAuthnPasskeyService.RegistrationArtifacts(uuidBytes(), uuidBytes(), 0L, "passkey", "internal"));
        assertThat(replayRepository.findByInvitationId(accepted.invitation().id())).isEmpty();
        assertThatThrownBy(() ->
                        invitationService.createInvitation(
                                orgAdmin, orgA, "accepted@example.com", "Accepted", OrgRole.MEMBER, acceptedKey))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void concurrentInvitationCreatesOneResourceAndOneAudit() throws Exception {
        String key = "invite-race-" + UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<UUID> left = pool.submit(() -> {
                start.await();
                return invitationService
                        .createInvitation(orgAdmin, orgA, "race@example.com", "Race", OrgRole.MEMBER, key)
                        .invitation()
                        .id();
            });
            Future<UUID> right = pool.submit(() -> {
                start.await();
                return invitationService
                        .createInvitation(orgAdmin, orgA, "race@example.com", "Race", OrgRole.MEMBER, key)
                        .invitation()
                        .id();
            });
            start.countDown();
            assertThat(left.get()).isEqualTo(right.get());
            assertThat(auditCount("ORG_INVITATION_CREATED", left.get())).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void parallelReplacementWithDifferentKeysAndEmailCaseLeavesOnePendingInvitation() throws Exception {
        String keyA = "replace-a-" + UUID.randomUUID();
        String keyB = "replace-b-" + UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<OrganizationInvitationService.CreatedInvitation> left = pool.submit(() -> {
                start.await();
                return invitationService.createInvitation(
                        orgAdmin, orgA, "Replace@Example.com", "Person", OrgRole.MEMBER, keyA);
            });
            Future<OrganizationInvitationService.CreatedInvitation> right = pool.submit(() -> {
                start.await();
                return invitationService.createInvitation(
                        orgAdmin, orgA, "  replace@example.com ", "Person", OrgRole.MEMBER, keyB);
            });
            start.countDown();
            var first = left.get(20, TimeUnit.SECONDS);
            var second = right.get(20, TimeUnit.SECONDS);
            assertThat(first.invitation().id()).isNotEqualTo(second.invitation().id());
            assertThat(first.invitation().inviteeEmail()).isEqualTo("replace@example.com");
            assertThat(second.invitation().inviteeEmail()).isEqualTo("replace@example.com");
        } catch (ExecutionException ex) {
            throw new AssertionError("Replacement request failed: " + ex.getCause(), ex.getCause());
        } finally {
            pool.shutdownNow();
        }

        var rows = jdbc.sql(
                        """
                        SELECT id, status FROM app.organization_invitation
                        WHERE organization_id = :orgId AND lower(invitee_email) = 'replace@example.com'
                        """)
                .param("orgId", orgA)
                .query((rs, rowNum) -> new InvitationState(rs.getObject("id", UUID.class), rs.getString("status")))
                .list();
        assertThat(rows).hasSize(2);
        assertThat(rows.stream().filter(row -> "PENDING".equals(row.status())).toList()).hasSize(1);
        var pending = rows.stream().filter(row -> "PENDING".equals(row.status())).findFirst().orElseThrow();
        var revoked = rows.stream().filter(row -> "REVOKED".equals(row.status())).findFirst().orElseThrow();
        assertThat(pending.status()).isEqualTo(InvitationStatus.PENDING.name());
        assertThat(deliverySecretRepository.findByInvitationId(pending.id())).isPresent();
        assertThat(replayRepository.findByInvitationId(pending.id())).isPresent();
        assertThat(outboxRepository.findStatusByIdempotencyKey(
                        NotificationOutboxRepository.invitationIdempotencyKey(pending.id())))
                .contains("PENDING");
        assertThat(deliverySecretRepository.findByInvitationId(revoked.id())).isEmpty();
        assertThat(replayRepository.findByInvitationId(revoked.id())).isEmpty();
        assertThat(outboxRepository.findStatusByIdempotencyKey(
                        NotificationOutboxRepository.invitationIdempotencyKey(revoked.id())))
                .contains("CANCELLED");
        Integer pendingCount = jdbc.sql(
                        """
                        SELECT COUNT(*) FROM app.organization_invitation
                        WHERE organization_id = :orgId
                          AND lower(invitee_email) = 'replace@example.com'
                          AND status = 'PENDING'
                        """)
                .param("orgId", orgA)
                .query(Integer.class)
                .single();
        assertThat(pendingCount).isEqualTo(1);
    }

    @Test
    void failedReplacementDoesNotRevokeTheExistingInvitation() {
        var original = invitationService.createInvitation(
                orgAdmin, orgA, "Keep@Example.com", "Keep", OrgRole.MEMBER, "keep-" + UUID.randomUUID());
        jdbc.sql(
                        """
                        CREATE OR REPLACE FUNCTION app.fail_invitation_replacement()
                        RETURNS trigger LANGUAGE plpgsql AS $$
                        BEGIN
                          IF NEW.invitee_display_name = 'FAIL_REPLACEMENT' THEN
                            RAISE EXCEPTION 'forced replacement failure';
                          END IF;
                          RETURN NEW;
                        END;
                        $$
                        """)
                .update();
        jdbc.sql(
                        """
                        CREATE TRIGGER fail_invitation_replacement
                        BEFORE INSERT ON app.organization_invitation
                        FOR EACH ROW EXECUTE FUNCTION app.fail_invitation_replacement()
                        """)
                .update();
        try {
            assertThatThrownBy(() ->
                            invitationService.createInvitation(
                                    orgAdmin,
                                    orgA,
                                    "keep@example.com",
                                    "FAIL_REPLACEMENT",
                                    OrgRole.MEMBER,
                                    "fail-replace-" + UUID.randomUUID()))
                    .isInstanceOf(DataAccessException.class);
        } finally {
            jdbc.sql("DROP TRIGGER IF EXISTS fail_invitation_replacement ON app.organization_invitation")
                    .update();
            jdbc.sql("DROP FUNCTION IF EXISTS app.fail_invitation_replacement()").update();
        }

        String status = jdbc.sql("SELECT status FROM app.organization_invitation WHERE id = :id")
                .param("id", original.invitation().id())
                .query(String.class)
                .single();
        assertThat(status).isEqualTo(InvitationStatus.PENDING.name());
        assertThat(deliverySecretRepository.findByInvitationId(original.invitation().id())).isPresent();
        assertThat(replayRepository.findByInvitationId(original.invitation().id())).isPresent();
        Integer rows = jdbc.sql(
                        """
                        SELECT COUNT(*) FROM app.organization_invitation
                        WHERE organization_id = :orgId AND lower(invitee_email) = 'keep@example.com'
                        """)
                .param("orgId", orgA)
                .query(Integer.class)
                .single();
        assertThat(rows).isEqualTo(1);
    }

    private com.loctell.businessledger.server.ledgers.persistence.LedgerRepository.LedgerRow createLedger(
            UUID businessId, String key) {
        return ledgerJournalService.createLedger(
                orgAdmin,
                orgA,
                businessId,
                "Main",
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
                        clearing),
                key);
    }

    private int auditCount(String action, UUID targetId) {
        Integer count =
                jdbc.sql(
                                """
                                SELECT COUNT(*) FROM app.audit_event
                                WHERE action = :action AND target_id = :targetId
                                """)
                        .param("action", action)
                        .param("targetId", targetId.toString())
                        .query(Integer.class)
                        .single();
        return count == null ? 0 : count;
    }

    private void awaitInvitationSent(UUID invitationId) {
        String outboxKey = NotificationOutboxRepository.invitationIdempotencyKey(invitationId);
        for (int attempt = 0; attempt < 32; attempt++) {
            outboxProcessor.processSingleMessage();
            var status = outboxRepository.findStatusByIdempotencyKey(outboxKey);
            if (status.isPresent() && "SENT".equals(status.get())) {
                return;
            }
        }
        throw new AssertionError("Timed out waiting for invitation delivery");
    }

    private static byte[] uuidBytes() {
        UUID id = UUID.randomUUID();
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putLong(id.getMostSignificantBits());
        buffer.putLong(id.getLeastSignificantBits());
        return buffer.array();
    }

    private record InvitationState(UUID id, String status) {}

    private UUID account(String code, String name, GlAccountType type, NormalBalance balance) {
        return chartOfAccountsService.createAccount(orgAdmin, orgA, code, name, type, balance, null).id();
    }
}
