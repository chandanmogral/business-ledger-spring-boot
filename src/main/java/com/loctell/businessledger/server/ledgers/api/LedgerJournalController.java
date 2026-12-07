package com.loctell.businessledger.server.ledgers.api;

import com.loctell.businessledger.server.ledger.JournalEntryService.EntryWithLines;
import com.loctell.businessledger.server.ledger.domain.JournalEntry;
import com.loctell.businessledger.server.ledger.domain.JournalEntryLine;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.LedgerDetail;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.LedgerHistoryPage;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.TransferDetail;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository.LedgerRow;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.shared.json.ExactLongPaiseDeserializer;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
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

    public LedgerJournalController(
            LedgerJournalService ledgerJournalService,
            CurrentUserProvider currentUserProvider,
            AuthorizationService authorizationService) {
        this.ledgerJournalService = ledgerJournalService;
        this.currentUserProvider = currentUserProvider;
        this.authorizationService = authorizationService;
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
                        body.orgBankAccountId(),
                        body.roleAccounts(),
                        com.loctell.businessledger.server.business.api.BusinessController.requireIdempotencyKey(
                                idempotencyKey));
        long balance =
                ledgerJournalService
                        .getLedger(currentUserProvider.requireUserId(), organizationId, row.id())
                        .balancePaise();
        UUID userId = currentUserProvider.requireUserId();
        return LedgerSummaryResponse.from(
                new LedgerDetail(row, balance),
                authorizationService.ledgerPresentationCapabilities(userId, organizationId, row.id()));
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
        return LedgerHistoryResponse.from(history);
    }

    @GetMapping(path = "/{ledgerId}/entries/{entryId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public LedgerEntryResponse getEntry(
            @PathVariable UUID organizationId, @PathVariable UUID ledgerId, @PathVariable UUID entryId) {
        return LedgerEntryResponse.from(
                ledgerJournalService.getLedgerEntry(
                        currentUserProvider.requireUserId(), organizationId, ledgerId, entryId));
    }

    @PostMapping(path = "/{ledgerId}/events", produces = MediaType.APPLICATION_JSON_VALUE)
    public LedgerEntryResponse postEvent(
            @PathVariable UUID organizationId,
            @PathVariable UUID ledgerId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody PostLedgerEventRequest body) {
        EntryWithLines result =
                ledgerJournalService.postEvent(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        ledgerId,
                        body.eventType(),
                        body.amountPaise(),
                        body.entryDate(),
                        body.description(),
                        body.reference(),
                        idempotencyKey);
        return LedgerEntryResponse.from(result);
    }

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
        return TransferResponse.from(detail);
    }

    @GetMapping(path = "/transfers/{transferId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public TransferResponse getTransfer(@PathVariable UUID organizationId, @PathVariable UUID transferId) {
        return TransferResponse.from(
                ledgerJournalService.getTransfer(currentUserProvider.requireUserId(), organizationId, transferId));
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
        return LedgerEntryResponse.from(result);
    }

    public record CreateLedgerRequest(
            UUID businessId,
            @NotBlank String displayName,
            String businessLabel,
            @NotNull LedgerDirection direction,
            @NotNull UUID orgBankAccountId,
            @NotEmpty Map<String, @NotNull UUID> roleAccounts) {}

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

    public record LedgerSummaryResponse(
            UUID id,
            String displayName,
            String businessLabel,
            UUID businessId,
            LedgerDirection direction,
            long balancePaise,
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
                    capabilities);
        }
    }

    public record LedgerHistoryResponse(int page, int size, List<LedgerEntryResponse> entries) {
        static LedgerHistoryResponse from(LedgerHistoryPage page) {
            return new LedgerHistoryResponse(
                    page.page(),
                    page.size(),
                    page.entries().stream().map(LedgerEntryResponse::from).toList());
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
            List<LedgerLineResponse> lines) {
        static LedgerEntryResponse from(EntryWithLines bundle) {
            JournalEntry e = bundle.entry();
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
                    bundle.lines().stream().map(LedgerLineResponse::from).toList());
        }
    }

    public record LedgerLineResponse(int lineNumber, UUID accountId, long debitPaise, long creditPaise) {
        static LedgerLineResponse from(JournalEntryLine line) {
            return new LedgerLineResponse(
                    line.lineNumber(), line.accountId(), line.debitPaise(), line.creditPaise());
        }
    }

    public record TransferResponse(
            UUID id,
            UUID sourceLedgerId,
            UUID destinationLedgerId,
            long amountPaise,
            LedgerEntryResponse outbound,
            LedgerEntryResponse inbound) {
        static TransferResponse from(TransferDetail detail) {
            return new TransferResponse(
                    detail.transfer().id(),
                    detail.transfer().sourceLedgerId(),
                    detail.transfer().destinationLedgerId(),
                    detail.transfer().amountPaise(),
                    LedgerEntryResponse.from(detail.outbound()),
                    LedgerEntryResponse.from(detail.inbound()));
        }
    }
}