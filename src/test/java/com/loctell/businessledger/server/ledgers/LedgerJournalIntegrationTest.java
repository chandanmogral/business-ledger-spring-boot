package com.loctell.businessledger.server.ledgers;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccessLevel;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccessGrantRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class LedgerJournalIntegrationTest extends PostgresIntegrationSupport {

    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AuthorizationService authorizationService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired LedgerAccessGrantRepository ledgerAccessGrantRepository;
    @Autowired JdbcClient jdbc;

    UUID orgId;
    UUID admin;
    UUID viewer;
    UUID receivableManager;
    UUID ar;
    UUID sales;
    UUID opening;
    UUID bank;
    UUID clearing;
    UUID ap;
    UUID expense;
    UUID receivableLedger;
    UUID payableLedger;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = appUserRepository.insert("lj-admin-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
        viewer = appUserRepository.insert("lj-view-" + run + "@example.com", "View", UserStatus.ACTIVE).id();
        receivableManager =
                appUserRepository.insert("lj-mgr-" + run + "@example.com", "Mgr", UserStatus.ACTIVE).id();
        orgId = organizationRepository.insert("LJ " + run, "lj-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, viewer, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgId, receivableManager, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        ar = accountAsset("1100", "AR");
        sales = accountRevenue("4000", "Sales");
        opening = accountEquity("3100", "Opening");
        bank = accountAsset("1000", "Bank");
        clearing = accountAsset("1150", "Clearing");
        ap = accountLiability("2100", "AP");
        expense = accountExpense("5000", "Expense");
        receivableLedger =
                ledgerJournalService
                        .createLedger(
                                admin,
                                orgId,
                                "Customer AR",
                                "Biz A",
                                LedgerDirection.RECEIVABLE,
                                bank,
                                Map.of(
                                        LedgerAccountRole.PRIMARY.name(),
                                        ar,
                                        LedgerAccountRole.SALES.name(),
                                        sales,
                                        LedgerAccountRole.OPENING_BALANCE.name(),
                                        opening,
                                        LedgerAccountRole.CLEARING.name(),
                                        clearing))
                        .id();
        payableLedger =
                ledgerJournalService
                        .createLedger(
                                admin,
                                orgId,
                                "Supplier AP",
                                "Biz A",
                                LedgerDirection.PAYABLE,
                                bank,
                                Map.of(
                                        LedgerAccountRole.PRIMARY.name(),
                                        ap,
                                        LedgerAccountRole.EXPENSE.name(),
                                        expense,
                                        LedgerAccountRole.OPENING_BALANCE.name(),
                                        opening,
                                        LedgerAccountRole.CLEARING.name(),
                                        clearing))
                        .id();
        ledgerAccessGrantRepository.grant(orgId, viewer, receivableLedger, LedgerAccessLevel.VIEWER, admin);
        ledgerAccessGrantRepository.grant(orgId, receivableManager, receivableLedger, LedgerAccessLevel.MANAGER, admin);
        ledgerAccessGrantRepository.grant(orgId, receivableManager, payableLedger, LedgerAccessLevel.MANAGER, admin);
    }

    @Test
    void reversalRestoresLedgerBalanceAndMetadata() {
        var posted =
                ledgerJournalService.postEvent(
                        admin,
                        orgId,
                        receivableLedger,
                        EntryEventType.INVOICE,
                        7_500L,
                        LocalDate.of(2025, 6, 1),
                        "Balance test",
                        "INV-BAL",
                        "bal-pre-" + UUID.randomUUID());
        assertThat(ledgerJournalService.getLedger(admin, orgId, receivableLedger).balancePaise())
                .isEqualTo(7_500L);
        String key = "bal-rev-" + UUID.randomUUID();
        var reversal =
                ledgerJournalService.reverseLedgerEntry(
                        admin,
                        orgId,
                        receivableLedger,
                        posted.entry().id(),
                        "Undo",
                        "REV",
                        "Wrong amount",
                        key);
        assertThat(reversal.entry().ledgerId()).isEqualTo(receivableLedger);
        assertThat(reversal.entry().amountPaise()).isEqualTo(7_500L);
        assertThat(ledgerJournalService.getLedger(admin, orgId, receivableLedger).balancePaise()).isZero();
        var history =
                ledgerJournalService.ledgerHistory(
                        admin, orgId, receivableLedger, null, null, null, 0, 10);
        assertThat(history.entries()).hasSize(2);
        assertThat(
                        ledgerJournalService.reverseLedgerEntry(
                                admin,
                                orgId,
                                receivableLedger,
                                posted.entry().id(),
                                "Undo",
                                "REV",
                                "Wrong amount",
                                key)
                        .entry()
                        .id())
                .isEqualTo(reversal.entry().id());
    }

    @Test
    void transferEntryCannotBeReversedIndividually() {
        ledgerJournalService.postEvent(
                admin,
                orgId,
                receivableLedger,
                EntryEventType.INVOICE,
                10_000L,
                LocalDate.now(),
                "Seed xfer",
                null,
                "xfer-seed-" + UUID.randomUUID());
        var xfer =
                ledgerJournalService.transfer(
                        admin,
                        orgId,
                        receivableLedger,
                        payableLedger,
                        4_000L,
                        LocalDate.now(),
                        "T",
                        null,
                        "xfer-" + UUID.randomUUID());
        UUID outboundId = xfer.outbound().entry().id();
        assertThatThrownBy(
                        () ->
                                ledgerJournalService.reverseLedgerEntry(
                                        admin,
                                        orgId,
                                        receivableLedger,
                                        outboundId,
                                        "Nope",
                                        null,
                                        "Because",
                                        null))
                .isInstanceOf(com.loctell.businessledger.server.ledger.LedgerValidationException.class);
        assertThat(countReversalsFor(outboundId)).isZero();
    }

    @Test
    void ledgerReversalOnOwningRouteSucceedsForManager() {
        var posted =
                ledgerJournalService.postEvent(
                        admin,
                        orgId,
                        receivableLedger,
                        EntryEventType.INVOICE,
                        5_000L,
                        LocalDate.of(2025, 5, 1),
                        "To reverse",
                        null,
                        "pre-" + UUID.randomUUID());
        var reversal =
                ledgerJournalService.reverseLedgerEntry(
                        receivableManager,
                        orgId,
                        receivableLedger,
                        posted.entry().id(),
                        "Reversal",
                        null,
                        "Correction",
                        "rev-" + UUID.randomUUID());
        assertThat(reversal.entry().reversesEntryId()).isEqualTo(posted.entry().id());
        assertThat(countReversalsFor(posted.entry().id())).isEqualTo(1);
    }

    @Test
    void ledgerReversalMismatchedRouteLedgerRejected() {
        var posted =
                ledgerJournalService.postEvent(
                        admin,
                        orgId,
                        receivableLedger,
                        EntryEventType.INVOICE,
                        2_000L,
                        LocalDate.now(),
                        "Mismatch target",
                        null,
                        "m-" + UUID.randomUUID());
        assertThatThrownBy(
                        () ->
                                ledgerJournalService.reverseLedgerEntry(
                                        admin,
                                        orgId,
                                        payableLedger,
                                        posted.entry().id(),
                                        "Bad path",
                                        null,
                                        "Reason",
                                        null))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThat(countReversalsFor(posted.entry().id())).isZero();
    }

    @Test
    void ledgerReversalMismatchDoesNotConsumeIdempotencyKey() {
        var posted =
                ledgerJournalService.postEvent(
                        admin,
                        orgId,
                        receivableLedger,
                        EntryEventType.INVOICE,
                        3_000L,
                        LocalDate.now(),
                        "Idem test",
                        null,
                        "idem-pre-" + UUID.randomUUID());
        String key = "rev-idem-" + UUID.randomUUID();
        assertThatThrownBy(
                        () ->
                                ledgerJournalService.reverseLedgerEntry(
                                        admin,
                                        orgId,
                                        payableLedger,
                                        posted.entry().id(),
                                        "Wrong ledger in path",
                                        null,
                                        "Because",
                                        key))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThat(countIdempotencyForKey(key)).isZero();
        var success =
                ledgerJournalService.reverseLedgerEntry(
                        admin,
                        orgId,
                        receivableLedger,
                        posted.entry().id(),
                        "Correct path",
                        null,
                        "Because",
                        key);
        assertThat(success.entry().reversesEntryId()).isEqualTo(posted.entry().id());
        assertThat(countIdempotencyForKey(key)).isEqualTo(1);
    }

    @Test
    void payableManagerGrantDoesNotReverseReceivableEntryViaWrongRoute() {
        UUID payableOnlyManager =
                appUserRepository
                        .insert(
                                "pay-only-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com",
                                "PayMgr",
                                UserStatus.ACTIVE)
                        .id();
        membershipRepository.insert(orgId, payableOnlyManager, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        ledgerAccessGrantRepository.grant(
                orgId, payableOnlyManager, payableLedger, LedgerAccessLevel.MANAGER, admin);
        var posted =
                ledgerJournalService.postEvent(
                        admin,
                        orgId,
                        receivableLedger,
                        EntryEventType.INVOICE,
                        1_500L,
                        LocalDate.now(),
                        "Receivable only",
                        null,
                        "po-" + UUID.randomUUID());
        assertThatThrownBy(
                        () ->
                                ledgerJournalService.reverseLedgerEntry(
                                        payableOnlyManager,
                                        orgId,
                                        payableLedger,
                                        posted.entry().id(),
                                        "Cross-route",
                                        null,
                                        "Attempt",
                                        null))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(
                        () ->
                                ledgerJournalService.reverseLedgerEntry(
                                        payableOnlyManager,
                                        orgId,
                                        receivableLedger,
                                        posted.entry().id(),
                                        "Correct route",
                                        null,
                                        "Attempt",
                                        null))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThat(countReversalsFor(posted.entry().id())).isZero();
    }

    @Test
    void invoiceIncreasesReceivableBalance() {
        String key = "inv-" + UUID.randomUUID();
        ledgerJournalService.postEvent(
                admin,
                orgId,
                receivableLedger,
                EntryEventType.INVOICE,
                12_345L,
                LocalDate.of(2025, 3, 1),
                "Invoice 1",
                "REF-1",
                key);
        long balance =
                ledgerJournalService.getLedger(admin, orgId, receivableLedger).balancePaise();
        assertThat(balance).isEqualTo(12_345L);
        var again =
                ledgerJournalService.postEvent(
                        admin,
                        orgId,
                        receivableLedger,
                        EntryEventType.INVOICE,
                        12_345L,
                        LocalDate.of(2025, 3, 1),
                        "Invoice 1",
                        "REF-1",
                        key);
        assertThat(again.entry().amountPaise()).isEqualTo(12_345L);
    }

    @Test
    void viewerCannotPost() {
        assertThatThrownBy(
                        () ->
                                ledgerJournalService.postEvent(
                                        viewer,
                                        orgId,
                                        receivableLedger,
                                        EntryEventType.INVOICE,
                                        100L,
                                        LocalDate.now(),
                                        "x",
                                        null,
                                        null))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void lookupIdempotencyWriteStatusForCommittedPost() {
        String key = "status-lookup-" + UUID.randomUUID();
        var posted =
                ledgerJournalService.postEvent(
                        admin,
                        orgId,
                        receivableLedger,
                        EntryEventType.INVOICE,
                        12_345L,
                        LocalDate.of(2025, 5, 1),
                        "Lookup",
                        null,
                        key);
        var status = ledgerJournalService.lookupIdempotencyWriteStatus(admin, orgId, key);
        assertThat(status.status()).isEqualTo("committed");
        assertThat(status.operation()).isEqualTo("POST_EVENT");
        assertThat(status.entryId()).isEqualTo(posted.entry().id());
        assertThat(status.ledgerId()).isEqualTo(receivableLedger);
        assertThat(ledgerJournalService.lookupIdempotencyWriteStatus(admin, orgId, "missing-key-12345678").status())
                .isEqualTo("unknown");
    }

    @Test
    void lookupIdempotencyWriteStatusRequiresMembershipBeforeKeyProbe() {
        UUID outsider = appUserRepository.insert("lj-out-" + UUID.randomUUID(), "Out", UserStatus.ACTIVE).id();
        String key = "status-out-" + UUID.randomUUID();
        ledgerJournalService.postEvent(
                admin,
                orgId,
                receivableLedger,
                EntryEventType.INVOICE,
                100L,
                LocalDate.of(2025, 5, 2),
                "Seed",
                null,
                key);
        assertThat(ledgerJournalService.lookupIdempotencyWriteStatus(outsider, orgId, key).status())
                .isEqualTo("unknown");
        assertThat(ledgerJournalService.lookupIdempotencyWriteStatus(outsider, orgId, "missing-key-12345678").status())
                .isEqualTo("unknown");
    }

    @Test
    void lookupIdempotencyWriteStatusHidesCommittedKeyWithoutLedgerRead() {
        UUID memberNoGrant =
                appUserRepository.insert("lj-noread-" + UUID.randomUUID(), "NoGrant", UserStatus.ACTIVE).id();
        membershipRepository.insert(orgId, memberNoGrant, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        String key = "status-noread-" + UUID.randomUUID();
        ledgerJournalService.postEvent(
                admin,
                orgId,
                receivableLedger,
                EntryEventType.INVOICE,
                100L,
                LocalDate.of(2025, 5, 3),
                "Hidden",
                null,
                key);
        assertThat(ledgerJournalService.lookupIdempotencyWriteStatus(memberNoGrant, orgId, key).status())
                .isEqualTo("unknown");
        assertThat(
                        ledgerJournalService
                                .lookupIdempotencyWriteStatus(memberNoGrant, orgId, "missing-key-12345678")
                                .status())
                .isEqualTo("unknown");
    }

    @Test
    void lookupIdempotencyWriteStatusReturnsCommittedForLedgerReader() {
        String key = "status-viewer-" + UUID.randomUUID();
        var posted =
                ledgerJournalService.postEvent(
                        admin,
                        orgId,
                        receivableLedger,
                        EntryEventType.INVOICE,
                        500L,
                        LocalDate.of(2025, 5, 4),
                        "Viewer read",
                        null,
                        key);
        var status = ledgerJournalService.lookupIdempotencyWriteStatus(viewer, orgId, key);
        assertThat(status.status()).isEqualTo("committed");
        assertThat(status.entryId()).isEqualTo(posted.entry().id());
        assertThat(ledgerJournalService.lookupIdempotencyWriteStatus(viewer, orgId, "missing-key-12345678").status())
                .isEqualTo("unknown");
    }

    @Test
    void transferMovesBalanceAtomically() {
        ledgerJournalService.postEvent(
                admin,
                orgId,
                receivableLedger,
                EntryEventType.INVOICE,
                50_000L,
                LocalDate.of(2025, 4, 1),
                "Seed",
                null,
                "seed-" + UUID.randomUUID());
        String tKey = "xfer-" + UUID.randomUUID();
        var xfer =
                ledgerJournalService.transfer(
                        admin,
                        orgId,
                        receivableLedger,
                        payableLedger,
                        20_000L,
                        LocalDate.of(2025, 4, 2),
                        "Move",
                        null,
                        tKey);
        assertThat(ledgerJournalService.getLedger(admin, orgId, receivableLedger).balancePaise())
                .isEqualTo(30_000L);
        assertThat(ledgerJournalService.getLedger(admin, orgId, payableLedger).balancePaise()).isEqualTo(20_000L);
        var retry =
                ledgerJournalService.transfer(
                        admin,
                        orgId,
                        receivableLedger,
                        payableLedger,
                        20_000L,
                        LocalDate.of(2025, 4, 2),
                        "Move",
                        null,
                        tKey);
        assertThat(retry.transfer().id()).isEqualTo(xfer.transfer().id());
    }

    @Test
    void transferIdempotencyKeyMismatchConflicts() {
        String key = "xfer-c-" + UUID.randomUUID();
        ledgerJournalService.transfer(
                admin,
                orgId,
                receivableLedger,
                payableLedger,
                1_000L,
                LocalDate.now(),
                "a",
                null,
                key);
        assertThatThrownBy(
                        () ->
                                ledgerJournalService.transfer(
                                        admin,
                                        orgId,
                                        receivableLedger,
                                        payableLedger,
                                        2_000L,
                                        LocalDate.now(),
                                        "a",
                                        null,
                                        key))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    private int countIdempotencyForKey(String key) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM app.journal_write_idempotency
                        WHERE organization_id = :org AND idempotency_key = :key
                        """)
                .param("org", orgId)
                .param("key", key)
                .query(Integer.class)
                .single();
    }

    private int countReversalsFor(UUID originalEntryId) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM app.journal_entry
                        WHERE organization_id = :org AND reverses_entry_id = :original
                        """)
                .param("org", orgId)
                .param("original", originalEntryId)
                .query(Integer.class)
                .single();
    }

    private UUID accountAsset(String code, String name) {
        return chartOfAccountsService
                .createAccount(
                        admin,
                        orgId,
                        code,
                        name,
                        GlAccountType.ASSET,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                        null)
                .id();
    }

    private UUID accountRevenue(String code, String name) {
        return chartOfAccountsService
                .createAccount(
                        admin,
                        orgId,
                        code,
                        name,
                        GlAccountType.REVENUE,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                        null)
                .id();
    }

    private UUID accountEquity(String code, String name) {
        return chartOfAccountsService
                .createAccount(
                        admin,
                        orgId,
                        code,
                        name,
                        GlAccountType.EQUITY,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                        null)
                .id();
    }

    private UUID accountLiability(String code, String name) {
        return chartOfAccountsService
                .createAccount(
                        admin,
                        orgId,
                        code,
                        name,
                        GlAccountType.LIABILITY,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.CREDIT,
                        null)
                .id();
    }

    private UUID accountExpense(String code, String name) {
        return chartOfAccountsService
                .createAccount(
                        admin,
                        orgId,
                        code,
                        name,
                        GlAccountType.EXPENSE,
                        com.loctell.businessledger.server.ledger.domain.NormalBalance.DEBIT,
                        null)
                .id();
    }
}