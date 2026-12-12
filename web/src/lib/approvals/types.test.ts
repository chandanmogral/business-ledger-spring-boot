import { describe, expect, it } from "vitest";
import { describeRule, isPendingApprovalResult, progressSummary } from "./types";

describe("describeRule", () => {
  it("covers the horizontal and vertical combinations", () => {
    expect(describeRule({ approverSource: "BUSINESS_ADMINS", quorum: "ANY", orgAdminRequired: false })).toBe("Any one business admin");
    expect(describeRule({ approverSource: "BUSINESS_ADMINS", quorum: "ALL", orgAdminRequired: true })).toBe(
      "Every business admin and an organization admin",
    );
    expect(describeRule({ approverSource: "NONE", quorum: "ANY", orgAdminRequired: true })).toBe("An organization admin");
    expect(describeRule({ approverSource: "CUSTOM", quorum: "ALL", orgAdminRequired: false }, 3)).toBe("All 3 named approvers");
    expect(describeRule({ approverSource: "CUSTOM", quorum: "ANY", orgAdminRequired: true }, 2)).toBe(
      "Any one named approver and an organization admin",
    );
  });
});

describe("progressSummary", () => {
  const base = {
    policy: { approverSource: "BUSINESS_ADMINS" as const, quorum: "ALL" as const, orgAdminRequired: true, orgAdminOverride: false },
    progress: {
      businessLevelRequired: true,
      businessLevelMet: false,
      businessApprovalsNeeded: 2,
      businessApprovals: 1,
      orgAdminRequired: true,
      orgLevelMet: false,
      businessApprovers: [],
    },
  };
  it("counts business approvals and the org level", () => {
    expect(progressSummary(base)).toBe("1 of 2 business approvals · org admin pending");
  });
  it("explains the org admin stand-in when nobody is eligible", () => {
    expect(
      progressSummary({ ...base, progress: { ...base.progress, businessApprovalsNeeded: 0, orgAdminRequired: false } }),
    ).toBe("no business approver left: an org admin decides");
  });
});

describe("isPendingApprovalResult", () => {
  it("recognises only a held-entry body", () => {
    expect(isPendingApprovalResult({ pendingApproval: true, submission: { id: "x" } })).toBe(true);
    expect(isPendingApprovalResult({ id: "entry" })).toBe(false);
    expect(isPendingApprovalResult(null)).toBe(false);
  });
});
