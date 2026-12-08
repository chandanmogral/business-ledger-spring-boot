package com.loctell.businessledger.server.reports.export;

import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.reports.ReportService;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportJobRepository;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportJobRepository.ExportJobRow;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportLedgerScopeRepository;
import com.loctell.businessledger.server.reports.export.storage.ReportExportStorage;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Service
public class ReportExportService {

    private final AuthorizationService authorizationService;
    private final ReportService reportService;
    private final OrganizationMembershipRepository membershipRepository;
    private final ReportExportJobRepository jobRepository;
    private final ReportExportLedgerScopeRepository ledgerScopeRepository;
    private final ReportExportProperties properties;
    private final ReportExportStorage storage;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate insertTxTemplate;

    public ReportExportService(
            AuthorizationService authorizationService,
            ReportService reportService,
            OrganizationMembershipRepository membershipRepository,
            ReportExportJobRepository jobRepository,
            ReportExportLedgerScopeRepository ledgerScopeRepository,
            ReportExportProperties properties,
            ReportExportStorage storage,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager) {
        this.authorizationService = authorizationService;
        this.reportService = reportService;
        this.membershipRepository = membershipRepository;
        this.jobRepository = jobRepository;
        this.ledgerScopeRepository = ledgerScopeRepository;
        this.properties = properties;
        this.storage = storage;
        this.eventPublisher = eventPublisher;
        this.insertTxTemplate = new TransactionTemplate(transactionManager);
        this.insertTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public ExportJobView createJob(
            UUID callerId,
            UUID organizationId,
            ReportExportType reportType,
            ReportExportFormat format,
            ReportExportParameters parameters,
            String idempotencyKey) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        if (format == ReportExportFormat.PDF) {
            throw LedgerValidationException.badRequest("PDF export is not supported yet; use CSV");
        }
        validateParametersForType(callerId, organizationId, reportType, parameters);
        String canonicalParameters = ReportExportParametersCanonicalizer.canonicalParameters(parameters);
        String trimmedKey = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim();

        if (trimmedKey != null) {
            var existing = jobRepository.findByOrganizationAndIdempotencyKey(organizationId, trimmedKey);
            if (existing.isPresent()) {
                return resolveIdempotent(existing.get(), callerId, reportType, format, canonicalParameters);
            }
        }

        Instant expiresAt = Instant.now().plus(properties.artifactTtlHours(), ChronoUnit.HOURS);
        try {
            UUID jobId =
                    insertTxTemplate.execute(
                            status ->
                                    jobRepository.insert(
                                            organizationId,
                                            callerId,
                                            reportType,
                                            format,
                                            parameters,
                                            trimmedKey,
                                            expiresAt));
            return viewAfterInsert(organizationId, jobId);
        } catch (DataIntegrityViolationException duplicate) {
            if (trimmedKey == null) {
                throw duplicate;
            }
            ExportJobRow row =
                    jobRepository
                            .findByOrganizationAndIdempotencyKey(organizationId, trimmedKey)
                            .orElseThrow(() -> duplicate);
            return resolveIdempotent(row, callerId, reportType, format, canonicalParameters);
        }
    }

    private ExportJobView resolveIdempotent(
            ExportJobRow existing,
            UUID callerId,
            ReportExportType reportType,
            ReportExportFormat format,
            String canonicalParameters) {
        ReportExportParameters stored = jobRepository.parseParameters(existing.parametersJson());
        ReportExportIdempotency.assertMatchingRequest(
                existing, callerId, reportType, format, canonicalParameters, stored);
        authorizationService.requireActiveMembership(callerId, existing.organizationId());
        validateParametersForType(callerId, existing.organizationId(), existing.reportType(), stored);
        return ExportJobView.from(existing);
    }

    private ExportJobView viewAfterInsert(UUID organizationId, UUID jobId) {
        var row =
                jobRepository
                        .findByOrganizationAndId(organizationId, jobId)
                        .orElseThrow(() -> new IllegalStateException("Export job missing after insert"));
        if (properties.autoDispatchAfterCommit()) {
            eventPublisher.publishEvent(new ReportExportReadyEvent(jobId));
        }
        return ExportJobView.from(row);
    }

