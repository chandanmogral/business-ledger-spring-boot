package com.loctell.businessledger.server.approvals;

import org.springframework.http.HttpStatus;

/** An approval failure with a stable code and a message that is safe to show to the person acting. */
public class ApprovalException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private ApprovalException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public static ApprovalException validation(String message) {
        return new ApprovalException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
    }

    public static ApprovalException notFound() {
        return new ApprovalException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Submission not found");
    }

    public static ApprovalException notPending() {
        return new ApprovalException(
                HttpStatus.CONFLICT, "NOT_PENDING", "This entry is no longer waiting for approval");
    }

    public static ApprovalException alreadyDecided() {
        return new ApprovalException(
                HttpStatus.CONFLICT, "ALREADY_DECIDED", "You have already decided on this entry");
    }

    public static ApprovalException notAnApprover() {
        return new ApprovalException(
                HttpStatus.FORBIDDEN, "NOT_AN_APPROVER", "You cannot approve this entry");
    }

    public static ApprovalException ownSubmission() {
        return new ApprovalException(
                HttpStatus.FORBIDDEN, "OWN_SUBMISSION", "You cannot approve or reject an entry you submitted");
    }

    public static ApprovalException notChangesRequested() {
        return new ApprovalException(
                HttpStatus.CONFLICT, "NOT_CHANGES_REQUESTED", "This entry was not sent back for changes");
    }

    public static ApprovalException staleRevision() {
        return new ApprovalException(
                HttpStatus.CONFLICT, "STALE_REVISION", "This entry changed since you opened it. Reload and try again");
    }

    public static ApprovalException cannotPost() {
        return new ApprovalException(
                HttpStatus.CONFLICT,
                "CANNOT_POST",
                "The entry cannot be posted: its ledger or accounts are no longer active");
    }
}
