package com.loctell.businessledger.server.approvals;

import com.loctell.businessledger.server.approvals.domain.ApprovalPolicy;
import com.loctell.businessledger.server.approvals.domain.ApprovalQuorum;
import com.loctell.businessledger.server.approvals.domain.ApproverSource;
import com.loctell.businessledger.server.approvals.persistence.ApprovalPolicyRepository;
import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Approval rules on the Settings page: the organization default (kept with the organization configuration) and
 * per-business overrides with named approvers. Organization admins only. Changes apply to entries submitted afterwards.
 */
@Service
public class ApprovalPolicyService {

    static final int MAX_NAMED_APPROVERS = 50;

    private final AuthorizationService authorizationService;
    private final ApprovalPolicyRepository policyRepository;
    private final BusinessRepository businessRepository;
    private final OrganizationMembershipRepository membershipRepository;
    private final AuditEventRepository auditEventRepository;

    public ApprovalPolicyService(
            AuthorizationService authorizationService,
            ApprovalPolicyRepository policyRepository,
            BusinessRepository businessRepository,
            OrganizationMembershipRepository membershipRepository,
            AuditEventRepository auditEventRepository) {
        this.authorizationService = authorizationService;
        this.policyRepository = policyRepository;
        this.businessRepository = businessRepository;
        this.membershipRepository = membershipRepository;
        this.auditEventRepository = auditEventRepository;
    }

    /** Validates and stores a new organization default. The caller has already checked organization admin. */
    public ApprovalPolicy updateOrganizationDefault(
            UUID callerId,
            UUID organizationId,
            String approverSource,
            String quorum,
            Boolean orgAdminRequired,
            Boolean orgAdminOverride) {
        ApprovalPolicy current = policyRepository.findOrganizationDefault(organizationId);
        ApproverSource source = approverSource == null ? current.approverSource() : parseSource(approverSource);
        if (source == ApproverSource.CUSTOM) {
            throw ApprovalException.validation("Named approvers can be set only for a single business");
        }
        ApprovalPolicy next = new ApprovalPolicy(
                source,
                quorum == null ? current.quorum() : parseQuorum(quorum),
                orgAdminRequired == null ? current.orgAdminRequired() : orgAdminRequired,
                orgAdminOverride == null ? current.orgAdminOverride() : orgAdminOverride,
                List.of());
        requireSomeoneApproves(next.approverSource(), next.orgAdminRequired());
        if (next.equals(current)) {
            return current;
        }
        policyRepository.saveOrganizationDefault(organizationId, next, callerId);
        auditEventRepository.recordWithDetail(
                callerId, organizationId, "ORGANIZATION_APPROVAL_POLICY_UPDATED", "organization",
                organizationId.toString(), "policy", describe(current) + "->" + describe(next));
        return next;
    }

    public BusinessPoliciesView list(UUID callerId, UUID organizationId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        ApprovalPolicy organizationDefault = policyRepository.findOrganizationDefault(organizationId);
        Map<UUID, ApprovalPolicyRepository.BusinessPolicyRow> overrides = policyRepository
                .listBusinessPolicies(organizationId).stream()
                .collect(Collectors.toMap(ApprovalPolicyRepository.BusinessPolicyRow::businessId, row -> row));
        var members = membershipRepository.listActiveMemberSummaries(organizationId).stream()
                .map(m -> new MemberView(m.userId(), m.displayName(), m.orgRole().name()))
                .toList();
        List<BusinessPolicyView> businesses = new ArrayList<>();
        for (var business : businessRepository.listActiveForOrganization(organizationId)) {
            var override = overrides.get(business.id());
            Set<UUID> admins = policyRepository.listActiveBusinessAdminIds(organizationId, business.id());
            businesses.add(new BusinessPolicyView(
                    business.id(),
                    business.name(),
                    override != null,
                    override == null ? organizationDefault.approverSource().name() : override.approverSource().name(),
                    override == null ? organizationDefault.quorum().name() : override.quorum().name(),
                    override == null ? organizationDefault.orgAdminRequired() : override.orgAdminRequired(),
                    override == null ? List.of() : override.customApproverIds(),
                    List.copyOf(admins),
                    override == null ? null : override.updatedAt()));
        }
        return new BusinessPoliciesView(
                new PolicyView(
                        organizationDefault.approverSource().name(),
                        organizationDefault.quorum().name(),
                        organizationDefault.orgAdminRequired(),
                        organizationDefault.orgAdminOverride()),
                businesses,
                members);
    }

