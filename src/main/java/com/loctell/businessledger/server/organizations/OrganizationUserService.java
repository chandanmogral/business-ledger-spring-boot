package com.loctell.businessledger.server.organizations;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.idempotency.AdminRequestCanonicalizer;
import com.loctell.businessledger.server.business.idempotency.AdminWriteIdempotencyGuard;
import com.loctell.businessledger.server.business.idempotency.AdminWriteOperation;
import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.password.PasswordCredentialRepository;
import com.loctell.businessledger.server.identity.password.PasswordHasher;
import com.loctell.businessledger.server.identity.password.PasswordPolicy;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.UserProfileRepository;
import com.loctell.businessledger.server.identity.session.JwtTokenService;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository;
import com.loctell.businessledger.server.notification.NotificationService;
import com.loctell.businessledger.server.notification.domain.NotificationType;
import com.loctell.businessledger.server.notification.persistence.NotificationRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class OrganizationUserService {

    private static final Pattern USERNAME = Pattern.compile("^[a-z0-9][a-z0-9._-]{1,31}$");
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final AuthorizationService authorizationService;
    private final AppUserRepository appUserRepository;
    private final UserProfileRepository userProfileRepository;
    private final PasswordHasher passwordHasher;
    private final PasswordCredentialRepository passwordCredentialRepository;
    private final OrganizationMembershipRepository membershipRepository;
    private final OrganizationRepository organizationRepository;
    private final BusinessRepository businessRepository;
    private final BusinessUserAssignmentRepository assignmentRepository;
    private final LedgerRepository ledgerRepository;
    private final AuditEventRepository auditEventRepository;
    private final AdminWriteIdempotencyGuard idempotencyGuard;
    private final JwtTokenService jwtTokenService;
    private final JdbcClient jdbc;
    private final NotificationService notificationService;

    public OrganizationUserService(
            AuthorizationService authorizationService,
            AppUserRepository appUserRepository,
            UserProfileRepository userProfileRepository,
            PasswordHasher passwordHasher,
            PasswordCredentialRepository passwordCredentialRepository,
            OrganizationMembershipRepository membershipRepository,
            OrganizationRepository organizationRepository,
            BusinessRepository businessRepository,
            BusinessUserAssignmentRepository assignmentRepository,
            LedgerRepository ledgerRepository,
            AuditEventRepository auditEventRepository,
            AdminWriteIdempotencyGuard idempotencyGuard,
            JwtTokenService jwtTokenService,
            JdbcClient jdbc,
            NotificationService notificationService) {
        this.authorizationService = authorizationService;
        this.appUserRepository = appUserRepository;
        this.userProfileRepository = userProfileRepository;
        this.passwordHasher = passwordHasher;
        this.passwordCredentialRepository = passwordCredentialRepository;
        this.membershipRepository = membershipRepository;
        this.organizationRepository = organizationRepository;
        this.businessRepository = businessRepository;
        this.assignmentRepository = assignmentRepository;
        this.ledgerRepository = ledgerRepository;
        this.auditEventRepository = auditEventRepository;
        this.idempotencyGuard = idempotencyGuard;
        this.jwtTokenService = jwtTokenService;
        this.jdbc = jdbc;
        this.notificationService = notificationService;
    }

    public List<DirectoryUser> list(UUID callerId, UUID organizationId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        boolean orgAdmin = authorizationService.isOrganizationAdmin(callerId, organizationId);
        List<UUID> managed = managedBusinessIds(callerId, organizationId, orgAdmin);
        if (!orgAdmin && managed.isEmpty()) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        List<DirectoryUser> users = loadUsers(organizationId, orgAdmin, managed);
        Map<UUID, List<DirectoryAssignment>> assignments = loadAssignments(organizationId, orgAdmin, managed, users);
        return users.stream()
                .map(user -> new DirectoryUser(
                        user.userId(),
                        user.displayName(),
                        user.loginEmail(),
                        user.username(),
                        user.orgRole(),
                        user.firstName(),
                        user.lastName(),
                        user.phonePrimary(),
                        user.phoneSecondary(),
                        assignments.getOrDefault(user.userId(), List.of())))
                .toList();
    }

    @Transactional
    public ProvisionedUser provision(UUID callerId, UUID organizationId, ProvisionCommand command, String idempotencyKey) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        Validated validated = validate(command);
        List<ResolvedAssignment> assignments = resolveAssignments(organizationId, command.assignments());
        String canonical =
                AdminRequestCanonicalizer.provisionCanonical(
                        organizationId,
                        validated.email(),
                        validated.username(),
                        command.password(),
                        validated.firstName(),
                        validated.lastName(),
                        assignments.stream().map(ResolvedAssignment::canonical).toList());
        byte[] digest = jwtTokenService.hmacSha256(canonical);
        var replay =
                idempotencyGuard.matchingResult(organizationId, idempotencyKey, AdminWriteOperation.PROVISION_USER, digest);
        if (replay.isPresent()) {
            return loadProvisioned(organizationId, replay.get());
        }
        if (identityTaken(organizationId, validated.email(), validated.username())) {
            throw LedgerValidationException.badRequest("Request validation failed");
        }
        UUID userId;
        try {
            var user =
                    appUserRepository.insert(
                            validated.email(), validated.firstName() + " " + validated.lastName(), UserStatus.ACTIVE);
            userId = user.id();
            appUserRepository.setLoginUsername(userId, validated.username());
            userProfileRepository.insert(
                    userId,
                    validated.firstName(),
                    validated.lastName(),
                    validated.phonePrimary(),
                    blankToNull(command.phoneSecondary()),
                    validated.addressLine1(),
                    blankToNull(command.addressLine2()),
                    validated.city(),
                    validated.stateRegion(),
                    validated.postalCode());
            passwordCredentialRepository.upsert(userId, passwordHasher.hash(command.password()), true);
            membershipRepository.insert(organizationId, userId, OrgRole.MEMBER, MembershipStatus.ACTIVE);
            for (ResolvedAssignment assignment : assignments) {
                if (assignment.ledgerIds().isEmpty()) {
                    assignmentRepository.assignActive(
                            organizationId, assignment.businessId(), userId, assignment.role());
                    continue;
                }
                assignmentRepository.assignSelected(
                        organizationId,
                        assignment.businessId(),
                        userId,
                        assignment.role(),
                        assignment.ledgerIds());
            }
        } catch (DataIntegrityViolationException ex) {
            var raced =
                    idempotencyGuard.matchingResult(
                            organizationId, idempotencyKey, AdminWriteOperation.PROVISION_USER, digest);
            if (raced.isPresent()) {
                return loadProvisioned(organizationId, raced.get());
            }
            throw LedgerValidationException.badRequest("Request validation failed");
        }
        auditEventRepository.record(
                callerId,
                organizationId,
                "USER_PROVISIONED",
                "app_user",
                userId.toString(),
                "assignments=" + assignments.size());
        notificationService.publishToOrganizationAdmins(
                organizationId,
                callerId,
                NotificationType.MEMBER_JOINED,
                new NotificationRepository.Content(
                        validated.firstName() + " " + validated.lastName() + " was added to the organization",
                        appUserRepository.findById(callerId)
                                .map(admin -> "Added by " + admin.displayName())
                                .orElse(null),
                        "/admin",
                        null,
                        userId));
        UUID resultId =
                idempotencyGuard.registerOrReplay(
                        organizationId, idempotencyKey, AdminWriteOperation.PROVISION_USER, digest, userId);
        return loadProvisioned(organizationId, resultId);
    }

    /**
     * Gives a member every ledger of one business (ALL scope), including ledgers created later. Same
     * authority rules as {@link #replaceLedgerAccess}: a business admin may not edit another business admin.
     */
    @Transactional
    public DirectoryAssignment grantAllLedgers(
            UUID callerId, UUID organizationId, UUID userId, UUID businessId, String idempotencyKey) {
        authorizationService.requireManageBusinessAssignments(callerId, organizationId, businessId);
        var business =
                businessRepository
                        .findByOrganizationAndId(organizationId, businessId)
                        .filter(row -> row.status() == com.loctell.businessledger.server.business.domain.BusinessStatus.ACTIVE)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        byte[] digest = AdminRequestCanonicalizer.ledgerAccessDigest(organizationId, userId, businessId, List.of());
        var replay =
                idempotencyGuard.matchingResult(
                        organizationId, idempotencyKey, AdminWriteOperation.REPLACE_LEDGER_ACCESS, digest);
        if (replay.isPresent()) {
            return loadDirectoryAssignment(organizationId, userId, business.id(), business.name());
        }
        var scoped =
                assignmentRepository
                        .lockActiveScoped(organizationId, userId, businessId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (scoped.businessRole() == BusinessRole.BUSINESS_ADMIN
                && !authorizationService.isOrganizationAdmin(callerId, organizationId)) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        if ("SELECTED".equals(scoped.ledgerScope())) {
            assignmentRepository.grantAllLedgers(organizationId, businessId, userId);
            auditEventRepository.record(
                    callerId,
                    organizationId,
                    "LEDGER_ACCESS_REPLACED",
                    "business_user_assignment",
                    businessId + ":" + userId,
                    "scope=SELECTED->ALL");
        }
        idempotencyGuard.registerOrReplay(
                organizationId, idempotencyKey, AdminWriteOperation.REPLACE_LEDGER_ACCESS, digest, userId);
        return loadDirectoryAssignment(organizationId, userId, business.id(), business.name());
    }

    /**
     * Replaces a member's selected ledgers for one business. The new set is exact: ledgers not listed lose
     * access immediately (authorization reads these rows on every request). The assignment becomes SELECTED,
     * so an ALL assignment can be narrowed but never widened. An empty list is rejected; revoke the business
     * assignment instead. Org admins may edit any assignment; a business admin may edit only non-admin
     * assignments of a business they administer.
     */
    @Transactional
    public DirectoryAssignment replaceLedgerAccess(
            UUID callerId,
            UUID organizationId,
            UUID userId,
            UUID businessId,
            List<UUID> ledgerIds,
            String idempotencyKey) {
        authorizationService.requireManageBusinessAssignments(callerId, organizationId, businessId);
        var business =
                businessRepository
                        .findByOrganizationAndId(organizationId, businessId)
                        .filter(row -> row.status() == com.loctell.businessledger.server.business.domain.BusinessStatus.ACTIVE)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (ledgerIds == null
                || ledgerIds.isEmpty()
                || ledgerIds.size() > 500
                || ledgerIds.stream().anyMatch(java.util.Objects::isNull)) {
            throw LedgerValidationException.badRequest("Request validation failed");
        }
        List<UUID> ledgers = ledgerIds.stream().distinct().sorted().toList();
        for (UUID ledgerId : ledgers) {
            var ledger =
                    ledgerRepository
                            .findByOrganizationAndId(organizationId, ledgerId)
                            .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
            if (!businessId.equals(ledger.businessId())) {
                throw AuthorizationService.AuthorizationException.forbidden();
            }
            if (!"ACTIVE".equals(ledger.status())) {
                throw LedgerValidationException.badRequest("Request validation failed");
            }
        }
        byte[] digest = AdminRequestCanonicalizer.ledgerAccessDigest(organizationId, userId, businessId, ledgers);
        var replay =
                idempotencyGuard.matchingResult(
                        organizationId, idempotencyKey, AdminWriteOperation.REPLACE_LEDGER_ACCESS, digest);
        if (replay.isPresent()) {
            return loadDirectoryAssignment(organizationId, userId, business.id(), business.name());
        }
        var scoped =
                assignmentRepository
                        .lockActiveScoped(organizationId, userId, businessId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (scoped.businessRole() == BusinessRole.BUSINESS_ADMIN
                && !authorizationService.isOrganizationAdmin(callerId, organizationId)) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        boolean wasSelected = "SELECTED".equals(scoped.ledgerScope());
        List<UUID> before =
                wasSelected ? assignmentRepository.listSelectedLedgers(organizationId, userId, businessId) : List.of();
        if (!wasSelected || !new java.util.HashSet<>(before).equals(new java.util.HashSet<>(ledgers))) {
            assignmentRepository.replaceSelectedLedgers(organizationId, businessId, userId, ledgers);
            List<UUID> removed = before.stream().filter(id -> !ledgers.contains(id)).toList();
            List<UUID> added = ledgers.stream().filter(id -> !before.contains(id)).toList();
            auditEventRepository.record(
                    callerId,
                    organizationId,
                    "LEDGER_ACCESS_REPLACED",
                    "business_user_assignment",
                    businessId + ":" + userId,
                    "scope=" + scoped.ledgerScope() + "->SELECTED; added=" + added + "; removed=" + removed);
        }
        idempotencyGuard.registerOrReplay(
                organizationId, idempotencyKey, AdminWriteOperation.REPLACE_LEDGER_ACCESS, digest, userId);
        return loadDirectoryAssignment(organizationId, userId, business.id(), business.name());
    }

    private DirectoryAssignment loadDirectoryAssignment(
            UUID organizationId, UUID userId, UUID businessId, String businessName) {
        var scoped =
                assignmentRepository
                        .findActiveScoped(organizationId, userId, businessId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        List<UUID> ledgers =
                "SELECTED".equals(scoped.ledgerScope())
                        ? assignmentRepository.listSelectedLedgers(organizationId, userId, businessId)
                        : List.of();
        return new DirectoryAssignment(
                businessId, businessName, scoped.businessRole().name(), scoped.ledgerScope(), ledgers);
    }

    private ProvisionedUser loadProvisioned(UUID organizationId, UUID userId) {
        var user = appUserRepository.findById(userId).orElseThrow(OrganizationUserService::conflict);
        return new ProvisionedUser(
                user.id(),
                usernameOf(userId),
                organizationRepository.findSlug(organizationId),
                user.displayName(),
                true);
    }

    private String usernameOf(UUID userId) {
        return jdbc.sql("SELECT login_username FROM app.app_user WHERE id = :id")
                .param("id", userId)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    /** Email is globally unique; the username only has to be unique within this organization. */
    private boolean identityTaken(UUID organizationId, String email, String username) {
        return appUserRepository.findByLoginEmailNormalized(email).isPresent()
                || appUserRepository.isUsernameTakenInOrganization(organizationId, username);
    }

    private List<ResolvedAssignment> resolveAssignments(UUID organizationId, List<AssignmentCommand> requested) {
        if (requested == null || requested.isEmpty()) {
            throw LedgerValidationException.badRequest("Request validation failed");
        }
        List<ResolvedAssignment> resolved = new ArrayList<>();
        List<UUID> seenBusinesses = new ArrayList<>();
        for (AssignmentCommand command : requested) {
            if (command == null || command.businessId() == null || seenBusinesses.contains(command.businessId())) {
                throw LedgerValidationException.badRequest("Request validation failed");
            }
            BusinessRole role;
            try {
                role = BusinessRole.valueOf(command.role());
            } catch (RuntimeException ex) {
                throw LedgerValidationException.badRequest("Request validation failed");
            }
            businessRepository
                    .findByOrganizationAndId(organizationId, command.businessId())
                    .filter(row -> row.status() == com.loctell.businessledger.server.business.domain.BusinessStatus.ACTIVE)
                    .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
            // No ledgers listed means every ledger in the business (ALL scope), including ledgers added later.
            // Business admins always manage the whole business.
            List<UUID> requestedLedgers = command.ledgerIds() == null ? List.of() : command.ledgerIds();
            if (requestedLedgers.stream().anyMatch(java.util.Objects::isNull) || requestedLedgers.size() > 500) {
                throw LedgerValidationException.badRequest("Request validation failed");
            }
            if (role == BusinessRole.BUSINESS_ADMIN && !requestedLedgers.isEmpty()) {
                throw LedgerValidationException.badRequest("Request validation failed");
            }
            List<UUID> ledgers = requestedLedgers.stream().distinct().toList();
            for (UUID ledgerId : ledgers) {
                var ledger =
                        ledgerRepository
                                .findByOrganizationAndId(organizationId, ledgerId)
                                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
                if (!command.businessId().equals(ledger.businessId())) {
                    throw AuthorizationService.AuthorizationException.forbidden();
                }
            }
            seenBusinesses.add(command.businessId());
            resolved.add(new ResolvedAssignment(command.businessId(), role, ledgers));
        }
        return resolved;
    }

    private Validated validate(ProvisionCommand command) {
        String firstName = required(command.firstName(), 80);
        String lastName = required(command.lastName(), 80);
        String email = required(command.email(), 200).toLowerCase(Locale.ROOT);
        String username = required(command.username(), 32).toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches() || !USERNAME.matcher(username).matches()) {
            throw LedgerValidationException.badRequest("Request validation failed");
        }
        try {
            PasswordPolicy.requireReplacementPassword(command.password());
        } catch (IllegalArgumentException ex) {
            throw LedgerValidationException.badRequest("Request validation failed");
        }
        if (command.phoneSecondary() != null && !command.phoneSecondary().isBlank()) {
            requiredPhone(command.phoneSecondary());
        }
        String postal = required(command.postalCode(), 12);
        if (postal.length() < 3) {
            throw LedgerValidationException.badRequest("Request validation failed");
        }
        return new Validated(
                firstName,
                lastName,
                email,
                username,
                requiredPhone(command.phonePrimary()),
                required(command.addressLine1(), 200),
                required(command.city(), 80),
                required(command.stateRegion(), 80),
                postal);
    }

    private static String required(String value, int max) {
        if (value == null || value.isBlank() || value.trim().length() > max) {
            throw LedgerValidationException.badRequest("Request validation failed");
        }
        return value.trim();
    }

    private static String requiredPhone(String value) {
        String phone = required(value, 20);
        long digits = phone.chars().filter(Character::isDigit).count();
        if (digits < 7 || !phone.matches("[0-9+().\\- ]+")) {
            throw LedgerValidationException.badRequest("Request validation failed");
        }
        return phone;
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > 200) {
            throw LedgerValidationException.badRequest("Request validation failed");
        }
        return trimmed;
    }

    private List<UUID> managedBusinessIds(UUID callerId, UUID organizationId, boolean orgAdmin) {
        if (orgAdmin) {
            return List.of();
        }
        return assignmentRepository.listActiveForUser(organizationId, callerId).stream()
                .filter(row -> row.businessRole() == BusinessRole.BUSINESS_ADMIN)
                .map(BusinessUserAssignmentRepository.AssignmentRow::businessId)
                .toList();
    }

    private List<DirectoryUser> loadUsers(UUID organizationId, boolean orgAdmin, List<UUID> managed) {
        String businessFilter =
                orgAdmin
                        ? ""
                        : """
                          AND EXISTS (
                            SELECT 1 FROM app.business_user_assignment a
                            WHERE a.organization_id = m.organization_id
                              AND a.user_id = m.user_id
                              AND a.status = 'ACTIVE'
                              AND a.revoked_at IS NULL
                              AND a.business_id IN (:managed)
                          )
                          """;
        var query =
                jdbc.sql(
                                """
                                SELECT u.id, u.display_name, u.login_email, u.login_username, m.org_role,
                                       p.first_name, p.last_name, p.phone_primary, p.phone_secondary
                                FROM app.organization_membership m
                                JOIN app.app_user u ON u.id = m.user_id
                                LEFT JOIN app.user_profile p ON p.user_id = u.id
                                WHERE m.organization_id = :organizationId
                                  AND m.status = 'ACTIVE'
                                  AND u.status = 'ACTIVE'
                                """
                                        + businessFilter
                                        + """
                                        ORDER BY u.display_name, u.id
                                        """)
                        .param("organizationId", organizationId);
        if (!orgAdmin) {
            query = query.param("managed", managed);
        }
        return query.query(
                        (rs, rowNum) ->
                                new DirectoryUser(
                                        rs.getObject("id", UUID.class),
                                        rs.getString("display_name"),
                                        rs.getString("login_email"),
                                        rs.getString("login_username"),
                                        rs.getString("org_role"),
                                        rs.getString("first_name"),
                                        rs.getString("last_name"),
                                        rs.getString("phone_primary"),
                                        rs.getString("phone_secondary"),
                                        List.of()))
                .list();
    }

    private Map<UUID, List<DirectoryAssignment>> loadAssignments(
            UUID organizationId, boolean orgAdmin, List<UUID> managed, List<DirectoryUser> users) {
        if (users.isEmpty()) {
            return Map.of();
        }
        List<UUID> userIds = users.stream().map(DirectoryUser::userId).toList();
        String businessFilter = orgAdmin ? "" : " AND a.business_id IN (:managed)";
        var query =
                jdbc.sql(
                                """
                                SELECT a.user_id, a.business_id, b.name, a.business_role, a.ledger_scope
                                FROM app.business_user_assignment a
                                JOIN app.business b
                                  ON b.organization_id = a.organization_id AND b.id = a.business_id
                                WHERE a.organization_id = :organizationId
                                  AND a.status = 'ACTIVE'
                                  AND a.revoked_at IS NULL
                                  AND a.user_id IN (:userIds)
                                """
                                        + businessFilter
                                        + " ORDER BY b.name, a.business_id")
                        .param("organizationId", organizationId)
                        .param("userIds", userIds);
        if (!orgAdmin) {
            query = query.param("managed", managed);
        }
        Map<UUID, List<DirectoryAssignment>> grouped = new LinkedHashMap<>();
        query.query(
                        (rs, rowNum) ->
                                new AssignmentLoad(
                                        rs.getObject("user_id", UUID.class),
                                        rs.getObject("business_id", UUID.class),
                                        rs.getString("name"),
                                        rs.getString("business_role"),
                                        rs.getString("ledger_scope")))
                .list()
                .forEach(
                        row -> {
                            List<UUID> ledgers =
                                    "SELECTED".equals(row.scope())
                                            ? selectedLedgers(organizationId, row.userId(), row.businessId())
                                            : List.of();
                            grouped.computeIfAbsent(row.userId(), ignored -> new ArrayList<>())
                                    .add(new DirectoryAssignment(
                                            row.businessId(), row.businessName(), row.role(), row.scope(), ledgers));
                        });
        return grouped;
    }

    private List<UUID> selectedLedgers(UUID organizationId, UUID userId, UUID businessId) {
        return jdbc.sql(
                        """
                        SELECT ledger_id
                        FROM app.business_assignment_ledger
                        WHERE organization_id = :organizationId
                          AND user_id = :userId
                          AND business_id = :businessId
                        ORDER BY ledger_id
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .param("businessId", businessId)
                .query(UUID.class)
                .list();
    }

    public record ProvisionCommand(
            String firstName,
            String lastName,
            String phonePrimary,
            String phoneSecondary,
            String email,
            String addressLine1,
            String addressLine2,
            String city,
            String stateRegion,
            String postalCode,
            String username,
            String password,
            List<AssignmentCommand> assignments) {}

    public record AssignmentCommand(UUID businessId, String role, List<UUID> ledgerIds) {}

    public record ProvisionedUser(
            UUID userId, String username, String organizationSlug, String displayName, boolean passwordChangeRequired) {}

    public record DirectoryUser(
            UUID userId,
            String displayName,
            String loginEmail,
            String username,
            String orgRole,
            String firstName,
            String lastName,
            String phonePrimary,
            String phoneSecondary,
            List<DirectoryAssignment> assignments) {}

    public record DirectoryAssignment(
            UUID businessId, String businessName, String role, String ledgerScope, List<UUID> ledgerIds) {}

    private record Validated(
            String firstName,
            String lastName,
            String email,
            String username,
            String phonePrimary,
            String addressLine1,
            String city,
            String stateRegion,
            String postalCode) {}

    private record ResolvedAssignment(UUID businessId, BusinessRole role, List<UUID> ledgerIds) {
        String canonical() {
            return businessId + ":" + role.name() + ":" + ledgerIds.stream().map(UUID::toString).sorted().toList();
        }
    }

    private record AssignmentLoad(UUID userId, UUID businessId, String businessName, String role, String scope) {}

    private static LedgerValidationException conflict() {
        return LedgerValidationException.badRequest("Request validation failed");
    }
}
