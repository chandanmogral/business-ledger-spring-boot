package com.loctell.businessledger.server.business;

import com.loctell.businessledger.server.approvals.persistence.ApprovalPolicyRepository;
import com.loctell.businessledger.server.business.authorization.BusinessCapabilityMatrix;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccessLevel;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccessGrantRepository;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.MembershipRow;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AccessContextService {

    private final OrganizationMembershipRepository membershipRepository;
    private final BusinessRepository businessRepository;
    private final BusinessUserAssignmentRepository assignmentRepository;
    private final LedgerAccessGrantRepository ledgerAccessGrantRepository;
    private final ApprovalPolicyRepository approvalPolicyRepository;

    public AccessContextService(
            OrganizationMembershipRepository membershipRepository,
            BusinessRepository businessRepository,
            BusinessUserAssignmentRepository assignmentRepository,
            LedgerAccessGrantRepository ledgerAccessGrantRepository,
            ApprovalPolicyRepository approvalPolicyRepository) {
        this.membershipRepository = membershipRepository;
        this.businessRepository = businessRepository;
        this.assignmentRepository = assignmentRepository;
        this.ledgerAccessGrantRepository = ledgerAccessGrantRepository;
        this.approvalPolicyRepository = approvalPolicyRepository;
    }

    public AccessContextResponse buildForUser(UUID userId) {
        List<MembershipRow> memberships = membershipRepository.findActiveMembershipsForUser(userId);
        List<OrganizationAccessContext> organizations = new ArrayList<>();
        for (MembershipRow membership : memberships) {
            organizations.add(buildOrganizationContext(userId, membership));
        }
        return new AccessContextResponse(userId, organizations);
    }

    private OrganizationAccessContext buildOrganizationContext(UUID userId, MembershipRow membership) {
        UUID organizationId = membership.organizationId();
        boolean orgAdmin = membership.orgRole() == OrgRole.ORG_ADMIN;
        List<BusinessUserAssignmentRepository.AssignmentRow> assignments =
                assignmentRepository.listActiveForUser(organizationId, userId);
        Map<UUID, BusinessUserAssignmentRepository.AssignmentRow> assignmentByBusiness =
                assignments.stream()
                        .collect(Collectors.toMap(
                                BusinessUserAssignmentRepository.AssignmentRow::businessId, row -> row));
        List<BusinessRepository.BusinessRow> businesses =
                businessRepository.listAccessibleToUser(organizationId, userId, orgAdmin);
        Map<UUID, Boolean> managerGrantByBusiness = new HashMap<>();
        if (!orgAdmin) {
            for (var grant : ledgerAccessGrantRepository.listActiveGrantsForUser(organizationId, userId)) {
                if (grant.businessId() == null) {
                    continue;
                }
                if (grant.accessLevel() == LedgerAccessLevel.MANAGER) {
                    managerGrantByBusiness.put(grant.businessId(), true);
                }
            }
        }
        // Named approvers (ADR-0004) see the Approvals page for those businesses, whatever their business role.
        Set<UUID> namedApproverBusinesses = orgAdmin
                ? Set.of()
                : new HashSet<>(approvalPolicyRepository.listBusinessesWhereNamedApprover(organizationId, userId));
        Set<UUID> businessIds = new HashSet<>();
        businesses.forEach(b -> businessIds.add(b.id()));
        List<BusinessAccessView> businessViews = businesses.stream()
                .map(b -> {
                    BusinessUserAssignmentRepository.AssignmentRow assignment =
                            orgAdmin ? null : assignmentByBusiness.get(b.id());
                    BusinessRole role = assignment == null ? null : assignment.businessRole();
                    Set<String> businessCaps = new LinkedHashSet<>();
                    if (orgAdmin) {
                        businessCaps.addAll(BusinessCapabilityMatrix.capabilitiesForOrgAdmin());
                    } else if (role != null) {
                        businessCaps.addAll(BusinessCapabilityMatrix.capabilitiesForBusinessRole(role));
                    }
                    boolean selectedScope = assignment != null && "SELECTED".equals(assignment.ledgerScope());
                    if (!selectedScope && Boolean.TRUE.equals(managerGrantByBusiness.get(b.id()))) {
                        mergeLegacyManagerGrantCapabilities(businessCaps);
                    }
                    if (namedApproverBusinesses.contains(b.id())) {
                        businessCaps.add(BusinessCapabilityMatrix.NAV_APPROVALS);
                    }
                    return new BusinessAccessView(
                            b.id(),
                            b.name(),
                            b.status().name(),
                            orgAdmin ? null : role == null ? null : role.name(),
                            List.copyOf(businessCaps));
                })
                .toList();
        List<String> organizationCapabilities =
                orgAdmin ? BusinessCapabilityMatrix.capabilitiesForOrgAdmin() : List.of();
        return new OrganizationAccessContext(
                organizationId,
                membership.organizationName(),
                membership.organizationSlug(),
                membership.orgRole().name(),
                organizationCapabilities,
                organizationCapabilities,
                businessViews);
    }

    public record AccessContextResponse(UUID userId, List<OrganizationAccessContext> organizations) {}

    public record OrganizationAccessContext(
            UUID organizationId,
            String name,
            String slug,
            String orgRole,
            List<String> organizationCapabilities,
            List<String> capabilities,
            List<BusinessAccessView> businesses) {}

    public record BusinessAccessView(
            UUID businessId, String name, String status, String businessRole, List<String> capabilities) {}

    private static void mergeLegacyManagerGrantCapabilities(Set<String> caps) {
        caps.add(BusinessCapabilityMatrix.NAV_NEW_ENTRY);
        caps.add(BusinessCapabilityMatrix.WRITE_LEDGER_ENTRY);
        caps.add(BusinessCapabilityMatrix.WRITE_TRANSFER);
        caps.add(BusinessCapabilityMatrix.WRITE_REVERSAL);
    }
}