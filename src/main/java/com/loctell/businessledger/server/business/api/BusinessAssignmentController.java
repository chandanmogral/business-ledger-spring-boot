package com.loctell.businessledger.server.business.api;

import com.loctell.businessledger.server.business.BusinessAssignmentService;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}")
public class BusinessAssignmentController {

    private final BusinessAssignmentService assignmentService;
    private final CurrentUserProvider currentUserProvider;

    public BusinessAssignmentController(
            BusinessAssignmentService assignmentService, CurrentUserProvider currentUserProvider) {
        this.assignmentService = assignmentService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping(path = "/members", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<BusinessAssignmentService.OrganizationMemberView> listMembers(@PathVariable UUID organizationId) {
        return assignmentService.listAssignableMembers(currentUserProvider.requireUserId(), organizationId);
    }

    @GetMapping(path = "/business-assignments", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<BusinessAssignmentService.BusinessAssignmentView> listAssignments(@PathVariable UUID organizationId) {
        return assignmentService.listAssignmentsForOrganization(
                currentUserProvider.requireUserId(), organizationId);
    }

    @GetMapping(path = "/businesses/{businessId}/assignments", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<BusinessAssignmentService.BusinessAssignmentView> listForBusiness(
            @PathVariable UUID organizationId, @PathVariable UUID businessId) {
        return assignmentService.listAssignmentsForBusiness(
                currentUserProvider.requireUserId(), organizationId, businessId);
    }

    @PostMapping(path = "/businesses/{businessId}/assignments", produces = MediaType.APPLICATION_JSON_VALUE)
    public BusinessAssignmentService.BusinessAssignmentView assign(
            @PathVariable UUID organizationId,
            @PathVariable UUID businessId,
            @Valid @RequestBody AssignRequest body) {
        return assignmentService.assign(
                currentUserProvider.requireUserId(), organizationId, businessId, body.userId(), body.businessRole());
    }

    @PatchMapping(path = "/businesses/{businessId}/assignments/{userId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public BusinessAssignmentService.BusinessAssignmentView changeRole(
            @PathVariable UUID organizationId,
            @PathVariable UUID businessId,
            @PathVariable UUID userId,
            @Valid @RequestBody ChangeRoleRequest body) {
        return assignmentService.changeRole(
                currentUserProvider.requireUserId(), organizationId, businessId, userId, body.businessRole());
    }

    @PostMapping(path = "/businesses/{businessId}/assignments/{userId}/revoke", produces = MediaType.APPLICATION_JSON_VALUE)
    public RevokeResponse revoke(
            @PathVariable UUID organizationId,
            @PathVariable UUID businessId,
            @PathVariable UUID userId,
            @Valid @RequestBody(required = false) RevokeRequest body) {
        String reason = body == null ? null : body.reason();
        assignmentService.revoke(
                currentUserProvider.requireUserId(), organizationId, businessId, userId, reason);
        return new RevokeResponse("REVOKED");
    }

    @GetMapping(path = "/businesses/{businessId}/assignable-roles", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<String> assignableRoles(@PathVariable UUID organizationId, @PathVariable UUID businessId) {
        return assignmentService
                .assignableRolesForCaller(currentUserProvider.requireUserId(), organizationId, businessId)
                .stream()
                .map(Enum::name)
                .toList();
    }

    public record AssignRequest(@NotNull UUID userId, @NotNull BusinessRole businessRole) {}

    public record ChangeRoleRequest(@NotNull BusinessRole businessRole) {}

    public record RevokeRequest(String reason) {}

    public record RevokeResponse(String status) {}
}