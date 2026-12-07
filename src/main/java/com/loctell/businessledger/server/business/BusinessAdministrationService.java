package com.loctell.businessledger.server.business;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.business.idempotency.AdminRequestCanonicalizer;
import com.loctell.businessledger.server.business.idempotency.AdminWriteIdempotencyGuard;
import com.loctell.businessledger.server.business.idempotency.AdminWriteOperation;
import com.loctell.businessledger.server.business.domain.BusinessStatus;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class BusinessAdministrationService {

    private final AuthorizationService authorizationService;
    private final BusinessRepository businessRepository;
    private final BusinessUserAssignmentRepository assignmentRepository;
    private final AuditEventRepository auditEventRepository;
    private final AdminWriteIdempotencyGuard idempotencyGuard;

    public BusinessAdministrationService(
            AuthorizationService authorizationService,
            BusinessRepository businessRepository,
            BusinessUserAssignmentRepository assignmentRepository,
            AuditEventRepository auditEventRepository,
            AdminWriteIdempotencyGuard idempotencyGuard) {
        this.authorizationService = authorizationService;
        this.businessRepository = businessRepository;
        this.assignmentRepository = assignmentRepository;
        this.auditEventRepository = auditEventRepository;
        this.idempotencyGuard = idempotencyGuard;
    }

    public List<BusinessRepository.BusinessRow> listManagedBusinesses(UUID callerId, UUID organizationId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        if (authorizationService.isOrganizationAdmin(callerId, organizationId)) {
            return businessRepository.listAllForOrganization(organizationId);
        }
        return assignmentRepository.listActiveForUser(organizationId, callerId).stream()
                .filter(a -> a.businessRole() == BusinessRole.BUSINESS_ADMIN)
                .map(a ->
                        businessRepository
                                .findByOrganizationAndId(organizationId, a.businessId())
                                .orElse(null))
                .filter(b -> b != null)
                .toList();
    }

    @Transactional
    public BusinessRepository.BusinessRow createBusiness(UUID callerId, UUID organizationId, String name) {
        return createBusiness(callerId, organizationId, name, null);
    }

    @Transactional
    public BusinessRepository.BusinessRow createBusiness(
            UUID callerId, UUID organizationId, String name, String idempotencyKey) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        if (name == null || name.isBlank()) {
            throw LedgerValidationException.badRequest("Business name is required");
        }
        byte[] digest = AdminRequestCanonicalizer.businessDigest(organizationId, name);
        var replay =
                idempotencyGuard.matchingResult(
                        organizationId, idempotencyKey, AdminWriteOperation.CREATE_BUSINESS, digest);
        if (replay.isPresent()) {
            return loadBusiness(organizationId, replay.get());
        }
        UUID businessId = businessRepository.insert(organizationId, name);
        auditEventRepository.record(
                callerId, organizationId, "BUSINESS_CREATED", "business", businessId.toString(), name.trim());
        UUID resultId =
                idempotencyGuard.registerOrReplay(
                        organizationId, idempotencyKey, AdminWriteOperation.CREATE_BUSINESS, digest, businessId);
        return loadBusiness(organizationId, resultId);
    }

    private BusinessRepository.BusinessRow loadBusiness(UUID organizationId, UUID businessId) {
        return businessRepository
                .findByOrganizationAndId(organizationId, businessId)
                .orElseThrow(IdempotencyConflictException::new);
    }

    @Transactional
    public BusinessRepository.BusinessRow updateBusinessName(
            UUID callerId, UUID organizationId, UUID businessId, String name) {
        authorizationService.requireBusinessAdministration(callerId, organizationId, businessId);
        if (name == null || name.isBlank()) {
            throw LedgerValidationException.badRequest("Business name is required");
        }
        var business = businessRepository
                .findByOrganizationAndId(organizationId, businessId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (business.status() == BusinessStatus.ARCHIVED) {
            throw LedgerValidationException.badRequest("Archived businesses cannot be renamed");
        }
        if (!businessRepository.updateName(organizationId, businessId, name)) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        auditEventRepository.record(
                callerId,
                organizationId,
                "BUSINESS_RENAMED",
                "business",
                businessId.toString(),
                name.trim());
        return businessRepository.findByOrganizationAndId(organizationId, businessId).orElseThrow();
    }

    @Transactional
    public BusinessRepository.BusinessRow archiveBusiness(UUID callerId, UUID organizationId, UUID businessId, String reason) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        var business = businessRepository
                .findByOrganizationAndId(organizationId, businessId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (business.status() == BusinessStatus.ARCHIVED) {
            return business;
        }
        if (!businessRepository.updateStatus(organizationId, businessId, BusinessStatus.ARCHIVED)) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        String context = reason == null || reason.isBlank() ? null : reason.trim();
        auditEventRepository.record(
                callerId, organizationId, "BUSINESS_ARCHIVED", "business", businessId.toString(), context);
        return businessRepository.findByOrganizationAndId(organizationId, businessId).orElseThrow();
    }

    public boolean canAccessAdministration(UUID callerId, UUID organizationId) {
        try {
            authorizationService.requireActiveMembership(callerId, organizationId);
        } catch (AuthorizationService.AuthorizationException e) {
            return false;
        }
        if (authorizationService.isOrganizationAdmin(callerId, organizationId)) {
            return true;
        }
        return assignmentRepository.listActiveForUser(organizationId, callerId).stream()
                .anyMatch(a -> a.businessRole() == BusinessRole.BUSINESS_ADMIN);
    }
}