    @Transactional
    public BusinessPoliciesView saveBusinessPolicy(
            UUID callerId,
            UUID organizationId,
            UUID businessId,
            String approverSource,
            String quorum,
            Boolean orgAdminRequired,
            List<UUID> approverUserIds) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        businessRepository
                .findByOrganizationAndId(organizationId, businessId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (approverSource == null || quorum == null || orgAdminRequired == null) {
            throw ApprovalException.validation("approverSource, quorum and orgAdminRequired are required");
        }
        ApproverSource source = parseSource(approverSource);
        ApprovalQuorum parsedQuorum = parseQuorum(quorum);
        requireSomeoneApproves(source, orgAdminRequired);
        List<UUID> approvers = List.of();
        if (source == ApproverSource.CUSTOM) {
            Set<UUID> unique = new LinkedHashSet<>(approverUserIds == null ? List.of() : approverUserIds);
            unique.remove(null);
            if (unique.isEmpty()) {
                throw ApprovalException.validation("Choose at least one approver");
            }
            if (unique.size() > MAX_NAMED_APPROVERS) {
                throw ApprovalException.validation("Choose at most " + MAX_NAMED_APPROVERS + " approvers");
            }
            Set<UUID> active = policyRepository.listActiveMemberIds(organizationId);
            if (!active.containsAll(unique)) {
                throw ApprovalException.validation("Every approver must be an active member of the organization");
            }
            approvers = List.copyOf(unique);
        }
        policyRepository.saveBusinessPolicy(
                organizationId, businessId, source, parsedQuorum, orgAdminRequired, approvers, callerId);
        auditEventRepository.recordWithDetail(
                callerId, organizationId, "BUSINESS_APPROVAL_POLICY_UPDATED", "business", businessId.toString(),
                "policy", source + "/" + parsedQuorum + "/orgAdmin=" + orgAdminRequired + "/approvers=" + approvers.size());
        return list(callerId, organizationId);
    }

    @Transactional
    public BusinessPoliciesView clearBusinessPolicy(UUID callerId, UUID organizationId, UUID businessId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        businessRepository
                .findByOrganizationAndId(organizationId, businessId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (policyRepository.deleteBusinessPolicy(organizationId, businessId)) {
            auditEventRepository.record(
                    callerId, organizationId, "BUSINESS_APPROVAL_POLICY_CLEARED", "business", businessId.toString(), null);
        }
        return list(callerId, organizationId);
    }

    private static void requireSomeoneApproves(ApproverSource source, boolean orgAdminRequired) {
        if (source == ApproverSource.NONE && !orgAdminRequired) {
            throw ApprovalException.validation("Someone must approve: require business approvers or an organization admin");
        }
    }

    private static ApproverSource parseSource(String value) {
        try {
            return ApproverSource.valueOf(value.trim());
        } catch (IllegalArgumentException e) {
            throw ApprovalException.validation("Unknown approver source");
        }
    }

    private static ApprovalQuorum parseQuorum(String value) {
        try {
            return ApprovalQuorum.valueOf(value.trim());
        } catch (IllegalArgumentException e) {
            throw ApprovalException.validation("Unknown quorum");
        }
    }

    private static String describe(ApprovalPolicy p) {
        return p.approverSource() + "/" + p.quorum() + "/orgAdmin=" + p.orgAdminRequired() + "/override=" + p.orgAdminOverride();
    }

    public record PolicyView(String approverSource, String quorum, boolean orgAdminRequired, boolean orgAdminOverride) {}

    public record BusinessPolicyView(
            UUID businessId,
            String businessName,
            boolean overridesDefault,
            String approverSource,
            String quorum,
            boolean orgAdminRequired,
            List<UUID> approverUserIds,
            List<UUID> businessAdminUserIds,
            Instant updatedAt) {}

    public record MemberView(UUID userId, String displayName, String orgRole) {}

    public record BusinessPoliciesView(
            PolicyView organizationDefault, List<BusinessPolicyView> businesses, List<MemberView> members) {}
}
