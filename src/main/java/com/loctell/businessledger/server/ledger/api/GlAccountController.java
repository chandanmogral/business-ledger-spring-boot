package com.loctell.businessledger.server.ledger.api;

import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.JournalEntryService;
import com.loctell.businessledger.server.ledger.domain.GlAccount;
import com.loctell.businessledger.server.ledger.domain.GlAccountStatus;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/accounts")
public class GlAccountController {

    private final ChartOfAccountsService chartOfAccountsService;
    private final JournalEntryService journalEntryService;
    private final CurrentUserProvider currentUserProvider;

    public GlAccountController(
            ChartOfAccountsService chartOfAccountsService,
            JournalEntryService journalEntryService,
            CurrentUserProvider currentUserProvider) {
        this.chartOfAccountsService = chartOfAccountsService;
        this.journalEntryService = journalEntryService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<GlAccountResponse> list(
            @PathVariable UUID organizationId, @RequestParam(required = false) GlAccountStatus status) {
        return chartOfAccountsService
                .listAccounts(currentUserProvider.requireUserId(), organizationId, status)
                .stream()
                .map(GlAccountResponse::from)
                .toList();
    }

    @GetMapping(path = "/{accountId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public GlAccountResponse get(@PathVariable UUID organizationId, @PathVariable UUID accountId) {
        return GlAccountResponse.from(
                chartOfAccountsService.getAccount(currentUserProvider.requireUserId(), organizationId, accountId));
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public GlAccountResponse create(
            @PathVariable UUID organizationId, @Valid @RequestBody CreateGlAccountRequest body) {
        NormalBalance normal =
                body.normalBalance() == null
                        ? body.accountType().defaultNormalBalance()
                        : body.normalBalance();
        return GlAccountResponse.from(
                chartOfAccountsService.createAccount(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        body.code(),
                        body.name(),
                        body.accountType(),
                        normal,
                        body.parentAccountId()));
    }

    @GetMapping(path = "/{accountId}/ledger", produces = MediaType.APPLICATION_JSON_VALUE)
    public AccountLedgerResponse ledger(
            @PathVariable UUID organizationId,
            @PathVariable UUID accountId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        var ledger =
                journalEntryService.accountLedger(
                        currentUserProvider.requireUserId(), organizationId, accountId, from, to, page, size);
        return new AccountLedgerResponse(
                ledger.page(),
                ledger.size(),
                ledger.closingBalance(),
                ledger.lines().stream()
                        .map(
                                l ->
                                        new AccountLedgerResponse.Item(
                                                l.journalEntryId(),
                                                l.entryDate(),
                                                l.description(),
                                                l.reference(),
                                                l.lineNumber(),
                                                l.debit(),
                                                l.credit(),
                                                l.runningBalance()))
                        .toList());
    }

    @PatchMapping(path = "/{accountId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public GlAccountResponse update(
            @PathVariable UUID organizationId,
            @PathVariable UUID accountId,
            @Valid @RequestBody UpdateGlAccountRequest body) {
        return GlAccountResponse.from(
                chartOfAccountsService.updateAccount(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        accountId,
                        body.name(),
                        body.status()));
    }

    public record CreateGlAccountRequest(
            @NotBlank String code,
            @NotBlank String name,
            @NotNull GlAccountType accountType,
            NormalBalance normalBalance,
            UUID parentAccountId) {}

    public record UpdateGlAccountRequest(@NotBlank String name, @NotNull GlAccountStatus status) {}

    public record AccountLedgerResponse(
            int page, int size, BigDecimal runningBalance, List<Item> items) {
        public record Item(
                UUID journalEntryId,
                LocalDate entryDate,
                String description,
                String reference,
                int lineNumber,
                BigDecimal debit,
                BigDecimal credit,
                BigDecimal runningBalance) {}
    }

    public record GlAccountResponse(
            UUID id,
            String code,
            String name,
            GlAccountType accountType,
            NormalBalance normalBalance,
            UUID parentAccountId,
            GlAccountStatus status) {
        static GlAccountResponse from(GlAccount account) {
            return new GlAccountResponse(
                    account.id(),
                    account.code(),
                    account.name(),
                    account.accountType(),
                    account.normalBalance(),
                    account.parentAccountId(),
                    account.status());
        }
    }
}