package com.loctell.businessledger.server.business;

import com.loctell.businessledger.server.business.authorization.BusinessCapabilityMatrix;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.MembershipRow;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AccessContextService {

    private final OrganizationMembershipRepository membershipRepository;
    private final BusinessRepository businessRepository;
    private final BusinessUserAssignmentRepository assignmentRepository;

    public AccessContextService(
            OrganizationMembershipRepository membershipRepository,
            BusinessRepository businessRepository,
            BusinessUserAssignmentRepository assignmentRepository) {
        this.membershipRepository = membershipRepository;
        this.businessRepository = businessRepository;
        this.assignmentRepository = assignmentRepository;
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
        Map<UUID, BusinessRole> roleByBusiness =
                assignments.stream()
                        .collect(Collectors.toMap(
                                BusinessUserAssignmentRepository.AssignmentRow::businessId,
                                BusinessUserAssignmentRepository.AssignmentRow::businessRole));
        List<BusinessRepository.BusinessRow> businesses =
                businessRepository.listAccessibleToUser(organizationId, userId, orgAdmin);
        List<BusinessAccessView> businessViews = businesses.stream()
                .map(b -> {
                    BusinessRole role = orgAdmin ? null : roleByBusiness.get(b.id());
                    List<String> businessCaps =
                            orgAdmin
                                    ? BusinessCapabilityMatrix.capabilitiesForOrgAdmin()
                                    : role == null
                                            ? List.of()
                                            : BusinessCapabilityMatrix.capabilitiesForBusinessRole(role);
                    return new BusinessAccessView(
                            b.id(),
                            b.name(),
                            b.status().name(),
                            orgAdmin ? null : role == null ? null : role.name(),
                            businessCaps);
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
}