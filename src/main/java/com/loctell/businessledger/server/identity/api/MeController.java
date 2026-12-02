package com.loctell.businessledger.server.identity.api;

import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.organizations.persistence.MembershipRow;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class MeController {

    private final CurrentUserProvider currentUserProvider;
    private final AppUserRepository appUserRepository;
    private final OrganizationMembershipRepository membershipRepository;

    public MeController(
            CurrentUserProvider currentUserProvider,
            AppUserRepository appUserRepository,
            OrganizationMembershipRepository membershipRepository) {
        this.currentUserProvider = currentUserProvider;
        this.appUserRepository = appUserRepository;
        this.membershipRepository = membershipRepository;
    }

    @GetMapping(path = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    public MeResponse me() {
        UUID userId = currentUserProvider.requireUserId();
        var user = appUserRepository.findById(userId).orElseThrow(CurrentUserProvider.UnauthorizedException::new);
        List<OrganizationMembershipView> memberships = membershipRepository.findActiveMembershipsForUser(userId).stream()
                .map(MeController::toView)
                .toList();
        return new MeResponse(user.id(), user.loginEmail(), user.displayName(), user.status().name(), memberships);
    }

    private static OrganizationMembershipView toView(MembershipRow row) {
        return new OrganizationMembershipView(
                row.organizationId(), row.organizationName(), row.organizationSlug(), row.orgRole().name());
    }

    public record MeResponse(
            UUID userId, String loginEmail, String displayName, String status, List<OrganizationMembershipView> organizations) {}

    public record OrganizationMembershipView(UUID organizationId, String name, String slug, String role) {}
}