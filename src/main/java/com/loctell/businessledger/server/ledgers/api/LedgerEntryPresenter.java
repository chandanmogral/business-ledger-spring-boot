package com.loctell.businessledger.server.ledgers.api;

import com.loctell.businessledger.server.ledger.JournalEntryService.EntryWithLines;
import com.loctell.businessledger.server.ledger.domain.JournalEntryLine;
import com.loctell.businessledger.server.ledgers.persistence.EntryPresentationRepository;
import com.loctell.businessledger.server.ledgers.persistence.EntryPresentationRepository.AccountLabel;
import com.loctell.businessledger.server.ledgers.persistence.EntryPresentationRepository.EntryMeta;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Builds ledger entry responses with creator, posted time, reversal reason and line account names.
 * Callers must already have checked read access to every entry passed in.
 */
@Component
public class LedgerEntryPresenter {

    private final EntryPresentationRepository repository;

    public LedgerEntryPresenter(EntryPresentationRepository repository) {
        this.repository = repository;
    }

    public Context load(UUID organizationId, Collection<EntryWithLines> bundles) {
        Set<UUID> entryIds = new LinkedHashSet<>();
        Set<UUID> accountIds = new LinkedHashSet<>();
        for (EntryWithLines bundle : bundles) {
            if (bundle == null) {
                continue;
            }
            entryIds.add(bundle.entry().id());
            for (JournalEntryLine line : bundle.lines()) {
                accountIds.add(line.accountId());
            }
        }
        return new Context(
                repository.findEntryMeta(organizationId, entryIds),
                repository.findAccountLabels(organizationId, accountIds));
    }

    public LedgerJournalController.LedgerEntryResponse present(UUID organizationId, EntryWithLines bundle) {
        return LedgerJournalController.LedgerEntryResponse.from(bundle, load(organizationId, List.of(bundle)));
    }

    public record Context(Map<UUID, EntryMeta> entries, Map<UUID, AccountLabel> accounts) {
        public static Context empty() {
            return new Context(Map.of(), Map.of());
        }

        EntryMeta meta(UUID entryId) {
            return entries.get(entryId);
        }

        AccountLabel account(UUID accountId) {
            return accounts.get(accountId);
        }
    }
}
