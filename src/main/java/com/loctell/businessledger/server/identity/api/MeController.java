package com.loctell.businessledger.server.identity.api;

import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.PasskeyCredentialRepository;
import com.loctell.businessledger.server.identity.persistence.UserOnboardingRepository;
import com.loctell.businessledger.server.organizations.persistence.MembershipRow;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
    private final UserOnboardingRepository onboardingRepository;
    private final PasskeyCredentialRepository passkeyCredentialRepository;

    public MeController(
            CurrentUserProvider currentUserProvider,
            AppUserRepository appUserRepository,
            OrganizationMembershipRepository membershipRepository,
            UserOnboardingRepository onboardingRepository,
            PasskeyCredentialRepository passkeyCredentialRepository) {
        this.currentUserProvider = currentUserProvider;
        this.appUserRepository = appUserRepository;
        this.membershipRepository = membershipRepository;
        this.onboardingRepository = onboardingRepository;
        this.passkeyCredentialRepository = passkeyCredentialRepository;
    }

    @GetMapping(path = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    public MeResponse me() {
        UUID userId = currentUserProvider.requireUserId();
        var user = appUserRepository.findById(userId).orElseThrow(CurrentUserProvider.UnauthorizedException::new);
        List<OrganizationMembershipView> memberships = membershipRepository.findActiveMembershipsForUser(userId).stream()
                .map(MeController::toView)
                .toList();
        return new MeResponse(
                user.id(), user.loginEmail(), user.displayName(), user.status().name(), memberships, onboarding(userId));
    }

    /**
     * Saves the caller's onboarding choices. Each flag is optional: true sets it, false clears it, absent keeps it.
     * Only affects prompts; it never changes credentials or the password-change requirement.
     */
    @PostMapping(path = "/me/onboarding", produces = MediaType.APPLICATION_JSON_VALUE)
    public OnboardingView updateOnboarding(@RequestBody OnboardingUpdate body) {
        UUID userId = currentUserProvider.requireUserId();
        onboardingRepository.update(
                userId, body.tourCompleted(), body.passwordReminderMuted(), body.passkeyReminderMuted());
        return onboarding(userId);
    }

    private OnboardingView onboarding(UUID userId) {
        var preferences = onboardingRepository.find(userId);
        return new OnboardingView(
                preferences.tourCompleted(),
                preferences.passwordReminderMuted(),
                preferences.passkeyReminderMuted(),
                passkeyCredentialRepository.countActiveByUserId(userId) > 0);
    }

    private static OrganizationMembershipView toView(MembershipRow row) {
        return new OrganizationMembershipView(
                row.organizationId(), row.organizationName(), row.organizationSlug(), row.orgRole().name());
    }

    public record MeResponse(
            UUID userId,
            String loginEmail,
            String displayName,
            String status,
            List<OrganizationMembershipView> organizations,
            OnboardingView onboarding) {}

    public record OrganizationMembershipView(UUID organizationId, String name, String slug, String role) {}

    public record OnboardingView(
            boolean tourCompleted, boolean passwordReminderMuted, boolean passkeyReminderMuted, boolean hasPasskey) {}

    public record OnboardingUpdate(Boolean tourCompleted, Boolean passwordReminderMuted, Boolean passkeyReminderMuted) {}
}
