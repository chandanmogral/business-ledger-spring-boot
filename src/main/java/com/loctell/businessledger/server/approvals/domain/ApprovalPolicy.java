package com.loctell.businessledger.server.approvals.domain;

import java.util.List;
import java.util.UUID;

/**
 * An approval rule (ADR-0004). {@code customApproverIds} is used only with {@link ApproverSource#CUSTOM}.
 * {@code orgAdminOverride} is organization-wide: an approval by any organization admin completes the entry.
 */
public record ApprovalPolicy(
        ApproverSource approverSource,
        ApprovalQuorum quorum,
        boolean orgAdminRequired,
        boolean orgAdminOverride,
        List<UUID> customApproverIds) {

    public ApprovalPolicy {
        customApproverIds = customApproverIds == null ? List.of() : List.copyOf(customApproverIds);
    }

    public static final ApprovalPolicy DEFAULT =
            new ApprovalPolicy(ApproverSource.BUSINESS_ADMINS, ApprovalQuorum.ANY, false, true, List.of());

    public boolean hasBusinessLevel() {
        return approverSource != ApproverSource.NONE;
    }
}
