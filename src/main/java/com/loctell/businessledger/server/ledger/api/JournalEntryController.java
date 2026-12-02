package com.loctell.businessledger.server.ledger.api;

import com.loctell.businessledger.server.ledger.JournalEntryService;
import com.loctell.businessledger.server.ledger.JournalEntryService.EntryWithLines;
import com.loctell.businessledger.server.ledger.JournalEntryService.LineInput;
import com.loctell.businessledger.server.ledger.domain.JournalEntry;
import com.loctell.businessledger.server.ledger.domain.JournalEntryLine;
import com.loctell.businessledger.server.ledger.domain.JournalEntryStatus;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/journal-entries")
public class JournalEntryController {

    private final JournalEntryService journalEntryService;
    private final CurrentUserProvider currentUserProvider;

    public JournalEntryController(JournalEntryService journalEntryService, CurrentUserProvider currentUserProvider) {
        this.journalEntryService = journalEntryService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<JournalEntryResponse> list(
            @PathVariable UUID organizationId,
            @RequestParam(required = false) JournalEntryStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return journalEntryService
                .listEntries(currentUserProvider.requireUserId(), organizationId, status, page, size)
                .stream()
                .map(JournalEntryResponse::fromHeader)
                .toList();
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public JournalEntryDetailResponse create(
            @PathVariable UUID organizationId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody JournalEntryRequest body) {
        EntryWithLines created =
                journalEntryService.createDraft(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        body.entryDate(),
                        body.description(),
                        body.reference(),
                        mapLines(body.lines()),
                        idempotencyKey);
        return JournalEntryDetailResponse.from(created);
    }

    @GetMapping(path = "/{entryId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public JournalEntryDetailResponse get(@PathVariable UUID organizationId, @PathVariable UUID entryId) {
        return JournalEntryDetailResponse.from(
                journalEntryService.getEntry(currentUserProvider.requireUserId(), organizationId, entryId));
    }

    @PutMapping(path = "/{entryId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public JournalEntryDetailResponse update(
            @PathVariable UUID organizationId,
            @PathVariable UUID entryId,
            @Valid @RequestBody JournalEntryRequest body) {
        return JournalEntryDetailResponse.from(
                journalEntryService.updateDraft(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        entryId,
                        body.entryDate(),
                        body.description(),
                        body.reference(),
                        mapLines(body.lines())));
    }

    @PostMapping(path = "/{entryId}/post", produces = MediaType.APPLICATION_JSON_VALUE)
    public JournalEntryDetailResponse post(@PathVariable UUID organizationId, @PathVariable UUID entryId) {
        return JournalEntryDetailResponse.from(
                journalEntryService.postDraft(currentUserProvider.requireUserId(), organizationId, entryId));
    }

    @PostMapping(path = "/{entryId}/reverse", produces = MediaType.APPLICATION_JSON_VALUE)
    public JournalEntryDetailResponse reverse(
            @PathVariable UUID organizationId,
            @PathVariable UUID entryId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ReverseJournalRequest body) {
        return JournalEntryDetailResponse.from(
                journalEntryService.reversePosted(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        entryId,
                        body.description(),
                        body.reference(),
                        body.reason(),
                        idempotencyKey));
    }

    private static List<LineInput> mapLines(List<JournalLineRequest> lines) {
        return lines.stream()
                .map(l -> new LineInput(l.accountId(), l.debit(), l.credit()))
                .toList();
    }

    public record JournalEntryRequest(
            @NotNull LocalDate entryDate,
            @NotBlank String description,
            String reference,
            @NotEmpty List<@Valid JournalLineRequest> lines) {}

    public record JournalLineRequest(
            @NotNull UUID accountId, BigDecimal debit, BigDecimal credit) {}

    public record ReverseJournalRequest(@NotBlank String description, String reference, @NotBlank String reason) {}

    public record JournalEntryResponse(
            UUID id,
            JournalEntryStatus status,
            LocalDate entryDate,
            String description,
            String reference,
            UUID reversesEntryId,
            UUID reversedByEntryId) {
        static JournalEntryResponse fromHeader(JournalEntry entry) {
            return new JournalEntryResponse(
                    entry.id(),
                    entry.status(),
                    entry.entryDate(),
                    entry.description(),
                    entry.reference(),
                    entry.reversesEntryId(),
                    entry.reversedByEntryId());
        }
    }

    public record JournalEntryDetailResponse(
            UUID id,
            JournalEntryStatus status,
            LocalDate entryDate,
            String description,
            String reference,
            List<JournalLineResponse> lines,
            UUID reversesEntryId,
            UUID reversedByEntryId) {
        static JournalEntryDetailResponse from(EntryWithLines bundle) {
            JournalEntry entry = bundle.entry();
            return new JournalEntryDetailResponse(
                    entry.id(),
                    entry.status(),
                    entry.entryDate(),
                    entry.description(),
                    entry.reference(),
                    bundle.lines().stream().map(JournalLineResponse::from).toList(),
                    entry.reversesEntryId(),
                    entry.reversedByEntryId());
        }
    }

    public record JournalLineResponse(
            int lineNumber, UUID accountId, BigDecimal debit, BigDecimal credit) {
        static JournalLineResponse from(JournalEntryLine line) {
            return new JournalLineResponse(
                    line.lineNumber(), line.accountId(), line.debitAmount(), line.creditAmount());
        }
    }

}