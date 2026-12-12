package com.loctell.businessledger.server.approvals;

import com.loctell.businessledger.server.approvals.EntryApprovalService.SubmissionView;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import com.loctell.businessledger.server.ledger.persistence.JournalEntryRepository;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.EventOutcome;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.organizations.OrganizationConfigurationService;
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
class EntryApprovalIntegrationTest extends PostgresIntegrationSupport {

    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired EntryApprovalService approvalService;
    @Autowired ApprovalPolicyService policyService;
    @Autowired OrganizationConfigurationService configurationService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired BusinessUserAssignmentRepository assignmentRepository;
    @Autowired JournalEntryRepository journalEntryRepository;
    @Autowired JdbcClient jdbc;

    String run;
    UUID org;
    UUID orgAdmin;
    UUID shopAdmin;
    UUID shopAdmin2;
    UUID warehouseAdmin;
    UUID logger;
    UUID viewer;
    UUID shop;
    UUID warehouse;
    UUID shopLedger;

    @BeforeEach
    void seed() {
        run = UUID.randomUUID().toString().substring(0, 8);
        org = organizationRepository.insert("Approvals " + run, "approvals-" + run, OrganizationStatus.ACTIVE);
        orgAdmin = member("org", OrgRole.ORG_ADMIN);
        shopAdmin = member("shop-admin", OrgRole.MEMBER);
        shopAdmin2 = member("shop-admin2", OrgRole.MEMBER);
        warehouseAdmin = member("wh-admin", OrgRole.MEMBER);
        logger = member("logger", OrgRole.MEMBER);
        viewer = member("viewer", OrgRole.MEMBER);
        shop = business("Shop");
        warehouse = business("Warehouse");
        shopLedger = ledgerJournalService
                .createLedger(orgAdmin, org, shop, "Shop main " + run, null, LedgerDirection.RECEIVABLE, Map.of())
                .id();
        assignmentRepository.assignActive(org, shop, shopAdmin, BusinessRole.BUSINESS_ADMIN);
        assignmentRepository.assignActive(org, warehouse, warehouseAdmin, BusinessRole.BUSINESS_ADMIN);
        assignmentRepository.assignActive(org, shop, logger, BusinessRole.LEDGER_LOGGER);
        assignmentRepository.assignActive(org, shop, viewer, BusinessRole.LEDGER_VIEWER);
    }

    @Test
    void approvalOffPostsDirectly() {
        assertThat(post(logger, 10_000, key())).isInstanceOf(EventOutcome.Posted.class);
        assertThat(balance()).isEqualTo(10_000);
    }

    @Test
    void heldEntryStaysOutOfTheLedgerUntilABusinessAdminApproves() {
        enableApprovals(null);
        SubmissionView held = submitted(post(logger, 25_000, key()));
        assertThat(held.status()).isEqualTo("PENDING");
        assertThat(balance()).isZero();
        assertThat(ledgerJournalService.ledgerHistory(orgAdmin, org, shopLedger, null, null, null, 0, 20).entries()).isEmpty();
        assertThat(approvalService.forLedger(logger, org, shopLedger)).extracting(SubmissionView::id).containsExactly(held.id());

        // Business admins post directly; a business admin of another business cannot see or act on it.
        assertThat(post(shopAdmin, 1_000, key())).isInstanceOf(EventOutcome.Posted.class);
        assertThatThrownBy(() -> approvalService.approve(warehouseAdmin, org, held.id(), null))
                .isInstanceOf(ApprovalException.class)
                .hasMessageContaining("not found");
        assertThat(approvalService.pending(warehouseAdmin, org)).isEmpty();
        assertThat(approvalService.pending(shopAdmin, org)).extracting(s -> s.viewer().canApprove()).containsExactly(true);
        assertThatThrownBy(() -> approvalService.approve(logger, org, held.id(), null))
                .isInstanceOf(ApprovalException.class);

        SubmissionView approved = approvalService.approve(shopAdmin, org, held.id(), "ok");
        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(balance()).isEqualTo(26_000);
        var entry = journalEntryRepository.findByOrganizationAndId(org, approved.journalEntryId()).orElseThrow();
        assertThat(entry.createdByUserId()).isEqualTo(logger);
        assertThat(entry.postedByUserId()).isEqualTo(shopAdmin);
        // The posted entry links back to its approval thread, for the submitter and approvers.
        assertThat(approvalService.forJournalEntry(logger, org, shopLedger, entry.id()))
                .hasValueSatisfying(thread -> {
                    assertThat(thread.id()).isEqualTo(held.id());
                    assertThat(thread.activity()).extracting(EntryApprovalService.ActivityView::kind)
                            .containsExactly("SUBMITTED", "APPROVED");
                });
        assertThat(approvalService.forJournalEntry(orgAdmin, org, shopLedger, entry.id())).isPresent();
        // A business admin's own entry was posted directly: no thread.
        var direct = ledgerJournalService.ledgerHistory(orgAdmin, org, shopLedger, null, null, null, 0, 20).entries().stream()
                .map(e -> e.entry())
                .filter(e -> !e.id().equals(entry.id()))
                .findFirst()
                .orElseThrow();
        assertThat(approvalService.forJournalEntry(orgAdmin, org, shopLedger, direct.id())).isEmpty();
        // Approving again is a no-op.
        assertThat(approvalService.approve(shopAdmin, org, held.id(), null).status()).isEqualTo("APPROVED");
        assertThat(balance()).isEqualTo(26_000);
    }

