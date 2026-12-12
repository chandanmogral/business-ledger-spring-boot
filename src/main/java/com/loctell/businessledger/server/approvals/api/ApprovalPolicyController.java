package com.loctell.businessledger.server.approvals.api;

import com.loctell.businessledger.server.approvals.ApprovalPolicyService;
import com.loctell.businessledger.server.approvals.ApprovalPolicyService.BusinessPoliciesView;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Per-business approval rules for the Settings page. Organization admins only. The organization default is part of
 * {@code /settings/configuration}.
 */
@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/settings/approval-policies")
public class ApprovalPolicyController {

    private final ApprovalPolicyService policyService;
    private final CurrentUserProvider currentUserProvider;

    public ApprovalPolicyController(ApprovalPolicyService policyService, CurrentUserProvider currentUserProvider) {
        this.policyService = policyService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public BusinessPoliciesView list(@PathVariable UUID organizationId) {
        return policyService.list(currentUserProvider.requireUserId(), organizationId);
    }

    /** Sets this business's own rule, replacing the organization default for entries submitted from now on. */
    @PutMapping(
            path = "/{businessId}",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public BusinessPoliciesView save(
            @PathVariable UUID organizationId, @PathVariable UUID businessId, @RequestBody BusinessPolicyRequest body) {
        return policyService.saveBusinessPolicy(
                currentUserProvider.requireUserId(),
                organizationId,
                businessId,
                body.approverSource(),
                body.quorum(),
                body.orgAdminRequired(),
                body.approverUserIds());
    }

    /** Goes back to the organization default for this business. */
    @DeleteMapping(path = "/{businessId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public BusinessPoliciesView clear(@PathVariable UUID organizationId, @PathVariable UUID businessId) {
        return policyService.clearBusinessPolicy(currentUserProvider.requireUserId(), organizationId, businessId);
    }

    public record BusinessPolicyRequest(
            String approverSource, String quorum, Boolean orgAdminRequired, List<UUID> approverUserIds) {}
}
