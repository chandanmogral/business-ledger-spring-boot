package com.loctell.businessledger.server.organizations.api;

import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.invitations.OrganizationInvitationService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/invitations")
public class OrganizationInvitationController {

    private final OrganizationInvitationService invitationService;
    private final CurrentUserProvider currentUserProvider;

    public OrganizationInvitationController(
            OrganizationInvitationService invitationService, CurrentUserProvider currentUserProvider) {
        this.invitationService = invitationService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public CreateInvitationResponse create(
            @PathVariable UUID organizationId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateInvitationRequest body) {
        UUID callerId = currentUserProvider.requireUserId();
        var created = invitationService.createInvitation(
                callerId,
                organizationId,
                body.inviteeEmail(),
                body.inviteeDisplayName(),
                body.proposedRole(),
                com.loctell.businessledger.server.business.api.BusinessController.requireIdempotencyKey(idempotencyKey));
        return new CreateInvitationResponse(
                created.invitation().id(),
                created.invitation().inviteeEmail(),
                created.invitation().proposedOrgRole(),
                created.invitation().expiresAt(),
                created.invitationToken());
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<OrganizationInvitationService.InvitationListItem> listPending(@PathVariable UUID organizationId) {
        return invitationService.listPending(currentUserProvider.requireUserId(), organizationId);
    }

    @PostMapping(path = "/{invitationId}/revoke", produces = MediaType.APPLICATION_JSON_VALUE)
    public StatusResponse revoke(@PathVariable UUID organizationId, @PathVariable UUID invitationId) {
        invitationService.revoke(currentUserProvider.requireUserId(), organizationId, invitationId);
        return new StatusResponse("REVOKED");
    }

    public record CreateInvitationRequest(
            @NotBlank @Email String inviteeEmail,
            @NotBlank String inviteeDisplayName,
            @NotNull OrgRole proposedRole) {}

    public record CreateInvitationResponse(
            UUID invitationId,
            String inviteeEmail,
            OrgRole proposedRole,
            java.time.Instant expiresAt,
            String invitationToken) {}

    public record StatusResponse(String status) {}
}