    @Test
    void allBusinessAdminsAndAnOrgAdminMustApprove() {
        assignmentRepository.assignActive(org, shop, shopAdmin2, BusinessRole.BUSINESS_ADMIN);
        enableApprovals(false);
        policyService.saveBusinessPolicy(orgAdmin, org, shop, "BUSINESS_ADMINS", "ALL", true, List.of());
        SubmissionView held = submitted(post(logger, 5_000, key()));
        assertThat(approvalService.approve(shopAdmin, org, held.id(), null).status()).isEqualTo("PENDING");
        assertThat(approvalService.approve(orgAdmin, org, held.id(), null).status()).isEqualTo("PENDING");
        SubmissionView done = approvalService.approve(shopAdmin2, org, held.id(), null);
        assertThat(done.status()).isEqualTo("APPROVED");
        assertThat(done.decisions()).hasSize(3);
        assertThat(balance()).isEqualTo(5_000);
    }

    @Test
    void orgAdminOverrideCompletesAlone() {
        enableApprovals(true);
        policyService.saveBusinessPolicy(orgAdmin, org, shop, "BUSINESS_ADMINS", "ALL", false, List.of());
        SubmissionView held = submitted(post(logger, 7_000, key()));
        assertThat(approvalService.approve(orgAdmin, org, held.id(), null).status()).isEqualTo("APPROVED");
        assertThat(balance()).isEqualTo(7_000);
    }

