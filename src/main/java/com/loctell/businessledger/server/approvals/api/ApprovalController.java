package com.loctell.businessledger.server.approvals.api;

import com.loctell.businessledger.server.approvals.ApprovalException;
import com.loctell.businessledger.server.approvals.EntryApprovalService;
import com.loctell.businessledger.server.approvals.EntryApprovalService.SubmissionView;
import com.loctell.businessledger.server.approvals.domain.SubmissionStatus;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Ledger entry approvals (ADR-0004). Every action re-checks the caller's eligibility on the server. */
@RestController
@RequestMapping("/api/v1/organizations/{organizationId}")
public class ApprovalController {

    private final EntryApprovalService approvalService;
    private final CurrentUserProvider currentUserProvider;

    public ApprovalController(EntryApprovalService approvalService, CurrentUserProvider currentUserProvider) {
        this.approvalService = approvalService;
        this.currentUserProvider = currentUserProvider;
    }

    /** Entries waiting for approval that the caller may see; {@code viewer.canApprove} marks those they can act on. */
    @GetMapping(path = "/approvals/pending", produces = MediaType.APPLICATION_JSON_VALUE)
    public SubmissionList pending(@PathVariable UUID organizationId) {
        return new SubmissionList(approvalService.pending(currentUserProvider.requireUserId(), organizationId), 0, 500);
    }

    /** Approved, rejected and withdrawn entries, newest decision first. */
    @GetMapping(path = "/approvals/history", produces = MediaType.APPLICATION_JSON_VALUE)
    public SubmissionList history(
            @PathVariable UUID organizationId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID businessId,
            @RequestParam(required = false) LocalDate fromDate,
            @RequestParam(required = false) LocalDate toDate,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        SubmissionStatus parsed = parseStatus(status);
        List<SubmissionView> rows = approvalService.history(
                currentUserProvider.requireUserId(), organizationId, parsed, businessId, fromDate, toDate, page, size);
        return new SubmissionList(rows, Math.max(page, 0), Math.min(Math.max(size, 1), 100));
    }

    @GetMapping(path = "/approvals/submissions/{submissionId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public SubmissionView get(@PathVariable UUID organizationId, @PathVariable UUID submissionId) {
        return approvalService.get(currentUserProvider.requireUserId(), organizationId, submissionId);
    }

    @PostMapping(path = "/approvals/submissions/{submissionId}/approve", produces = MediaType.APPLICATION_JSON_VALUE)
    public SubmissionView approve(
            @PathVariable UUID organizationId,
            @PathVariable UUID submissionId,
            @RequestBody(required = false) DecisionRequest body) {
        return approvalService.approve(
                currentUserProvider.requireUserId(), organizationId, submissionId, body == null ? null : body.note());
    }

    @PostMapping(path = "/approvals/submissions/{submissionId}/reject", produces = MediaType.APPLICATION_JSON_VALUE)
    public SubmissionView reject(
            @PathVariable UUID organizationId,
            @PathVariable UUID submissionId,
            @RequestBody(required = false) DecisionRequest body) {
        return approvalService.reject(
                currentUserProvider.requireUserId(), organizationId, submissionId, body == null ? null : body.note());
    }

    /** Sends a waiting entry back to its submitter with a comment saying what to change. */
    @PostMapping(path = "/approvals/submissions/{submissionId}/request-changes", produces = MediaType.APPLICATION_JSON_VALUE)
    public SubmissionView requestChanges(
            @PathVariable UUID organizationId,
            @PathVariable UUID submissionId,
            @RequestBody(required = false) DecisionRequest body) {
        return approvalService.requestChanges(
                currentUserProvider.requireUserId(), organizationId, submissionId, body == null ? null : body.note());
    }

    /** Marks the current revision reviewed. Never approves or rejects. */
    @PostMapping(path = "/approvals/submissions/{submissionId}/review", produces = MediaType.APPLICATION_JSON_VALUE)
    public SubmissionView review(
            @PathVariable UUID organizationId,
            @PathVariable UUID submissionId,
            @RequestBody(required = false) DecisionRequest body) {
        return approvalService.review(
                currentUserProvider.requireUserId(), organizationId, submissionId, body == null ? null : body.note());
    }

    /** The submitter sends an entry that was sent back again, with its corrected details. */
    @PostMapping(path = "/approvals/submissions/{submissionId}/resubmit", produces = MediaType.APPLICATION_JSON_VALUE)
    public SubmissionView resubmit(
            @PathVariable UUID organizationId,
            @PathVariable UUID submissionId,
            @RequestBody ResubmitRequest body) {
        if (body == null || body.revision() == null || body.amountPaise() == null) {
            throw ApprovalException.validation("revision and amountPaise are required");
        }
        EntryEventType eventType = null;
        if (body.eventType() != null && !body.eventType().isBlank()) {
            try {
                eventType = EntryEventType.valueOf(body.eventType().trim());
            } catch (IllegalArgumentException e) {
                throw ApprovalException.validation("Unknown entry type");
            }
        }
        return approvalService.resubmit(
                currentUserProvider.requireUserId(),
                organizationId,
                submissionId,
                new EntryApprovalService.Resubmit(
                        body.revision(),
                        eventType,
                        body.amountPaise(),
                        body.entryDate(),
                        body.description(),
                        body.reference(),
                        body.note()));
    }

    /** The submitter takes back an entry that is still waiting or was sent back. */
    @PostMapping(path = "/approvals/submissions/{submissionId}/withdraw", produces = MediaType.APPLICATION_JSON_VALUE)
    public SubmissionView withdraw(@PathVariable UUID organizationId, @PathVariable UUID submissionId) {
        return approvalService.withdraw(currentUserProvider.requireUserId(), organizationId, submissionId);
    }

    /** Waiting and recently rejected entries on one ledger, shown apart from its posted transactions. */
    @GetMapping(path = "/ledgers/{ledgerId}/submissions", produces = MediaType.APPLICATION_JSON_VALUE)
    public SubmissionList forLedger(@PathVariable UUID organizationId, @PathVariable UUID ledgerId) {
        return new SubmissionList(
                approvalService.forLedger(currentUserProvider.requireUserId(), organizationId, ledgerId), 0, 100);
    }

    /** The approval thread behind a posted entry; {@code submission} is null when it was posted directly. */
    @GetMapping(path = "/ledgers/{ledgerId}/entries/{entryId}/approval", produces = MediaType.APPLICATION_JSON_VALUE)
    public EntryApproval forEntry(
            @PathVariable UUID organizationId, @PathVariable UUID ledgerId, @PathVariable UUID entryId) {
        return new EntryApproval(approvalService
                .forJournalEntry(currentUserProvider.requireUserId(), organizationId, ledgerId, entryId)
                .orElse(null));
    }

    public record EntryApproval(SubmissionView submission) {}

    private static SubmissionStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return SubmissionStatus.valueOf(status.trim());
        } catch (IllegalArgumentException e) {
            throw ApprovalException.validation("Unknown status");
        }
    }

    public record DecisionRequest(String note) {}

    public record ResubmitRequest(
            Integer revision,
            String eventType,
            Long amountPaise,
            LocalDate entryDate,
            String description,
            String reference,
            String note) {}

    public record SubmissionList(List<SubmissionView> submissions, int page, int size) {}
}
