package com.loctell.businessledger.server.ledgers.api;

import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/ledger-writes")
public class LedgerWriteIdempotencyController {

    private final LedgerJournalService ledgerJournalService;
    private final CurrentUserProvider currentUserProvider;

    public LedgerWriteIdempotencyController(
            LedgerJournalService ledgerJournalService, CurrentUserProvider currentUserProvider) {
        this.ledgerJournalService = ledgerJournalService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping(path = "/idempotency-keys/{idempotencyKey}", produces = MediaType.APPLICATION_JSON_VALUE)
    public LedgerJournalService.IdempotencyWriteStatus idempotencyKeyStatus(
            @PathVariable UUID organizationId, @PathVariable String idempotencyKey) {
        return ledgerJournalService.lookupIdempotencyWriteStatus(
                currentUserProvider.requireUserId(), organizationId, idempotencyKey);
    }
}