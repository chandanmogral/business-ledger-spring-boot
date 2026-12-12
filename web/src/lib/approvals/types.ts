import type { PaiseString } from "@/lib/financial/types";

export type ApproverSource = "BUSINESS_ADMINS" | "CUSTOM" | "NONE";
export type ApprovalQuorum = "ANY" | "ALL";
export type SubmissionStatus = "PENDING" | "CHANGES_REQUESTED" | "APPROVED" | "REJECTED" | "WITHDRAWN";

export type ActivityKind =
  | "SUBMITTED"
  | "REVIEWED"
  | "CHANGES_REQUESTED"
  | "RESUBMITTED"
  | "APPROVED"
  | "REJECTED"
  | "WITHDRAWN";

export type SubmissionActivity = {
  kind: ActivityKind;
  userId: string;
  displayName: string | null;
  revision: number;
  note: string | null;
  changeSummary: string | null;
  at: string;
};

export type SubmissionReview = { userId: string; displayName: string | null; note: string | null; reviewedAt: string };

export type SubmissionDecision = {
  userId: string;
  displayName: string | null;
  decision: "APPROVED" | "REJECTED";
  asBusinessApprover: boolean;
  asOrgAdmin: boolean;
  note: string | null;
  decidedAt: string;
};

export type Submission = {
  id: string;
  businessId: string;
  businessName: string;
  ledgerId: string;
  ledgerName: string;
  ledgerDirection: string | null;
  entryEvent: string;
  amountPaise: PaiseString | number;
  entryDate: string;
  description: string;
  reference: string | null;
  status: SubmissionStatus;
  submittedByUserId: string;
  submittedByDisplayName: string | null;
  submittedAt: string;
  decidedAt: string | null;
  decidedByUserId: string | null;
  decidedByDisplayName: string | null;
  decisionNote: string | null;
  journalEntryId: string | null;
  policy: { approverSource: ApproverSource; quorum: ApprovalQuorum; orgAdminRequired: boolean; orgAdminOverride: boolean };
  progress: {
    businessLevelRequired: boolean;
    businessLevelMet: boolean;
    businessApprovalsNeeded: number;
    businessApprovals: number;
    orgAdminRequired: boolean;
    orgLevelMet: boolean;
    businessApprovers: Array<{ userId: string; displayName: string | null; decision: "APPROVED" | "REJECTED" | null }>;
  };
  decisions: SubmissionDecision[];
  /** 1 at first; each resend after a send-back adds one. Approvals and reviews count for the current one only. */
  revision: number;
  reviews: SubmissionReview[];
  activity: SubmissionActivity[];
  viewer: {
    canApprove: boolean;
    canReject: boolean;
    canWithdraw: boolean;
    myDecision: "APPROVED" | "REJECTED" | null;
    canRequestChanges: boolean;
    canReview: boolean;
    canResubmit: boolean;
    reviewedByMe: boolean;
    /** The viewer is the only person who can approve, so a review alone leaves the entry waiting. */
    soleApprover: boolean;
  };
};

export type SubmissionList = { submissions: Submission[]; page: number; size: number };

/** Body of a 202 from posting an entry that is held for approval. */
export type PendingApprovalResult = { pendingApproval: true; submission: Submission };

export function isPendingApprovalResult(value: unknown): value is PendingApprovalResult {
  return (
    typeof value === "object" &&
    value !== null &&
    (value as { pendingApproval?: unknown }).pendingApproval === true &&
    typeof (value as { submission?: unknown }).submission === "object"
  );
}

export type ApprovalRule = {
  approverSource: ApproverSource;
  quorum: ApprovalQuorum;
  orgAdminRequired: boolean;
};

/** One plain sentence for a rule, e.g. "Any business admin, then an organization admin". */
export function describeRule(rule: ApprovalRule, namedCount = 0): string {
  const business =
    rule.approverSource === "NONE"
      ? null
      : rule.approverSource === "CUSTOM"
        ? rule.quorum === "ALL"
          ? namedCount === 1
            ? "The named approver"
            : `All ${namedCount || ""} named approvers`.replace("  ", " ")
          : "Any one named approver"
        : rule.quorum === "ALL"
          ? "Every business admin"
          : "Any one business admin";
  if (!business) {
    return rule.orgAdminRequired ? "An organization admin" : "Nobody (not allowed)";
  }
  return rule.orgAdminRequired ? `${business} and an organization admin` : business;
}

export const STATUS_LABELS: Record<SubmissionStatus, string> = {
  PENDING: "Waiting for approval",
  CHANGES_REQUESTED: "Sent back for changes",
  APPROVED: "Approved",
  REJECTED: "Rejected",
  WITHDRAWN: "Withdrawn",
};

/** Short progress line for a waiting entry, e.g. "1 of 2 business approvals · org admin pending". */
export function progressSummary(submission: Pick<Submission, "progress" | "policy">): string {
  const { progress, policy } = submission;
  const parts: string[] = [];
  if (progress.businessLevelRequired) {
    if (progress.businessApprovalsNeeded === 0) {
      parts.push(progress.businessLevelMet ? "business level done" : "no business approver left: an org admin decides");
    } else if (progress.businessLevelMet) {
      parts.push("business approval done");
    } else {
      parts.push(`${progress.businessApprovals} of ${progress.businessApprovalsNeeded} business approval${progress.businessApprovalsNeeded === 1 ? "" : "s"}`);
    }
  }
  if (progress.orgAdminRequired) {
    parts.push(progress.orgLevelMet ? "org admin approved" : "org admin pending");
  } else if (policy.orgAdminOverride) {
    parts.push("an org admin can approve alone");
  }
  return parts.join(" · ");
}

export const ACTIVITY_LABELS: Record<ActivityKind, string> = {
  SUBMITTED: "sent it for approval",
  REVIEWED: "marked it reviewed",
  CHANGES_REQUESTED: "sent it back for changes",
  RESUBMITTED: "edited and sent it again",
  APPROVED: "approved",
  REJECTED: "rejected",
  WITHDRAWN: "withdrew it",
};

/** The comment that sent the entry back, while it waits for the submitter. */
export function latestChangeRequest(submission: Pick<Submission, "status" | "activity">): SubmissionActivity | null {
  if (submission.status !== "CHANGES_REQUESTED") {
    return null;
  }
  for (let index = submission.activity.length - 1; index >= 0; index -= 1) {
    if (submission.activity[index].kind === "CHANGES_REQUESTED") {
      return submission.activity[index];
    }
  }
  return null;
}
