package com.loctell.businessledger.server.approvals;

import com.loctell.businessledger.server.approvals.domain.ApprovalEvaluator;
import com.loctell.businessledger.server.approvals.domain.ApprovalEvaluator.Approval;
import com.loctell.businessledger.server.approvals.domain.ApprovalQuorum;
import com.loctell.businessledger.server.approvals.domain.ApproverSource;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ApprovalEvaluatorTest {

    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID org = UUID.randomUUID();

    private boolean approved(
            ApproverSource source, ApprovalQuorum quorum, boolean orgRequired, boolean override, Set<UUID> pool,
            Approval... approvals) {
        return ApprovalEvaluator.evaluate(source, quorum, orgRequired, override, pool, List.of(approvals)).approved();
    }

    @Test
    void anyBusinessAdminNeedsOneOfThem() {
        Set<UUID> pool = Set.of(a, b);
        assertThat(approved(ApproverSource.BUSINESS_ADMINS, ApprovalQuorum.ANY, false, false, pool)).isFalse();
        assertThat(approved(ApproverSource.BUSINESS_ADMINS, ApprovalQuorum.ANY, false, false, pool,
                new Approval(a, true, false))).isTrue();
    }

    @Test
    void allBusinessAdminsNeedsEveryOne() {
        Set<UUID> pool = Set.of(a, b);
        assertThat(approved(ApproverSource.BUSINESS_ADMINS, ApprovalQuorum.ALL, false, false, pool,
                new Approval(a, true, false))).isFalse();
        assertThat(approved(ApproverSource.BUSINESS_ADMINS, ApprovalQuorum.ALL, false, false, pool,
                new Approval(a, true, false), new Approval(b, true, false))).isTrue();
    }

    @Test
    void orgAdminRequiredAddsAVerticalLevel() {
        Set<UUID> pool = Set.of(a);
        assertThat(approved(ApproverSource.BUSINESS_ADMINS, ApprovalQuorum.ANY, true, false, pool,
                new Approval(a, true, false))).isFalse();
        assertThat(approved(ApproverSource.BUSINESS_ADMINS, ApprovalQuorum.ANY, true, false, pool,
                new Approval(org, false, true))).isFalse();
        assertThat(approved(ApproverSource.BUSINESS_ADMINS, ApprovalQuorum.ANY, true, false, pool,
                new Approval(org, false, true), new Approval(a, true, false))).isTrue();
    }

    @Test
    void overrideLetsAnOrgAdminCompleteAlone() {
        var outcome = ApprovalEvaluator.evaluate(
                ApproverSource.BUSINESS_ADMINS, ApprovalQuorum.ALL, false, true, Set.of(a, b),
                List.of(new Approval(org, false, true)));
        assertThat(outcome.approved()).isTrue();
        assertThat(outcome.overrideApplied()).isTrue();
    }

    @Test
    void orgAdminStandsInWhenNobodyIsEligible() {
        assertThat(approved(ApproverSource.BUSINESS_ADMINS, ApprovalQuorum.ALL, false, false, Set.of())).isFalse();
        assertThat(approved(ApproverSource.BUSINESS_ADMINS, ApprovalQuorum.ALL, false, false, Set.of(),
                new Approval(org, false, true))).isTrue();
        assertThat(ApprovalEvaluator.orgAdminCanApprove(ApproverSource.BUSINESS_ADMINS, false, false, Set.of())).isTrue();
        assertThat(ApprovalEvaluator.orgAdminCanApprove(ApproverSource.BUSINESS_ADMINS, false, false, Set.of(a))).isFalse();
    }

    @Test
    void orgAdminOnlyPolicy() {
        assertThat(approved(ApproverSource.NONE, ApprovalQuorum.ANY, true, false, Set.of())).isFalse();
        assertThat(approved(ApproverSource.NONE, ApprovalQuorum.ANY, true, false, Set.of(),
                new Approval(org, false, true))).isTrue();
    }
}
