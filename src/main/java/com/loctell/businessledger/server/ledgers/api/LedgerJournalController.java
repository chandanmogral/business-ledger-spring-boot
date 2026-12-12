package com.loctell.businessledger.server.ledgers.api;

import com.loctell.businessledger.server.approvals.EntryApprovalService;
import com.loctell.businessledger.server.ledger.JournalEntryService.EntryWithLines;
import org.springframework.http.ResponseEntity;
import com.loctell.businessledger.server.ledger.domain.JournalEntry;
import com.loctell.businessledger.server.ledger.domain.JournalEntryLine;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.LedgerDetail;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.LedgerHistoryPage;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.TransferDetail;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.TransferReversalDetail;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.ledgers.persistence.EntryPresentationRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository.LedgerRow;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.shared.json.ExactLongPaiseDeserializer;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/ledgers")
public class LedgerJournalController {

    private final LedgerJournalService ledgerJournalService;
    private final CurrentUserProvider currentUserProvider;
    private final AuthorizationService authorizationService;
    private final LedgerEntryPresenter entryPresenter;

    public LedgerJournalController(
            LedgerJournalService ledgerJournalService,
            CurrentUserProvider currentUserProvider,
            AuthorizationService authorizationService,
            LedgerEntryPresenter entryPresenter) {
        this.ledgerJournalService = ledgerJournalService;
        this.currentUserProvider = currentUserProvider;
        this.authorizationService = authorizationService;
        this.entryPresenter = entryPresenter;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<LedgerSummaryResponse> list(@PathVariable UUID organizationId) {
        UUID userId = currentUserProvider.requireUserId();
        return ledgerJournalService.listLedgers(userId, organizationId).stream()
                .map(
                        detail ->
                                LedgerSummaryResponse.from(
                                        detail,
                                        authorizationService.ledgerPresentationCapabilities(
                                                userId, organizationId, detail.ledger().id())))
                .toList();
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public LedgerSummaryResponse create(
            @PathVariable UUID organizationId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateLedgerRequest body) {
        LedgerRow row =
                ledgerJournalService.createLedger(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        body.businessId(),
                        body.displayName(),
                        body.businessLabel(),
                        body.direction(),
                        body.roleAccounts(),
                        com.loctell.businessledger.server.business.api.BusinessController.requireIdempotencyKey(
                                idempotencyKey));
        UUID userId = currentUserProvider.requireUserId();
        LedgerDetail detail = ledgerJournalService.getLedger(userId, organizationId, row.id());
        return LedgerSummaryResponse.from(
                detail, authorizationService.ledgerPresentationCapabilities(userId, organizationId, row.id()));
    }

    @GetMapping(path = "/{ledgerId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public LedgerSummaryResponse get(@PathVariable UUID organizationId, @PathVariable UUID ledgerId) {
        UUID userId = currentUserProvider.requireUserId();
        LedgerDetail detail = ledgerJournalService.getLedger(userId, organizationId, ledgerId);
        return LedgerSummaryResponse.from(
                detail, authorizationService.ledgerPresentationCapabilities(userId, organizationId, ledgerId));
    }

    @GetMapping(path = "/{ledgerId}/entries", produces = MediaType.APPLICATION_JSON_VALUE)
    public LedgerHistoryResponse history(
            @PathVariable UUID organizationId,
            @PathVariable UUID ledgerId,
            @RequestParam(required = false) LocalDate fromDate,
            @RequestParam(required = false) LocalDate toDate,
            @RequestParam(required = false) String entryEvent,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        LedgerHistoryPage history =
                ledgerJournalService.ledgerHistory(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        ledgerId,
                        fromDate,
                        toDate,
                        entryEvent,
                        page,
                        size);
        return LedgerHistoryResponse.from(history, entryPresenter.load(organizationId, history.entries()));
    }

    @GetMapping(path = "/{ledgerId}/entries/{entryId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public LedgerEntryResponse getEntry(
            @PathVariable UUID organizationId, @PathVariable UUID ledgerId, @PathVariable UUID entryId) {
        return entryPresenter.present(
                organizationId,
                ledgerJournalService.getLedgerEntry(
                        currentUserProvider.requireUserId(), organizationId, ledgerId, entryId));
    }

    @PostMapping(path = "/{ledgerId}/events", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> postEvent(
            @PathVariable UUID organizationId,
            @PathVariable UUID ledgerId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody PostLedgerEventRequest body) {
        LedgerJournalService.EventOutcome outcome =
                ledgerJournalService.submitOrPostEvent(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        ledgerId,
                        body.eventType(),
                        body.amountPaise(),
                        body.entryDate(),
                        body.description(),
                        body.reference(),
                        idempotencyKey);
        if (outcome instanceof LedgerJournalService.EventOutcome.Submitted submitted) {
            // Held for approval (ADR-0004): nothing is in the ledger yet.
            return ResponseEntity.accepted().body(new PendingApprovalResponse(true, submitted.submission()));
        }
        EntryWithLines result = ((LedgerJournalService.EventOutcome.Posted) outcome).entry();
        return ResponseEntity.ok(entryPresenter.present(organizationId, result));
    }

    /** Body of a 202 from {@code POST /events}: the entry waits for approval and is not in the ledger yet. */
    public record PendingApprovalResponse(boolean pendingApproval, EntryApprovalService.SubmissionView submission) {}

    @PostMapping(path = "/transfers", produces = MediaType.APPLICATION_JSON_VALUE)
    public TransferResponse transfer(
            @PathVariable UUID organizationId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody TransferRequest body) {
        TransferDetail detail =
                ledgerJournalService.transfer(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        body.sourceLedgerId(),
                        body.destinationLedgerId(),
                        body.amountPaise(),
                        body.entryDate(),
                        body.description(),
                        body.reference(),
                        idempotencyKey);
        return TransferResponse.from(detail, entryPresenter.load(organizationId, transferBundles(detail)));
    }

    @GetMapping(path = "/transfers/{transferId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public TransferResponse getTransfer(@PathVariable UUID organizationId, @PathVariable UUID transferId) {
        TransferDetail detail =
                ledgerJournalService.getTransfer(currentUserProvider.requireUserId(), organizationId, transferId);
        return TransferResponse.from(detail, entryPresenter.load(organizationId, transferBundles(detail)));
    }

    @PostMapping(path = "/transfers/{transferId}/reverse", produces = MediaType.APPLICATION_JSON_VALUE)
    public TransferReversalResponse reverseTransfer(
            @PathVariable UUID organizationId,
            @PathVariable UUID transferId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ReverseTransferRequest body) {
        TransferReversalDetail detail =
                ledgerJournalService.reverseTransfer(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        transferId,
                        body.description(),
                        body.reference(),
                        body.reason(),
                        com.loctell.businessledger.server.business.api.BusinessController.requireIdempotencyKey(
                                idempotencyKey));
        return TransferReversalResponse.from(
                detail,
                entryPresenter.load(organizationId, List.of(detail.outboundReversal(), detail.inboundReversal())));
    }

    @GetMapping(path = "/transfers/{transferId}/reversal", produces = MediaType.APPLICATION_JSON_VALUE)
    public TransferReversalResponse getTransferReversal(
            @PathVariable UUID organizationId, @PathVariable UUID transferId) {
        TransferReversalDetail detail =
                ledgerJournalService.getTransferReversal(
                        currentUserProvider.requireUserId(), organizationId, transferId);
        return TransferReversalResponse.from(
                detail,
                entryPresenter.load(organizationId, List.of(detail.outboundReversal(), detail.inboundReversal())));
    }

    private static List<EntryWithLines> transferBundles(TransferDetail detail) {
        return List.of(detail.outbound(), detail.inbound());
    }

    @PostMapping(path = "/{ledgerId}/entries/{entryId}/reverse", produces = MediaType.APPLICATION_JSON_VALUE)
    public LedgerEntryResponse reverse(
            @PathVariable UUID organizationId,
            @PathVariable UUID ledgerId,
            @PathVariable UUID entryId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ReverseLedgerEntryRequest body) {
        EntryWithLines result =
                ledgerJournalService.reverseLedgerEntry(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        ledgerId,
                        entryId,
                        body.description(),
                        body.reference(),
                        body.reason(),
                        idempotencyKey);
        return entryPresenter.present(organizationId, result);
    }

    public record CreateLedgerRequest(
            UUID businessId,
            @NotBlank String displayName,
            String businessLabel,
            @NotNull LedgerDirection direction,
            /** Optional: when omitted the server maps the ledger to built-in accounts. */
            Map<String, @NotNull UUID> roleAccounts) {}

    public record PostLedgerEventRequest(
            @NotNull EntryEventType eventType,
            @NotNull @JsonDeserialize(using = ExactLongPaiseDeserializer.class) Long amountPaise,
            @NotNull LocalDate entryDate,
            @NotBlank String description,
            String reference) {}

    public record TransferRequest(
            @NotNull UUID sourceLedgerId,
            @NotNull UUID destinationLedgerId,
            @NotNull @JsonDeserialize(using = ExactLongPaiseDeserializer.class) Long amountPaise,
            @NotNull LocalDate entryDate,
            @NotBlank String description,
            String reference) {}

    public record ReverseLedgerEntryRequest(
            @NotBlank String description, String reference, @NotBlank String reason) {}

    public record ReverseTransferRequest(
            @NotBlank String description, String reference, @NotBlank String reason) {}

    public record TransferReversalResponse(
            UUID id,
            UUID transferId,
            UUID sourceLedgerId,
            UUID destinationLedgerId,
            long amountPaise,
            String reason,
            UUID reversedByUserId,
            Instant reversedAt,
            LedgerEntryResponse outboundReversal,
            LedgerEntryResponse inboundReversal) {
        static TransferReversalResponse from(TransferReversalDetail detail, LedgerEntryPresenter.Context context) {
            return new TransferReversalResponse(
                    detail.reversal().id(),
                    detail.transfer().id(),
                    detail.transfer().sourceLedgerId(),
                    detail.transfer().destinationLedgerId(),
                    detail.transfer().amountPaise(),
                    detail.reversal().reason(),
                    detail.reversal().reversedByUserId(),
                    detail.reversal().createdAt(),
                    LedgerEntryResponse.from(detail.outboundReversal(), context),
                    LedgerEntryResponse.from(detail.inboundReversal(), context));
        }
    }

    public record LedgerSummaryResponse(
            UUID id,
            String displayName,
            String businessLabel,
            UUID businessId,
            LedgerDirection direction,
            long balancePaise,
            boolean offsetAccountsUsePrimary,
            List<String> capabilities) {
        static LedgerSummaryResponse from(LedgerDetail detail, List<String> capabilities) {
            LedgerRow l = detail.ledger();
            return new LedgerSummaryResponse(
                    l.id(),
                    l.displayName(),
                    l.businessLabel(),
                    l.businessId(),
                    l.direction(),
                    detail.balancePaise(),
                    detail.offsetAccountsUsePrimary(),
                    capabilities);
        }
    }

    public record LedgerHistoryResponse(int page, int size, List<LedgerEntryResponse> entries) {
        static LedgerHistoryResponse from(LedgerHistoryPage page, LedgerEntryPresenter.Context context) {
            return new LedgerHistoryResponse(
                    page.page(),
                    page.size(),
                    page.entries().stream().map(e -> LedgerEntryResponse.from(e, context)).toList());
        }
    }

    public record LedgerEntryResponse(
            UUID id,
            LocalDate entryDate,
            String description,
            String reference,
            String entryEvent,
            Long amountPaise,
            UUID transferId,
            UUID reversesEntryId,
            UUID reversedByEntryId,
            UUID createdByUserId,
            String createdByDisplayName,
            Instant createdAt,
            UUID postedByUserId,
            String postedByDisplayName,
            Instant postedAt,
            String reversalReason,
            List<LedgerLineResponse> lines) {
        static LedgerEntryResponse from(EntryWithLines bundle, LedgerEntryPresenter.Context context) {
            JournalEntry e = bundle.entry();
            EntryPresentationRepository.EntryMeta meta = context.meta(e.id());
            return new LedgerEntryResponse(
                    e.id(),
                    e.entryDate(),
                    e.description(),
                    e.reference(),
                    e.entryEvent(),
                    e.amountPaise(),
                    e.transferId(),
                    e.reversesEntryId(),
                    e.reversedByEntryId(),
                    e.createdByUserId(),
                    meta == null ? null : meta.createdByDisplayName(),
                    e.createdAt(),
                    e.postedByUserId(),
                    meta == null ? null : meta.postedByDisplayName(),
                    e.postedAt(),
                    meta == null ? null : meta.reversalReason(),
                    bundle.lines().stream().map(line -> LedgerLineResponse.from(line, context)).toList());
        }
    }

    public record LedgerLineResponse(
            int lineNumber, UUID accountId, String accountCode, String accountName, long debitPaise, long creditPaise) {
        static LedgerLineResponse from(JournalEntryLine line, LedgerEntryPresenter.Context context) {
            EntryPresentationRepository.AccountLabel account = context.account(line.accountId());
            return new LedgerLineResponse(
                    line.lineNumber(),
                    line.accountId(),
                    account == null ? null : account.code(),
                    account == null ? null : account.name(),
                    line.debitPaise(),
                    line.creditPaise());
        }
    }

    public record TransferResponse(
            UUID id,
            UUID sourceLedgerId,
            UUID destinationLedgerId,
            long amountPaise,
            LedgerEntryResponse outbound,
            LedgerEntryResponse inbound) {
        static TransferResponse from(TransferDetail detail, LedgerEntryPresenter.Context context) {
            return new TransferResponse(
                    detail.transfer().id(),
                    detail.transfer().sourceLedgerId(),
                    detail.transfer().destinationLedgerId(),
                    detail.transfer().amountPaise(),
                    LedgerEntryResponse.from(detail.outbound(), context),
                    LedgerEntryResponse.from(detail.inbound(), context));
        }
    }
}