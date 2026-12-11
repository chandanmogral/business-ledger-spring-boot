package com.loctell.businessledger.server.identity.account;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.identity.password.PasswordCredentialRepository;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.PasskeyCredentialRepository;
import com.loctell.businessledger.server.identity.persistence.UserProfileRepository;
import com.loctell.businessledger.server.identity.persistence.UserProfileRepository.Profile;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The signed-in user's own account details for the Settings page. Anyone may read and edit their own name, phones
 * and postal address. Sign-in email and username are shown but fixed here: they are managed by an organization or
 * platform admin, since they decide how the account signs in.
 */
@Service
public class AccountProfileService {

    private static final Pattern PHONE = Pattern.compile("^[0-9+().\\- ]{7,20}$");
    private static final Pattern POSTAL = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 -]{1,10}[A-Za-z0-9]$");

    private final AppUserRepository appUserRepository;
    private final UserProfileRepository userProfileRepository;
    private final PasswordCredentialRepository passwordCredentialRepository;
    private final PasskeyCredentialRepository passkeyCredentialRepository;
    private final AuditEventRepository auditEventRepository;

    public AccountProfileService(
            AppUserRepository appUserRepository,
            UserProfileRepository userProfileRepository,
            PasswordCredentialRepository passwordCredentialRepository,
            PasskeyCredentialRepository passkeyCredentialRepository,
            AuditEventRepository auditEventRepository) {
        this.appUserRepository = appUserRepository;
        this.userProfileRepository = userProfileRepository;
        this.passwordCredentialRepository = passwordCredentialRepository;
        this.passkeyCredentialRepository = passkeyCredentialRepository;
        this.auditEventRepository = auditEventRepository;
    }

    public AccountView get(UUID userId) {
        var user = appUserRepository.findById(userId).orElseThrow(CurrentUserProvider.UnauthorizedException::new);
        var profile = userProfileRepository.findByUserId(userId).orElse(null);
        String[] names = splitDisplayName(user.displayName());
        return new AccountView(
                user.id(),
                user.loginEmail(),
                appUserRepository.findLoginUsername(userId).orElse(null),
                user.displayName(),
                profile != null ? profile.firstName() : names[0],
                profile != null ? profile.lastName() : names[1],
                profile != null ? profile.phonePrimary() : null,
                profile != null ? profile.phoneSecondary() : null,
                profile != null ? profile.addressLine1() : null,
                profile != null ? profile.addressLine2() : null,
                profile != null ? profile.city() : null,
                profile != null ? profile.stateRegion() : null,
                profile != null ? profile.postalCode() : null,
                passwordCredentialRepository.findByUserId(userId).isPresent(),
                passkeyCredentialRepository.countActiveByUserId(userId));
    }

    @Transactional
    public AccountView update(UUID userId, ProfileCommand command) {
        if (command == null) {
            throw LedgerValidationException.badRequest("Account details are required");
        }
        String postal = optional(command.postalCode(), 12);
        if (postal != null && !POSTAL.matcher(postal).matches()) {
            throw LedgerValidationException.badRequest("Postal code is invalid");
        }
        var profile = new Profile(
                required(command.firstName(), 80, "First name is required"),
                required(command.lastName(), 80, "Last name is required"),
                phone(required(command.phonePrimary(), 20, "Phone is required")),
                phoneOrNull(optional(command.phoneSecondary(), 20)),
                optional(command.addressLine1(), 200),
                optional(command.addressLine2(), 200),
                optional(command.city(), 80),
                optional(command.stateRegion(), 80),
                postal);
        appUserRepository.findById(userId).orElseThrow(CurrentUserProvider.UnauthorizedException::new);
        userProfileRepository.upsert(userId, profile);
        appUserRepository.updateDisplayName(userId, profile.firstName() + " " + profile.lastName());
        auditEventRepository.record(userId, null, "ACCOUNT_PROFILE_UPDATED", "app_user", userId.toString(), null);
        return get(userId);
    }

    private static String[] splitDisplayName(String displayName) {
        String trimmed = displayName == null ? "" : displayName.trim();
        int space = trimmed.indexOf(' ');
        return space < 0 ? new String[] {trimmed, ""} : new String[] {trimmed.substring(0, space), trimmed.substring(space + 1).trim()};
    }

    private static String required(String value, int max, String message) {
        String trimmed = optional(value, max);
        if (trimmed == null) {
            throw LedgerValidationException.badRequest(message);
        }
        return trimmed;
    }

    private static String optional(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            throw LedgerValidationException.badRequest("A value is too long");
        }
        return trimmed;
    }

    private static String phone(String value) {
        if (!PHONE.matcher(value).matches() || value.replaceAll("\\D", "").length() < 7) {
            throw LedgerValidationException.badRequest("Phone number is invalid");
        }
        return value;
    }

    private static String phoneOrNull(String value) {
        return value == null ? null : phone(value);
    }

    public record ProfileCommand(
            String firstName,
            String lastName,
            String phonePrimary,
            String phoneSecondary,
            String addressLine1,
            String addressLine2,
            String city,
            String stateRegion,
            String postalCode) {}

    /** Email and username are read-only here. Passkey count and password presence drive the security section. */
    public record AccountView(
            UUID userId,
            String loginEmail,
            String username,
            String displayName,
            String firstName,
            String lastName,
            String phonePrimary,
            String phoneSecondary,
            String addressLine1,
            String addressLine2,
            String city,
            String stateRegion,
            String postalCode,
            boolean hasPassword,
            long passkeyCount) {}
}
