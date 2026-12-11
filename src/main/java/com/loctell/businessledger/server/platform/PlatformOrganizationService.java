package com.loctell.businessledger.server.platform;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.password.PasswordCredentialRepository;
import com.loctell.businessledger.server.identity.password.PasswordHasher;
import com.loctell.businessledger.server.identity.password.PasswordPolicy;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.UserProfileRepository;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.invitations.OrganizationInvitationService;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository.OrganizationAddress;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository.OrganizationBilling;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository.PlatformOrganizationRow;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Platform-admin management of customer organizations: registration with a directly provisioned first
 * administrator, reversible suspension, and irreversible permanent block. Address and billing values are platform
 * metadata only; they are never returned by tenant APIs or used in ledger reporting.
 */
@Service
public class PlatformOrganizationService {

    /** Same rules as tenant user provisioning ({@code OrganizationUserService}). */
    private static final Pattern USERNAME = Pattern.compile("^[a-z0-9][a-z0-9._-]{1,31}$");

    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Pattern SLUG = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?");
    private static final Pattern POSTAL = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 -]{1,10}[A-Za-z0-9]$");

    /**
     * Billing amounts are whole minor units (the application's paise convention), so only currencies with two
     * minor-unit digits are accepted.
     */
    public static final Set<String> BILLING_CURRENCIES =
            Set.of("INR", "USD", "EUR", "GBP", "AED", "SGD", "AUD", "CAD");

    /** Upper bound keeps amounts exact in JSON numbers (well below 2^53). */
    public static final long MAX_AMOUNT_MINOR = 100_000_000_000_000L;

    private final AuthorizationService authorizationService;
    private final OrganizationRepository organizationRepository;
    private final OrganizationMembershipRepository membershipRepository;
    private final OrganizationInvitationService invitationService;
    private final AppUserRepository appUserRepository;
    private final UserProfileRepository userProfileRepository;
    private final PasswordHasher passwordHasher;
    private final PasswordCredentialRepository passwordCredentialRepository;
    private final SessionTokenService sessionTokenService;
    private final AuditEventRepository auditEventRepository;

    public PlatformOrganizationService(
            AuthorizationService authorizationService,
            OrganizationRepository organizationRepository,
            OrganizationMembershipRepository membershipRepository,
            OrganizationInvitationService invitationService,
            AppUserRepository appUserRepository,
            UserProfileRepository userProfileRepository,
            PasswordHasher passwordHasher,
            PasswordCredentialRepository passwordCredentialRepository,
            SessionTokenService sessionTokenService,
            AuditEventRepository auditEventRepository) {
        this.authorizationService = authorizationService;
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
        this.invitationService = invitationService;
        this.appUserRepository = appUserRepository;
        this.userProfileRepository = userProfileRepository;
        this.passwordHasher = passwordHasher;
        this.passwordCredentialRepository = passwordCredentialRepository;
        this.sessionTokenService = sessionTokenService;
        this.auditEventRepository = auditEventRepository;
    }

    public List<PlatformOrganization> list(UUID callerId) {
        authorizationService.requirePlatformAdmin(callerId);
        return organizationRepository.listPlatformOrganizations().stream()
                .map(PlatformOrganization::from)
                .toList();
    }

    /**
     * Creates the organization, the first administrator's user, profile, password credential and ORG_ADMIN
     * membership in one transaction, and records that user as the organization's primary administrator. Any
     * failure rolls everything back. A new organization is always ACTIVE; blocking is a separate, later action.
     * The password is hashed with the shared {@link PasswordHasher} and marked must-change, as for every
     * admin-provisioned account; neither the password nor its hash is returned. No invitation or delivery secret is
     * created: the platform admin hands the username and temporary password to the customer out of band.
     *
     * <p>Duplicates are prevented by the unique slug and the unique login email/username: a retried submission
     * fails with {@code SLUG_TAKEN} and creates nothing.
     */
    @Transactional
    public CreatedOrganization create(UUID callerId, RegistrationCommand command) {
        authorizationService.requirePlatformAdmin(callerId);
        ValidatedRegistration valid = validate(command);
        if (organizationRepository.findBySlug(valid.slug()).isPresent()) {
            throw PlatformOrganizationException.slugTaken();
        }
        // Email is globally unique. The username only has to be unique inside the new organization, which has no
        // members yet, so the same username may already exist in other organizations.
        if (appUserRepository.findByLoginEmailNormalized(valid.admin().email()).isPresent()) {
            throw PlatformOrganizationException.adminIdentityTaken();
        }
        UUID organizationId;
        UUID adminUserId;
        try {
            organizationId =
                    organizationRepository.insertRegistered(valid.name(), valid.slug(), valid.address(), valid.billing());
            AdminValues admin = valid.admin();
            adminUserId =
                    appUserRepository
                            .insert(admin.email(), admin.firstName() + " " + admin.lastName(), UserStatus.ACTIVE)
                            .id();
            appUserRepository.setLoginUsername(adminUserId, admin.username());
            userProfileRepository.insert(
                    adminUserId, admin.firstName(), admin.lastName(), admin.phone(), null, null, null, null, null, null);
            passwordCredentialRepository.upsert(adminUserId, passwordHasher.hash(command.firstAdmin().password()), true);
            membershipRepository.insert(organizationId, adminUserId, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
            organizationRepository.setPrimaryAdmin(organizationId, adminUserId);
        } catch (DataIntegrityViolationException ex) {
            // A concurrent registration won the race for the slug or the identity.
            String detail = String.valueOf(ex.getMostSpecificCause().getMessage());
            throw detail.contains("organization_slug")
                    ? PlatformOrganizationException.slugTaken()
                    : PlatformOrganizationException.adminIdentityTaken();
        }
        auditEventRepository.record(
                callerId, organizationId, "PLATFORM_ORGANIZATION_CREATED", "organization", organizationId.toString(), null);
        auditEventRepository.record(
                callerId, organizationId, "PLATFORM_FIRST_ADMIN_PROVISIONED", "app_user", adminUserId.toString(), null);
        return new CreatedOrganization(
                PlatformOrganization.from(requireRow(organizationId)),
                new CreatedAdmin(adminUserId, valid.admin().username(), true));
    }

    /** One organization with its primary administrator's contact details, for the platform edit screen. */
    public PlatformOrganizationDetail detail(UUID callerId, UUID organizationId) {
        authorizationService.requirePlatformAdmin(callerId);
        var row = organizationRepository
                .findPlatformOrganization(organizationId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        return new PlatformOrganizationDetail(
                PlatformOrganization.from(row),
                organizationRepository.findPrimaryAdmin(organizationId).map(PrimaryAdminView::from).orElse(null));
    }

    /**
     * Replaces the editable details: address, billing and the primary administrator's name, phone and email.
     * The organization name, slug and the administrator's username are fixed after registration and are not part
     * of this command. A permanently blocked organization is read-only.
     */
    @Transactional
    public PlatformOrganizationDetail updateDetails(UUID callerId, UUID organizationId, DetailsCommand command) {
        authorizationService.requirePlatformAdmin(callerId);
        if (command == null || command.address() == null) {
            throw PlatformOrganizationException.validation("Organization details are incomplete");
        }
        OrganizationAddress address = validateAddress(command.address());
        OrganizationBilling billing = validateBilling(command.billing());
        OrganizationStatus current =
                organizationRepository
                        .lockCustomerStatus(organizationId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (current == OrganizationStatus.PERMANENTLY_BLOCKED) {
            throw PlatformOrganizationException.permanentlyBlocked();
        }
        var primaryAdmin = organizationRepository.findPrimaryAdmin(organizationId).orElse(null);
        AdminContact contact = null;
        if (primaryAdmin != null) {
            if (command.primaryAdmin() == null) {
                throw PlatformOrganizationException.validation("Administrator details are required");
            }
            contact = validateContact(command.primaryAdmin());
            var emailOwner = appUserRepository.findByLoginEmailNormalized(contact.email());
            if (emailOwner.isPresent() && !emailOwner.get().id().equals(primaryAdmin.userId())) {
                throw PlatformOrganizationException.adminIdentityTaken();
            }
        } else if (command.primaryAdmin() != null) {
            throw PlatformOrganizationException.validation("This organization has no primary administrator on record");
        }
        organizationRepository.updateDetails(organizationId, address, billing);
        auditEventRepository.record(
                callerId,
                organizationId,
                "PLATFORM_ORGANIZATION_DETAILS_UPDATED",
                "organization",
                organizationId.toString(),
                null);
        if (contact != null) {
            boolean changed = !contact.email().equalsIgnoreCase(String.valueOf(primaryAdmin.email()))
                    || !contact.firstName().equals(primaryAdmin.firstName())
                    || !contact.lastName().equals(primaryAdmin.lastName())
                    || !contact.phone().equals(primaryAdmin.phone());
            if (changed) {
                try {
                    appUserRepository.updateEmailAndDisplayName(
                            primaryAdmin.userId(), contact.email(), contact.firstName() + " " + contact.lastName());
                } catch (DataIntegrityViolationException ex) {
                    throw PlatformOrganizationException.adminIdentityTaken();
                }
                userProfileRepository.upsertContact(
                        primaryAdmin.userId(), contact.firstName(), contact.lastName(), contact.phone());
                auditEventRepository.record(
                        callerId,
                        organizationId,
                        "PLATFORM_PRIMARY_ADMIN_CONTACT_UPDATED",
                        "app_user",
                        primaryAdmin.userId().toString(),
                        null);
            }
        }
        return detail(callerId, organizationId);
    }

    /**
     * Moves an organization between ACTIVE and SUSPENDED (reversible). A permanently blocked organization can never
     * be changed here, and this cannot set PERMANENTLY_BLOCKED (use {@link #permanentlyBlock}).
     */
    @Transactional
    public PlatformOrganization updateStatus(UUID callerId, UUID organizationId, OrganizationStatus status) {
        authorizationService.requirePlatformAdmin(callerId);
        if (status == null) {
            throw PlatformOrganizationException.validation("Organization status is required");
        }
        if (status == OrganizationStatus.PERMANENTLY_BLOCKED) {
            throw PlatformOrganizationException.validation("Use the permanent block action to block an organization");
        }
        OrganizationStatus current =
                organizationRepository
                        .lockCustomerStatus(organizationId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (current == OrganizationStatus.PERMANENTLY_BLOCKED) {
            throw PlatformOrganizationException.permanentlyBlocked();
        }
        if (organizationRepository.updateReversibleStatus(organizationId, status) != 1) {
            throw PlatformOrganizationException.permanentlyBlocked();
        }
        auditEventRepository.recordWithDetail(
                callerId,
                organizationId,
                "PLATFORM_ORGANIZATION_UPDATED",
                "organization",
                organizationId.toString(),
                "status",
                current.name() + "->" + status.name());
        return PlatformOrganization.from(requireRow(organizationId));
    }

    /**
     * Irreversibly blocks an organization. The caller must repeat the organization's slug as confirmation. Tenant
     * access ends at once: every tenant check requires an ACTIVE organization, pending invitations are revoked, and
     * refresh sessions of the organization's members are revoked so they must sign in again.
     */
    @Transactional
    public PlatformOrganization permanentlyBlock(UUID callerId, UUID organizationId, String reason, String confirmSlug) {
        authorizationService.requirePlatformAdmin(callerId);
        String validReason = required(reason, 500, "A reason is required to permanently block an organization");
        OrganizationStatus current =
                organizationRepository
                        .lockCustomerStatus(organizationId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (current == OrganizationStatus.PERMANENTLY_BLOCKED) {
            throw PlatformOrganizationException.permanentlyBlocked();
        }
        String slug = organizationRepository.findSlug(organizationId);
        if (confirmSlug == null || !slug.equals(confirmSlug.trim().toLowerCase(Locale.ROOT))) {
            throw PlatformOrganizationException.confirmationMismatch();
        }
        applyPermanentBlock(callerId, organizationId, validReason);
        return PlatformOrganization.from(requireRow(organizationId));
    }

    private void applyPermanentBlock(UUID callerId, UUID organizationId, String reason) {
        if (organizationRepository.permanentlyBlock(organizationId, callerId, reason) != 1) {
            throw PlatformOrganizationException.permanentlyBlocked();
        }
        auditEventRepository.recordWithDetail(
                callerId,
                organizationId,
                "PLATFORM_ORGANIZATION_PERMANENTLY_BLOCKED",
                "organization",
                organizationId.toString(),
                "reason",
                reason);
        invitationService.revokeAllPendingForBlockedOrganization(callerId, organizationId);
        for (UUID memberId : membershipRepository.listActiveMemberUserIds(organizationId)) {
            sessionTokenService.revokeAllSessionsForUser(memberId);
        }
    }

    private PlatformOrganizationRow requireRow(UUID organizationId) {
        return organizationRepository
                .findPlatformOrganization(organizationId)
                .orElseThrow(PlatformOrganizationException::notFound);
    }

    private ValidatedRegistration validate(RegistrationCommand command) {
        if (command == null || command.address() == null || command.firstAdmin() == null) {
            throw PlatformOrganizationException.validation("Organization details are incomplete");
        }
        String name = required(command.name(), 120, "Organization name is required");
        String slug = command.slug() == null ? "" : command.slug().trim().toLowerCase(Locale.ROOT);
        if (!SLUG.matcher(slug).matches() || PasswordPolicy.isPlatformRealm(slug)) {
            throw PlatformOrganizationException.validation(
                    "Slug must be 1-40 lowercase letters, digits or hyphens, starting and ending with a letter or digit");
        }

        OrganizationAddress address = validateAddress(command.address());
        OrganizationBilling billing = validateBilling(command.billing());

        FirstAdminInput f = command.firstAdmin();
        AdminContact contact =
                validateContact(new AdminContactInput(f.firstName(), f.lastName(), f.phone(), f.email()));
        String username = required(f.username(), 32, "Username is required").toLowerCase(Locale.ROOT);
        if (!USERNAME.matcher(username).matches()) {
            throw PlatformOrganizationException.validation(
                    "Username must be 2-32 lowercase letters, digits, dots, hyphens or underscores");
        }
        try {
            PasswordPolicy.requireReplacementPassword(f.password());
        } catch (IllegalArgumentException ex) {
            throw PlatformOrganizationException.passwordPolicy();
        }
        var admin = new AdminValues(contact.firstName(), contact.lastName(), contact.phone(), contact.email(), username);
        return new ValidatedRegistration(name, slug, address, billing, admin);
    }

    private static OrganizationAddress validateAddress(AddressInput a) {
        String postal = required(a.postalCode(), 12, "Postal code is required");
        if (!POSTAL.matcher(postal).matches()) {
            throw PlatformOrganizationException.validation("Postal code is invalid");
        }
        return new OrganizationAddress(
                required(a.addressLine1(), 200, "Address line 1 is required"),
                optional(a.addressLine2(), 200, "Address line 2 is too long"),
                required(a.city(), 80, "City is required"),
                required(a.stateRegion(), 80, "State or province is required"),
                postal,
                required(a.country(), 80, "Country is required"));
    }

    /**
     * Every billing field is optional. What is given must still be valid: a well-formed email, nonnegative amounts,
     * a paid-through date not before the bill date, and a supported currency, which is required once an amount is
     * entered (an amount means nothing without one). A missing billing object is treated as all fields empty.
     */
    private static OrganizationBilling validateBilling(BillingInput b) {
        if (b == null) {
            return new OrganizationBilling(null, null, null, null, null, null, null);
        }
        if (b.paidThroughDate() != null && b.billDate() != null && b.paidThroughDate().isBefore(b.billDate())) {
            throw PlatformOrganizationException.validation("Paid-through date cannot be before the bill date");
        }
        String billingEmail = optional(b.billingEmail(), 200, "Billing email is too long");
        if (billingEmail != null) {
            billingEmail = billingEmail.toLowerCase(Locale.ROOT);
            if (!EMAIL.matcher(billingEmail).matches()) {
                throw PlatformOrganizationException.validation("Billing email is invalid");
            }
        }
        Long billingAmount = amount(b.billingAmountMinor(), "Billing amount");
        Long pendingAmount = amount(b.pendingAmountMinor(), "Pending amount");
        String currency = b.currency() == null || b.currency().isBlank() ? null : b.currency().trim().toUpperCase(Locale.ROOT);
        if (currency != null && !BILLING_CURRENCIES.contains(currency)) {
            throw PlatformOrganizationException.validation("Currency is not supported");
        }
        if (currency == null && (billingAmount != null || pendingAmount != null)) {
            throw PlatformOrganizationException.validation("Choose a currency for the billing amounts");
        }
        return new OrganizationBilling(
                b.billDate(),
                billingEmail,
                b.paidThroughDate(),
                billingAmount,
                pendingAmount,
                currency,
                optional(b.managerName(), 120, "Manager name is too long"));
    }

    private static AdminContact validateContact(AdminContactInput input) {
        String email = required(input.email(), 200, "Administrator email is required").toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches()) {
            throw PlatformOrganizationException.validation("Administrator email is invalid");
        }
        return new AdminContact(
                required(input.firstName(), 80, "First name is required"),
                required(input.lastName(), 80, "Last name is required"),
                phone(input.phone()),
                email);
    }

    private static Long amount(Long value, String label) {
        if (value == null) {
            return null;
        }
        if (value < 0 || value > MAX_AMOUNT_MINOR) {
            throw PlatformOrganizationException.validation(label + " must be zero or more");
        }
        return value;
    }

    private static String required(String value, int max, String message) {
        if (value == null || value.isBlank()) {
            throw PlatformOrganizationException.validation(message);
        }
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            throw PlatformOrganizationException.validation(message.replace(" is required", "") + " is too long");
        }
        return trimmed;
    }

    private static String optional(String value, int max, String message) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            throw PlatformOrganizationException.validation(message);
        }
        return trimmed;
    }

    private static String phone(String value) {
        String phone = required(value, 20, "Phone is required");
        long digits = phone.chars().filter(Character::isDigit).count();
        if (digits < 7 || !phone.matches("[0-9+().\\- ]+")) {
            throw PlatformOrganizationException.validation("Phone number is invalid");
        }
        return phone;
    }

    public record AddressInput(
            String addressLine1, String addressLine2, String city, String stateRegion, String postalCode, String country) {}

    public record BillingInput(
            LocalDate billDate,
            String billingEmail,
            LocalDate paidThroughDate,
            Long billingAmountMinor,
            Long pendingAmountMinor,
            String currency,
            String managerName) {}

    /** {@link #toString()} is redacted so the password can never reach a log line through this record. */
    public record FirstAdminInput(
            String firstName, String lastName, String phone, String email, String username, String password) {
        @Override
        public String toString() {
            return "FirstAdminInput[username=" + username + ", password=<redacted>]";
        }
    }

    public record RegistrationCommand(
            String name, String slug, AddressInput address, BillingInput billing, FirstAdminInput firstAdmin) {}

    /** The administrator's editable contact details. The username is fixed and has no field here. */
    public record AdminContactInput(String firstName, String lastName, String phone, String email) {}

    /** Editable organization details. Name and slug are fixed after registration and have no field here. */
    public record DetailsCommand(AddressInput address, BillingInput billing, AdminContactInput primaryAdmin) {}

    public record PrimaryAdminView(
            UUID userId, String username, String firstName, String lastName, String phone, String email) {
        static PrimaryAdminView from(OrganizationRepository.PrimaryAdmin admin) {
            return new PrimaryAdminView(
                    admin.userId(), admin.username(), admin.firstName(), admin.lastName(), admin.phone(), admin.email());
        }
    }

    public record PlatformOrganizationDetail(PlatformOrganization organization, PrimaryAdminView primaryAdmin) {}

    public record PlatformOrganization(
            UUID id,
            String name,
            String slug,
            String status,
            Instant createdAt,
            OrganizationAddress address,
            OrganizationBilling billing,
            Instant permanentlyBlockedAt,
            String permanentBlockReason) {

        static PlatformOrganization from(PlatformOrganizationRow row) {
            return new PlatformOrganization(
                    row.id(),
                    row.name(),
                    row.slug(),
                    row.status().name(),
                    row.createdAt(),
                    row.address(),
                    row.billing(),
                    row.permanentlyBlockedAt(),
                    row.permanentBlockReason());
        }
    }

    /** Only what the UI needs: no password, hash, token, or invitation secret. */
    public record CreatedAdmin(UUID userId, String username, boolean passwordChangeRequired) {}

    public record CreatedOrganization(PlatformOrganization organization, CreatedAdmin firstAdmin) {}

    private record AdminValues(String firstName, String lastName, String phone, String email, String username) {}

    private record AdminContact(String firstName, String lastName, String phone, String email) {}

    private record ValidatedRegistration(
            String name,
            String slug,
            OrganizationAddress address,
            OrganizationBilling billing,
            AdminValues admin) {}
}