    public ExportJobView getJob(UUID callerId, UUID organizationId, UUID jobId) {
        return ExportJobView.from(loadAuthorizedJob(callerId, organizationId, jobId));
    }

    public DownloadDescriptor openDownload(UUID callerId, UUID organizationId, UUID jobId) {
        ExportJobRow row = loadAuthorizedJob(callerId, organizationId, jobId);
        validateEntrySearchLedgerScopeForArtifact(callerId, organizationId, row);
        validateBusinessScopedLedgerGrants(callerId, organizationId, row, true);
        if (row.status() != ReportExportStatus.COMPLETED) {
            throw LedgerValidationException.badRequest("Export is not ready for download");
        }
        if (row.expiresAt() != null && row.expiresAt().isBefore(Instant.now())) {
            throw LedgerValidationException.badRequest("Export has expired");
        }
        if (row.artifactStorageKey() == null) {
            throw LedgerValidationException.badRequest("Export artifact is missing");
        }
        try {
            InputStream stream = storage.openReadStream(organizationId, row.artifactStorageKey());
            String fileName = fileNameFor(row);
            return new DownloadDescriptor(stream, row.contentType(), fileName, row.fileSizeBytes());
        } catch (Exception e) {
            throw LedgerValidationException.badRequest("Export artifact is unavailable");
        }
    }

