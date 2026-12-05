package com.loctell.businessledger.server.business;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.domain.BusinessStatus;
import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class BusinessAssignmentService {

    private final AuthorizationService authorizationService;
    private final OrganizationMembershipRepository membershipRepository;
    private final BusinessRepository businessRepository;
    private final BusinessUserAssignmentRepository assignmentRepository;
    private final AppUserRepository appUserRepository;
    private final AuditEventRepository auditEventRepository;

    public BusinessAssignmentService(
            AuthorizationService authorizationService,
            OrganizationMembershipRepository membershipRepository,
            BusinessRepository businessRepository,
            BusinessUserAssignmentRepository assignmentRepository,
            AppUserRepository appUserRepository,
            AuditEventRepository auditEventRepository) {
        this.authorizationService = authorizationService;
        this.membershipRepository = membershipRepository;
        this.businessRepository = businessRepository;
        this.assignmentRepository = assignmentRepository;
        this.appUserRepository = appUserRepository;
        this.auditEventRepository = auditEventRepository;
    }

    public List<OrganizationMemberView> listAssignableMembers(UUID callerId, UUID organizationId) {
        authorizationService.requireAssignmentDirectoryRead(callerId, organizationId);
        return membershipRepository.listActiveMemberSummaries(organizationId).stream()
                .map(m -> new OrganizationMemberView(m.userId(), m.displayName(), m.loginEmail(), m.orgRole().name()))
                .toList();
    }

    public List<BusinessAssignmentView> listAssignmentsForOrganization(UUID callerId, UUID organizationId) {
        authorizationService.requireAssignmentDirectoryRead(callerId, organizationId);
        var managedBusinessIds = managedBusinessIds(callerId, organizationId);
        return assignmentRepository.listActiveForOrganization(organizationId).stream()
                .filter(row -> managedBusinessIds.contains(row.businessId()))
                .map(this::toView)
                .toList();
    }

    public List<BusinessAssignmentView> listAssignmentsForBusiness(
            UUID callerId, UUID organizationId, UUID businessId) {
        authorizationService.requireManageBusinessAssignments(callerId, organizationId, businessId);
        ensureActiveBusiness(organizationId, businessId);
        return assignmentRepository.listActiveForBusiness(organizationId, businessId).stream()
                .map(row -> new BusinessAssignmentView(
                        businessId,
                        row.userId(),
                        row.displayName(),
                        row.loginEmail(),
                        row.businessRole().name(),
                        row.assignedAt()))
                .toList();
    }

    @Transactional
    public BusinessAssignmentView assign(UUID callerId, UUID organizationId, UUID businessId, UUID userId, BusinessRole role) {
        authorizationService.requireManageBusinessAssignments(callerId, organizationId, businessId);
        authorizationService.ensureCanAssignBusinessRole(callerId, organizationId, businessId, role);
        ensureActiveBusiness(organizationId, businessId);
        ensureMember(organizationId, userId);
        if (!appUserRepository.findById(userId).isPresent()) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        if (callerId.equals(userId) && role != BusinessRole.BUSINESS_ADMIN) {
            // self-assignment of lower roles is allowed; elevation blocked in ensureCanAssignBusinessRole
        }
        var currentRole = assignmentRepository.findActiveRole(organizationId, userId, businessId);
        if (currentRole.isPresent() && currentRole.get() != role) {
            return changeRole(callerId, organizationId, businessId, userId, role);
        }
        boolean changed = assignmentRepository.assignActive(organizationId, businessId, userId, role);
        if (!changed) {
            if (currentRole.isPresent() && currentRole.get() == role) {
                return loadAssignmentView(organizationId, businessId, userId);
            }
            throw LedgerValidationException.badRequest("Assignment could not be updated");
        }
        auditEventRepository.record(
                callerId,
                organizationId,
                "BUSINESS_ASSIGNMENT_CREATED",
                "business_user_assignment",
                businessId + ":" + userId,
                role.name());
        return loadAssignmentView(organizationId, businessId, userId);
    }

    @Transactional
    public BusinessAssignmentView changeRole(
            UUID callerId, UUID organizationId, UUID businessId, UUID userId, BusinessRole role) {
        authorizationService.requireManageBusinessAssignments(callerId, organizationId, businessId);
        authorizationService.ensureCanAssignBusinessRole(callerId, organizationId, businessId, role);
        ensureActiveBusiness(organizationId, businessId);
        var existing =
                assignmentRepository
                        .findActiveRole(organizationId, userId, businessId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (existing == role) {
            return loadAssignmentView(organizationId, businessId, userId);
        }
        if (!assignmentRepository.changeActiveRole(organizationId, businessId, userId, existing, role)) {
            throw LedgerValidationException.badRequest("Assignment changed concurrently; retry");
        }
        auditEventRepository.record(
                callerId,
                organizationId,
                "BUSINESS_ASSIGNMENT_ROLE_CHANGED",
                "business_user_assignment",
                businessId + ":" + userId,
                existing.name() + "->" + role.name());
        return loadAssignmentView(organizationId, businessId, userId);
    }

    @Transactional
    public void revoke(UUID callerId, UUID organizationId, UUID businessId, UUID userId, String reason) {
        authorizationService.requireManageBusinessAssignments(callerId, organizationId, businessId);
        ensureActiveBusiness(organizationId, businessId);
        var existing =
                assignmentRepository
                        .findActiveRole(organizationId, userId, businessId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (existing == BusinessRole.BUSINESS_ADMIN && !authorizationService.isOrganizationAdmin(callerId, organizationId)) {
            if (callerId.equals(userId)) {
                throw AuthorizationService.AuthorizationException.forbidden();
            }
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        if (!assignmentRepository.revokeActiveAssignment(organizationId, businessId, userId)) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        String context = reason == null || reason.isBlank() ? existing.name() : existing.name() + "; " + reason.trim();
        auditEventRepository.record(
                callerId,
                organizationId,
                "BUSINESS_ASSIGNMENT_REVOKED",
                "business_user_assignment",
                businessId + ":" + userId,
                context);
    }

    public List<BusinessRole> assignableRolesForCaller(UUID callerId, UUID organizationId, UUID businessId) {
        authorizationService.requireManageBusinessAssignments(callerId, organizationId, businessId);
        if (authorizationService.isOrganizationAdmin(callerId, organizationId)) {
            return List.of(BusinessRole.values());
        }
        return List.of(BusinessRole.LEDGER_LOGGER, BusinessRole.LEDGER_VIEWER);
    }

    private BusinessAssignmentView loadAssignmentView(UUID organizationId, UUID businessId, UUID userId) {
        return assignmentRepository.listActiveForBusiness(organizationId, businessId).stream()
                .filter(r -> r.userId().equals(userId))
                .findFirst()
                .map(row -> new BusinessAssignmentView(
                        businessId,
                        row.userId(),
                        row.displayName(),
                        row.loginEmail(),
                        row.businessRole().name(),
                        row.assignedAt()))
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
    }

    private BusinessAssignmentView toView(BusinessUserAssignmentRepository.AssignmentDetailRow row) {
        return new BusinessAssignmentView(
                row.businessId(),
                row.userId(),
                row.displayName(),
                row.loginEmail(),
                row.businessRole().name(),
                row.assignedAt());
    }

    private void ensureActiveBusiness(UUID organizationId, UUID businessId) {
        var business = businessRepository
                .findByOrganizationAndId(organizationId, businessId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (business.status() != BusinessStatus.ACTIVE) {
            throw LedgerValidationException.badRequest("Business is not active");
        }
    }

    private void ensureMember(UUID organizationId, UUID userId) {
        membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
    }

    private Set<UUID> managedBusinessIds(UUID callerId, UUID organizationId) {
        if (authorizationService.isOrganizationAdmin(callerId, organizationId)) {
            return new HashSet<>(
                    businessRepository.listAllForOrganization(organizationId).stream()
                            .map(BusinessRepository.BusinessRow::id)
                            .toList());
        }
        Set<UUID> ids = new HashSet<>();
        for (var a : assignmentRepository.listActiveForUser(organizationId, callerId)) {
            if (a.businessRole() == BusinessRole.BUSINESS_ADMIN) {
                ids.add(a.businessId());
            }
        }
        return ids;
    }

    public record OrganizationMemberView(UUID userId, String displayName, String loginEmail, String orgRole) {}

    public record BusinessAssignmentView(
            UUID businessId,
            UUID userId,
            String displayName,
            String loginEmail,
            String businessRole,
            java.time.Instant assignedAt) {}
}