    @Test
    void withoutOverrideAnOrgAdminCanRejectButNotApprove() {
        enableApprovals(false);
        SubmissionView held = submitted(post(logger, 3_000, key()));
        assertThat(held.viewer().canApprove()).isFalse();
        assertThatThrownBy(() -> approvalService.approve(orgAdmin, org, held.id(), null))
                .isInstanceOf(ApprovalException.class);
        assertThatThrownBy(() -> approvalService.reject(orgAdmin, org, held.id(), " "))
                .isInstanceOf(ApprovalException.class);
        SubmissionView rejected = approvalService.reject(orgAdmin, org, held.id(), "Wrong amount");
        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.decisionNote()).isEqualTo("Wrong amount");
        assertThat(balance()).isZero();
        assertThat(approvalService.history(orgAdmin, org, null, null, null, null, 0, 25))
                .extracting(SubmissionView::id).contains(held.id());
        assertThat(approvalService.history(shopAdmin, org, null, null, null, null, 0, 25))
                .extracting(SubmissionView::id).contains(held.id());
        assertThat(approvalService.history(warehouseAdmin, org, null, null, null, null, 0, 25)).isEmpty();
    }

    @Test
    void namedApproversReplaceBusinessAdmins() {
        enableApprovals(false);
        policyService.saveBusinessPolicy(orgAdmin, org, shop, "CUSTOM", "ANY", false, List.of(viewer, logger));
        SubmissionView held = submitted(post(logger, 4_000, key()));
        // The submitter is never in their own pool, and a business admin who is not named cannot approve.
        assertThat(held.progress().businessApprovers()).extracting(EntryApprovalService.ApproverView::userId)
                .containsExactly(viewer);
        assertThatThrownBy(() -> approvalService.approve(shopAdmin, org, held.id(), null))
                .isInstanceOf(ApprovalException.class);
        assertThat(approvalService.pending(viewer, org)).extracting(SubmissionView::id).containsExactly(held.id());
        assertThat(approvalService.approve(viewer, org, held.id(), null).status()).isEqualTo("APPROVED");
    }

    @Test
    void policyIsFrozenAtSubmission() {
        enableApprovals(false);
        SubmissionView held = submitted(post(logger, 2_000, key()));
        policyService.saveBusinessPolicy(orgAdmin, org, shop, "NONE", "ANY", true, List.of());
        assertThat(approvalService.approve(shopAdmin, org, held.id(), null).status()).isEqualTo("APPROVED");
    }

    @Test
    void sameKeyReturnsSameSubmissionAndWithdrawCloses() {
        enableApprovals(null);
        String key = key();
        SubmissionView first = submitted(post(logger, 9_000, key));
        SubmissionView again = submitted(post(logger, 9_000, key));
        assertThat(again.id()).isEqualTo(first.id());
        assertThatThrownBy(() -> post(logger, 9_001, key)).isInstanceOf(IdempotencyConflictException.class);
        assertThat(ledgerJournalService.lookupIdempotencyWriteStatus(logger, org, key).status()).isEqualTo("submitted");

        assertThatThrownBy(() -> approvalService.withdraw(shopAdmin, org, first.id())).isInstanceOf(ApprovalException.class);
        assertThat(approvalService.withdraw(logger, org, first.id()).status()).isEqualTo("WITHDRAWN");
        assertThatThrownBy(() -> approvalService.approve(shopAdmin, org, first.id(), null))
                .isInstanceOf(ApprovalException.class);
        assertThat(balance()).isZero();
    }

    @Test
    void sendBackThenResubmitStartsANewRevisionUnderTheRule() {
        assignmentRepository.assignActive(org, shop, shopAdmin2, BusinessRole.BUSINESS_ADMIN);
        enableApprovals(false);
        policyService.saveBusinessPolicy(orgAdmin, org, shop, "BUSINESS_ADMINS", "ALL", false, List.of());
        SubmissionView held = submitted(post(logger, 10_000, key()));
        assertThat(held.revision()).isEqualTo(1);

        // One approval on revision 1, then the other admin sends it back.
        approvalService.approve(shopAdmin, org, held.id(), null);
        assertThatThrownBy(() -> approvalService.requestChanges(shopAdmin2, org, held.id(), "  "))
                .isInstanceOf(ApprovalException.class)
                .hasMessageContaining("Write what needs to change");
        assertThatThrownBy(() -> approvalService.requestChanges(logger, org, held.id(), "mine"))
                .isInstanceOf(ApprovalException.class);
        SubmissionView sentBack = approvalService.requestChanges(shopAdmin2, org, held.id(), "Amount should be 120");
        assertThat(sentBack.status()).isEqualTo("CHANGES_REQUESTED");
        assertThat(sentBack.viewer().canApprove()).isFalse();
        assertThatThrownBy(() -> approvalService.approve(shopAdmin2, org, held.id(), null))
                .isInstanceOf(ApprovalException.class);
        // Still visible to approvers and on the ledger for the submitter, who may resend or withdraw.
        assertThat(approvalService.pending(shopAdmin2, org)).extracting(SubmissionView::status).containsExactly("CHANGES_REQUESTED");
        SubmissionView mine = approvalService.forLedger(logger, org, shopLedger).get(0);
        assertThat(mine.viewer().canResubmit()).isTrue();
        assertThat(mine.viewer().canWithdraw()).isTrue();
        assertThat(balance()).isZero();

        // Only the submitter resends, at the current revision.
        var change = new EntryApprovalService.Resubmit(1, null, 12_000, LocalDate.of(2026, 12, 2), "Invoice fixed", "INV-9", "Fixed");
        assertThatThrownBy(() -> approvalService.resubmit(shopAdmin, org, held.id(), change))
                .isInstanceOf(ApprovalException.class);
        assertThatThrownBy(() -> approvalService.resubmit(logger, org, held.id(),
                        new EntryApprovalService.Resubmit(5, null, 12_000, LocalDate.of(2026, 12, 2), "x", null, null)))
                .isInstanceOf(ApprovalException.class)
                .hasMessageContaining("changed since");
        SubmissionView resent = approvalService.resubmit(logger, org, held.id(), change);
        assertThat(resent.status()).isEqualTo("PENDING");
        assertThat(resent.revision()).isEqualTo(2);
        assertThat(resent.amountPaise()).isEqualTo(12_000);
        assertThat(resent.description()).isEqualTo("Invoice fixed");
        // Revision 1's approval no longer counts; both admins must approve again.
        assertThat(resent.decisions()).isEmpty();
        assertThat(resent.progress().businessApprovals()).isZero();
        assertThat(resent.activity()).extracting(EntryApprovalService.ActivityView::kind)
                .containsExactly("SUBMITTED", "APPROVED", "CHANGES_REQUESTED", "RESUBMITTED");
        assertThat(resent.activity().get(2).note()).isEqualTo("Amount should be 120");
        assertThat(resent.activity().get(3).changeSummary())
                .contains("Amount ₹100.00 → ₹120.00")
                .contains("Date 2026-12-01 → 2026-12-02")
                .contains("Reference none → \"INV-9\"");
        assertThatThrownBy(() -> approvalService.resubmit(logger, org, held.id(), change))
                .isInstanceOf(ApprovalException.class);

        assertThat(approvalService.approve(shopAdmin, org, held.id(), null).status()).isEqualTo("PENDING");
        SubmissionView done = approvalService.approve(shopAdmin2, org, held.id(), null);
        assertThat(done.status()).isEqualTo("APPROVED");
        assertThat(balance()).isEqualTo(12_000);
    }

    @Test
    void anEntrySentBackCanStillBeRejectedOrWithdrawn() {
        enableApprovals(null);
        SubmissionView first = submitted(post(logger, 3_000, key()));
        approvalService.requestChanges(shopAdmin, org, first.id(), "Wrong customer");
        assertThat(approvalService.reject(orgAdmin, org, first.id(), "Not ours").status()).isEqualTo("REJECTED");

        SubmissionView second = submitted(post(logger, 4_000, key()));
        approvalService.requestChanges(shopAdmin, org, second.id(), "Check the date");
        assertThat(approvalService.withdraw(logger, org, second.id()).status()).isEqualTo("WITHDRAWN");
        assertThat(balance()).isZero();
    }

    @Test
    void aReviewIsRecordedButNeverApproves() {
        assignmentRepository.assignActive(org, shop, shopAdmin2, BusinessRole.BUSINESS_ADMIN);
        enableApprovals(false);
        SubmissionView held = submitted(post(logger, 6_000, key()));
        assertThat(held.viewer().canReview()).isFalse();

        SubmissionView reviewed = approvalService.review(shopAdmin, org, held.id(), "Matches the bill");
        assertThat(reviewed.status()).isEqualTo("PENDING");
        assertThat(reviewed.reviews()).extracting(EntryApprovalService.ReviewView::userId).containsExactly(shopAdmin);
        assertThat(reviewed.viewer().reviewedByMe()).isTrue();
        assertThat(reviewed.viewer().canReview()).isFalse();
        assertThat(reviewed.viewer().canApprove()).isTrue();
        // Two admins can approve, so neither is the only approver.
        assertThat(reviewed.viewer().soleApprover()).isFalse();
        // Repeating a review changes nothing; the submitter cannot review.
        assertThat(approvalService.review(shopAdmin, org, held.id(), null).reviews()).hasSize(1);
        assertThatThrownBy(() -> approvalService.review(logger, org, held.id(), null))
                .isInstanceOf(ApprovalException.class);
        // Other approvers see who reviewed.
        SubmissionView forOther = approvalService.get(shopAdmin2, org, held.id());
        assertThat(forOther.reviews()).hasSize(1);
        assertThat(forOther.viewer().canReview()).isTrue();
        assertThat(balance()).isZero();

        assertThat(approvalService.approve(shopAdmin2, org, held.id(), null).status()).isEqualTo("APPROVED");
    }

    @Test
    void theOnlyApproverIsToldThatAReviewIsNotEnough() {
        // One business admin, and organization admins approve only where the rule asks for them.
        enableApprovals(false);
        SubmissionView held = submitted(post(logger, 2_000, key()));
        SubmissionView forAdmin = approvalService.get(shopAdmin, org, held.id());
        assertThat(forAdmin.viewer().soleApprover()).isTrue();
        assertThat(approvalService.review(shopAdmin, org, held.id(), null).status()).isEqualTo("PENDING");

        // With the override, organization admins can approve too: no longer the only one.
        enableApprovals(true);
        SubmissionView again = submitted(post(logger, 2_500, key()));
        assertThat(approvalService.get(shopAdmin, org, again.id()).viewer().soleApprover()).isFalse();
    }

    private void enableApprovals(Boolean override) {
        configurationService.update(orgAdmin, org, new OrganizationConfigurationService.ConfigurationChange(
                null, true, null, null, null, override));
    }

    private EventOutcome post(UUID caller, long paise, String key) {
        return ledgerJournalService.submitOrPostEvent(
                caller, org, shopLedger, EntryEventType.INVOICE, paise, LocalDate.of(2026, 12, 1), "Invoice " + paise,
                null, key);
    }

    private static SubmissionView submitted(EventOutcome outcome) {
        assertThat(outcome).isInstanceOf(EventOutcome.Submitted.class);
        return ((EventOutcome.Submitted) outcome).submission();
    }

    private long balance() {
        return ledgerJournalService.getLedger(orgAdmin, org, shopLedger).balancePaise();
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

    private static String key() {
        return "appr-" + UUID.randomUUID();
    }
}