    private ExportJobRow loadAuthorizedJob(UUID callerId, UUID organizationId, UUID jobId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        ExportJobRow row =
                jobRepository
                        .findByOrganizationAndId(organizationId, jobId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        ensureRequesterOrOrgAdmin(callerId, organizationId, row);
        ReportExportParameters stored = jobRepository.parseParameters(row.parametersJson());
        validateParametersForType(callerId, organizationId, row.reportType(), stored);
        validateEntrySearchLedgerScopeForStatus(callerId, organizationId, row);
        validateBusinessScopedLedgerGrants(callerId, organizationId, row, false);
        return row;
    }

    /**
     * Status/metadata: members may poll incomplete jobs before scope is persisted; completed jobs require current
     * grant on every scoped ledger (same as download authorization).
     */
    private void validateEntrySearchLedgerScopeForStatus(UUID callerId, UUID organizationId, ExportJobRow row) {
        if (row.reportType() != ReportExportType.ENTRY_SEARCH) {
            return;
        }
        if (isOrgAdmin(callerId, organizationId)) {
            return;
        }
        List<UUID> scope = ledgerScopeRepository.findLedgerIds(row.id());
        if (scope.isEmpty()) {
            if (row.status() == ReportExportStatus.COMPLETED) {
                throw AuthorizationService.AuthorizationException.forbidden();
            }
            return;
        }
        revalidateLedgerScopeGrants(callerId, organizationId, scope);
    }

    /** Artifact download: always require persisted scope and current grants for members. */
    private void validateEntrySearchLedgerScopeForArtifact(UUID callerId, UUID organizationId, ExportJobRow row) {
        if (row.reportType() != ReportExportType.ENTRY_SEARCH) {
            return;
        }
        if (isOrgAdmin(callerId, organizationId)) {
            return;
        }
        List<UUID> scope = ledgerScopeRepository.findLedgerIds(row.id());
        if (scope.isEmpty()) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        revalidateLedgerScopeGrants(callerId, organizationId, scope);
    }

    /**
     * A completed export that named businesses keeps those ledger ids. Members lose status and download when any of
     * those grants are gone. An empty overview for a business the caller can still read stays available.
     */
    private void validateBusinessScopedLedgerGrants(
            UUID callerId, UUID organizationId, ExportJobRow row, boolean artifact) {
        ReportExportParameters stored = jobRepository.parseParameters(row.parametersJson());
        if (stored.businessIds() == null || stored.businessIds().isEmpty()) {
            return;
        }
        if (row.reportType() == ReportExportType.ENTRY_SEARCH) {
            return;
        }
        if (isOrgAdmin(callerId, organizationId)) {
            return;
        }
        boolean completed = row.status() == ReportExportStatus.COMPLETED;
        if (!artifact && !completed) {
            return;
        }
        List<UUID> scope = ledgerScopeRepository.findLedgerIds(row.id());
        if (!scope.isEmpty()) {
            revalidateLedgerScopeGrants(callerId, organizationId, scope);
        }
    }

    private void revalidateLedgerScopeGrants(UUID callerId, UUID organizationId, List<UUID> scope) {
        for (UUID ledgerId : scope) {
            authorizationService.requireLedgerRead(callerId, organizationId, ledgerId);
        }
    }

    private boolean isOrgAdmin(UUID callerId, UUID organizationId) {
        return membershipRepository
                .findActiveMembership(organizationId, callerId)
                .map(m -> m.orgRole() == OrgRole.ORG_ADMIN)
                .orElse(false);
    }

    private void ensureRequesterOrOrgAdmin(UUID callerId, UUID organizationId, ExportJobRow row) {
        if (row.requestedByUserId().equals(callerId)) {
            return;
        }
        boolean orgAdmin =
                membershipRepository
                        .findActiveMembership(organizationId, callerId)
                        .map(m -> m.orgRole() == OrgRole.ORG_ADMIN)
                        .orElse(false);
        if (!orgAdmin) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
    }

    private static String fileNameFor(ExportJobRow row) {
        String base = row.reportType().name().toLowerCase() + "-" + row.id();
        String ext = row.format() == ReportExportFormat.CSV ? "csv" : "bin";
        return base + "." + ext;
    }

    private void validateParametersForType(
            UUID callerId, UUID organizationId,             ReportExportType type, ReportExportParameters parameters) {
        if (parameters == null) {
            parameters = new ReportExportParameters(null, null, null, null, null);
        }
        reportService.assertExportBusinessScope(
                callerId, organizationId, parameters.businessIds(), parameters.ledgerId());
        switch (type) {
            case OVERVIEW -> {}
            case LEDGER_ACTIVITY -> {
                if (parameters.ledgerId() == null
                        || parameters.fromDate() == null
                        || parameters.toDate() == null) {
                    throw LedgerValidationException.badRequest("ledgerId, fromDate, and toDate are required");
                }
                authorizationService.requireLedgerRead(callerId, organizationId, parameters.ledgerId());
            }
            case ORG_ACTIVITY -> {
                authorizationService.requireOrganizationAdmin(callerId, organizationId);
                if (parameters.fromDate() == null || parameters.toDate() == null) {
                    throw LedgerValidationException.badRequest("fromDate and toDate are required");
                }
            }
            case ENTRY_SEARCH -> {
                if (parameters.fromDate() != null
                        && parameters.toDate() != null
                        && parameters.fromDate().isAfter(parameters.toDate())) {
                    throw LedgerValidationException.badRequest("fromDate must be on or before toDate");
                }
                if (parameters.ledgerId() != null) {
                    authorizationService.requireLedgerRead(callerId, organizationId, parameters.ledgerId());
                }
                boolean hasFilter =
                        parameters.fromDate() != null
                                || parameters.ledgerId() != null
                                || (parameters.entryEvent() != null && !parameters.entryEvent().isBlank())
                                || (parameters.textQuery() != null && !parameters.textQuery().isBlank());
                if (!hasFilter) {
                    throw LedgerValidationException.badRequest(
                            "ENTRY_SEARCH export requires at least one filter");
                }
            }
        }
    }

    public record ExportJobView(
            UUID id,
            ReportExportType reportType,
            ReportExportFormat format,
            ReportExportStatus status,
            String lastError,
            Long rowCount,
            Long fileSizeBytes,
            Instant createdAt,
            Instant completedAt,
            Instant expiresAt) {

        static ExportJobView from(ExportJobRow row) {
            return new ExportJobView(
                    row.id(),
                    row.reportType(),
                    row.format(),
                    row.status(),
                    row.lastError(),
                    row.rowCount(),
                    row.fileSizeBytes(),
                    row.createdAt(),
                    row.completedAt(),
                    row.expiresAt());
        }
    }

    public record DownloadDescriptor(InputStream stream, String contentType, String fileName, Long sizeBytes) {}

    public static final class ReportExportReadyEvent {
        private final UUID jobId;

        public ReportExportReadyEvent(UUID jobId) {
            this.jobId = jobId;
        }

        public UUID jobId() {
            return jobId;
        }
    }
}