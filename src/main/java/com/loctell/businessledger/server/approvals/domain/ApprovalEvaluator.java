package com.loctell.businessledger.server.approvals.domain;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Decides whether a submission's approvals meet its frozen policy. Pure: the caller supplies who is eligible now.
 *
 * <p>The levels are independent (no fixed order). The business level is met by one eligible approver ({@code ANY}) or
 * by every required one ({@code ALL}); when nobody is eligible at that level, an organization admin's approval meets it.
 * The organization level is met by any organization admin's approval. With {@code orgAdminOverride}, an organization
 * admin's approval alone completes the entry.
 */
public final class ApprovalEvaluator {

    private ApprovalEvaluator() {}

    /** One recorded approval and the capacities it counted in. */
    public record Approval(UUID userId, boolean asBusinessApprover, boolean asOrgAdmin) {}

    public record Outcome(boolean businessLevelMet, boolean orgLevelMet, boolean approved, boolean overrideApplied) {}

    /**
     * @param businessApproverPool for {@code ANY}: everyone eligible at the business level now; for {@code ALL}: the
     *     frozen pool still eligible now (these are the people who must all approve)
     */
    public static Outcome evaluate(
            ApproverSource source,
            ApprovalQuorum quorum,
            boolean orgAdminRequired,
            boolean orgAdminOverride,
            Set<UUID> businessApproverPool,
            Collection<Approval> approvals) {
        boolean anyOrgAdmin = approvals.stream().anyMatch(Approval::asOrgAdmin);
        boolean businessMet = businessLevelMet(source, quorum, businessApproverPool, approvals, anyOrgAdmin);
        boolean orgMet = !orgAdminRequired || anyOrgAdmin;
        if (orgAdminOverride && anyOrgAdmin) {
            return new Outcome(businessMet, orgMet, true, !(businessMet && orgMet));
        }
        return new Outcome(businessMet, orgMet, businessMet && orgMet, false);
    }

    private static boolean businessLevelMet(
            ApproverSource source,
            ApprovalQuorum quorum,
            Set<UUID> pool,
            Collection<Approval> approvals,
            boolean anyOrgAdmin) {
        if (source == ApproverSource.NONE) {
            return true;
        }
        if (pool.isEmpty()) {
            // Nobody left who may approve at this level: an organization admin stands in.
            return anyOrgAdmin;
        }
        Set<UUID> approvedAsBusiness = new HashSet<>();
        for (Approval approval : approvals) {
            if (approval.asBusinessApprover()) {
                approvedAsBusiness.add(approval.userId());
            }
        }
        if (quorum == ApprovalQuorum.ANY) {
            return !approvedAsBusiness.isEmpty();
        }
        return approvedAsBusiness.containsAll(pool);
    }

    /** Whether an organization admin's approval would count for anything on this submission. */
    public static boolean orgAdminCanApprove(
            ApproverSource source, boolean orgAdminRequired, boolean orgAdminOverride, Set<UUID> businessApproverPool) {
        return orgAdminRequired
                || orgAdminOverride
                || source == ApproverSource.NONE
                || businessApproverPool.isEmpty();
    }
}
