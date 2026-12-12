package com.loctell.businessledger.server.approvals;

import com.loctell.businessledger.server.approvals.EntryApprovalService.ApproverView;
import com.loctell.businessledger.server.approvals.EntryApprovalService.SubmissionView;
import com.loctell.businessledger.server.approvals.domain.ApprovalEvaluator;
import com.loctell.businessledger.server.approvals.domain.ApproverSource;
import com.loctell.businessledger.server.approvals.persistence.ApprovalPolicyRepository;
import com.loctell.businessledger.server.notification.NotificationService;
import com.loctell.businessledger.server.notification.domain.NotificationType;
import com.loctell.businessledger.server.notification.persistence.NotificationRepository.Content;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Turns approval events into notifications (ADR-0005). Approvers need the amount, entry type, ledger and business to
 * decide whether to act now, so those are in the text; descriptions, notes and references are not.
 */
@Component
class ApprovalNotifier {

    private static final String PENDING_LINK = "/approvals";
    private static final String HISTORY_LINK = "/approvals?tab=history";

    private final NotificationService notificationService;
    private final ApprovalPolicyRepository policyRepository;

    ApprovalNotifier(NotificationService notificationService, ApprovalPolicyRepository policyRepository) {
        this.notificationService = notificationService;
        this.policyRepository = policyRepository;
    }

    /** A new or resent entry: everyone who may approve it now. */
    void approvalRequested(UUID organizationId, UUID submitterId, SubmissionView submission, boolean resent) {
        Set<UUID> pool = businessApprovers(submission);
        Set<UUID> recipients = new LinkedHashSet<>(pool);
        boolean orgAdminsMayApprove = ApprovalEvaluator.orgAdminCanApprove(
                ApproverSource.valueOf(submission.policy().approverSource()),
                submission.policy().orgAdminRequired(),
                submission.policy().orgAdminOverride(),
                pool);
        if (orgAdminsMayApprove) {
            recipients.addAll(policyRepository.listActiveOrgAdminIds(organizationId));
        }
        String title = what(submission) + (resent ? " resent for approval" : " waiting for approval");
        String body = where(submission) + " · from " + nameOrSomeone(submission.submittedByDisplayName());
        notificationService.publish(
                organizationId, submitterId, NotificationType.ENTRY_APPROVAL_REQUESTED, recipients,
                content(submission, title, body, PENDING_LINK));
    }

    /** The entry was approved and posted. */
    void approved(UUID organizationId, UUID approverId, SubmissionView submission) {
        String body = where(submission) + " · approved by " + nameOf(approverId, submission.decidedByDisplayName());
        notifyDecision(organizationId, approverId, NotificationType.ENTRY_APPROVED, submission,
                what(submission) + " approved and posted", body, HISTORY_LINK);
    }

    void rejected(UUID organizationId, UUID approverId, SubmissionView submission) {
        String body = where(submission) + " · rejected by " + nameOf(approverId, submission.decidedByDisplayName());
        notifyDecision(organizationId, approverId, NotificationType.ENTRY_REJECTED, submission,
                what(submission) + " rejected", body, HISTORY_LINK);
    }

    void changesRequested(UUID organizationId, UUID approverId, SubmissionView submission) {
        String body = where(submission) + " · sent back by " + nameOf(approverId, null);
        notifyDecision(organizationId, approverId, NotificationType.ENTRY_CHANGES_REQUESTED, submission,
                "Changes asked on " + what(submission), body, PENDING_LINK);
    }

    /** A decision: the entry's approvers and the organization admins, except whoever made it. */
    private void notifyDecision(
            UUID organizationId, UUID actorId, NotificationType type, SubmissionView submission,
            String title, String body, String link) {
        Set<UUID> recipients = new LinkedHashSet<>(businessApprovers(submission));
        recipients.addAll(policyRepository.listActiveOrgAdminIds(organizationId));
        notificationService.publish(organizationId, actorId, type, recipients, content(submission, title, body, link));
    }

    private static Set<UUID> businessApprovers(SubmissionView submission) {
        return submission.progress().businessApprovers().stream()
                .map(ApproverView::userId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Content content(SubmissionView submission, String title, String body, String link) {
        return new Content(title, body, link, submission.businessId(), submission.id());
    }

    /** "₹25,000.00 invoice". */
    static String what(SubmissionView submission) {
        return rupees(submission.amountPaise()) + " " + submission.entryEvent().replace('_', ' ').toLowerCase(Locale.ROOT);
    }

    /** "Shop main · Acme Traders". */
    private static String where(SubmissionView submission) {
        return submission.businessName() == null
                ? submission.ledgerName()
                : submission.ledgerName() + " · " + submission.businessName();
    }

    private String nameOf(UUID userId, String known) {
        if (known != null && !known.isBlank()) {
            return known;
        }
        return nameOrSomeone(policyRepository.displayNames(Set.of(userId)).get(userId));
    }

    private static String nameOrSomeone(String name) {
        return name == null || name.isBlank() ? "someone" : name;
    }

    private static String rupees(long paise) {
        NumberFormat format = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"));
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return "₹" + format.format(BigDecimal.valueOf(paise, 2));
    }
}
