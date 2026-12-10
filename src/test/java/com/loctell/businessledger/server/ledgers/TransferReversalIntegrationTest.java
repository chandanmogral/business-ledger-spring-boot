package com.loctell.businessledger.server.ledgers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.session.JwtTokenService;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.TransferDetail;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccessLevel;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccessGrantRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerTransferRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 3B: both sides of a transfer are reversed together or not at all. */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TransferReversalIntegrationTest extends PostgresIntegrationSupport {

    @Autowired LedgerJournalService ledgerJournalService;
    @Autowired ChartOfAccountsService chartOfAccountsService;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired LedgerAccessGrantRepository ledgerAccessGrantRepository;
    @Autowired JwtTokenService jwtTokenService;
    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcClient jdbc;
    @MockitoSpyBean LedgerTransferRepository ledgerTransferRepository;

    UUID orgId;
    UUID admin;
    UUID manager;
    UUID sourceOnlyManager;
    UUID viewer;
    UUID sourceLedger;
    UUID destinationLedger;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        admin = user("tr-admin-" + run, "Admin");
        manager = user("tr-mgr-" + run, "Manager");
        sourceOnlyManager = user("tr-src-" + run, "Source only");
        viewer = user("tr-view-" + run, "Viewer");
        orgId = organizationRepository.insert("TR " + run, "tr-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        for (UUID member : List.of(manager, sourceOnlyManager, viewer)) {
            membershipRepository.insert(orgId, member, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        }
        UUID ar = account("1100", "AR", GlAccountType.ASSET, NormalBalance.DEBIT);
        UUID sales = account("4000", "Sales", GlAccountType.REVENUE, NormalBalance.CREDIT);
        UUID opening = account("3100", "Opening", GlAccountType.EQUITY, NormalBalance.CREDIT);
        UUID clearing = account("1150", "Clearing", GlAccountType.ASSET, NormalBalance.DEBIT);
        UUID ar2 = account("1110", "AR 2", GlAccountType.ASSET, NormalBalance.DEBIT);
        sourceLedger = receivable("Source AR", ar, sales, opening, clearing);
        destinationLedger = receivable("Destination AR", ar2, sales, opening, clearing);
        ledgerAccessGrantRepository.grant(orgId, manager, sourceLedger, LedgerAccessLevel.MANAGER, admin);
        ledgerAccessGrantRepository.grant(orgId, manager, destinationLedger, LedgerAccessLevel.MANAGER, admin);
        ledgerAccessGrantRepository.grant(orgId, sourceOnlyManager, sourceLedger, LedgerAccessLevel.MANAGER, admin);
        ledgerAccessGrantRepository.grant(orgId, sourceOnlyManager, destinationLedger, LedgerAccessLevel.VIEWER, admin);
        ledgerAccessGrantRepository.grant(orgId, viewer, sourceLedger, LedgerAccessLevel.VIEWER, admin);
        ledgerAccessGrantRepository.grant(orgId, viewer, destinationLedger, LedgerAccessLevel.VIEWER, admin);
        ledgerJournalService.postEvent(
                admin, orgId, sourceLedger, EntryEventType.INVOICE, 50_000L, LocalDate.of(2025, 3, 1),
                "Seed invoice", null, "tr-seed-" + UUID.randomUUID());
    }

    @AfterEach
    void clear() {
        Mockito.reset(ledgerTransferRepository);
        SecurityContextHolder.clearContext();
    }

    @Test
    void reversalPostsBothSidesRestoresBalancesAndReconciles() {
        long sourceBefore = balance(sourceLedger);
        long destinationBefore = balance(destinationLedger);
        TransferDetail transfer = transfer(12_000L);
        assertThat(balance(sourceLedger)).isEqualTo(sourceBefore - 12_000L);
        assertThat(balance(destinationLedger)).isEqualTo(destinationBefore + 12_000L);

        var result = reverse(manager, transfer.transfer().id(), "Wrong ledger", key());

        assertThat(result.reversal().reason()).isEqualTo("Wrong ledger");
        assertThat(result.reversal().reversedByUserId()).isEqualTo(manager);
        var out = result.outboundReversal().entry();
        var in = result.inboundReversal().entry();
        assertThat(out.reversesEntryId()).isEqualTo(transfer.outbound().entry().id());
        assertThat(in.reversesEntryId()).isEqualTo(transfer.inbound().entry().id());
        assertThat(out.ledgerId()).isEqualTo(sourceLedger);
        assertThat(in.ledgerId()).isEqualTo(destinationLedger);
        assertThat(out.transferId()).isEqualTo(transfer.transfer().id());
        assertThat(in.transferId()).isEqualTo(transfer.transfer().id());
        assertThat(reversedBy(transfer.outbound().entry().id())).isEqualTo(out.id());
        assertThat(reversedBy(transfer.inbound().entry().id())).isEqualTo(in.id());
        assertThat(balance(sourceLedger)).isEqualTo(sourceBefore);
        assertThat(balance(destinationLedger)).isEqualTo(destinationBefore);
        // Reconciliation: the transfer and its reversal net to zero on every account, and the books balance.
        List<UUID> entryIds =
                List.of(transfer.outbound().entry().id(), transfer.inbound().entry().id(), out.id(), in.id());
        assertThat(nonZeroAccountNets(entryIds)).isZero();
        assertThat(orgDebitMinusCredit()).isZero();
        assertThat(auditCount("LEDGER_TRANSFER_REVERSED", transfer.transfer().id())).isEqualTo(1);
        // Posted originals are unchanged apart from the reversal link.
        assertThat(amountOf(transfer.outbound().entry().id())).isEqualTo(12_000L);
    }

    @Test
    void sameKeyReplaysAndDifferentRequestWithSameKeyConflicts() {
        TransferDetail transfer = transfer(3_000L);
        String key = key();
        var first = reverse(admin, transfer.transfer().id(), "Duplicate", key);
        var replay = reverse(admin, transfer.transfer().id(), "Duplicate", key);
        assertThat(replay.reversal().id()).isEqualTo(first.reversal().id());
        assertThat(replay.outboundReversal().entry().id()).isEqualTo(first.outboundReversal().entry().id());
        assertThat(reversalRows(transfer.transfer().id())).isEqualTo(1);
        assertThatThrownBy(() -> reverse(admin, transfer.transfer().id(), "Another reason", key))
                .isInstanceOf(IdempotencyConflictException.class);
        TransferDetail other = transfer(1_000L);
        assertThatThrownBy(() -> reverse(admin, other.transfer().id(), "Duplicate", key))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThat(reversalRows(other.transfer().id())).isZero();
    }

    @Test
    void alreadyReversedTransferIsRejectedWithANewKey() {
        TransferDetail transfer = transfer(2_000L);
        reverse(admin, transfer.transfer().id(), "First", key());
        assertThatThrownBy(() -> reverse(admin, transfer.transfer().id(), "Second", key()))
                .isInstanceOf(LedgerValidationException.class)
                .hasMessageContaining("already reversed");
        assertThat(reversalRows(transfer.transfer().id())).isEqualTo(1);
        assertThat(countReversalsOf(transfer.outbound().entry().id())).isEqualTo(1);
    }

    @Test
    void concurrentReversalsProduceExactlyOneReversal() throws Exception {
        TransferDetail transfer = transfer(4_000L);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                String k = key();
                Callable<Object> task =
                        () -> {
                            start.await();
                            try {
                                return reverse(admin, transfer.transfer().id(), "Race", k);
                            } catch (RuntimeException ex) {
                                return ex;
                            }
                        };
                futures.add(pool.submit(task));
            }
            start.countDown();
            int successes = 0;
            int rejected = 0;
            for (Future<Object> f : futures) {
                Object outcome = f.get(60, TimeUnit.SECONDS);
                if (outcome instanceof LedgerJournalService.TransferReversalDetail) {
                    successes++;
                } else {
                    assertThat(outcome).isInstanceOf(LedgerValidationException.class);
                    rejected++;
                }
            }
            assertThat(successes).isEqualTo(1);
            assertThat(rejected).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(reversalRows(transfer.transfer().id())).isEqualTo(1);
        assertThat(countReversalsOf(transfer.outbound().entry().id())).isEqualTo(1);
        assertThat(countReversalsOf(transfer.inbound().entry().id())).isEqualTo(1);
    }

    @Test
    void callersWithoutManageOnBothLedgersAreRejected() {
        TransferDetail transfer = transfer(1_500L);
        UUID id = transfer.transfer().id();
        assertThatThrownBy(() -> reverse(viewer, id, "No", key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> reverse(sourceOnlyManager, id, "No", key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        // Membership is re-checked on every request: a suspended manager loses access immediately.
        jdbc.sql("UPDATE app.organization_membership SET status = 'SUSPENDED' WHERE organization_id = :o AND user_id = :u")
                .param("o", orgId)
                .param("u", manager)
                .update();
        assertThatThrownBy(() -> reverse(manager, id, "No", key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> reverse(admin, UUID.randomUUID(), "No", key()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThat(reversalRows(id)).isZero();
    }

    @Test
    void blankReasonAndOneSidedTransferAreRejectedWithoutWrites() {
        TransferDetail transfer = transfer(2_500L);
        UUID id = transfer.transfer().id();
        assertThatThrownBy(() -> reverse(admin, id, "  ", key()))
                .isInstanceOf(LedgerValidationException.class);
        // A transfer whose inbound side was already reversed by some other path is one-sided: refuse it.
        var stray =
                ledgerJournalService.postEvent(
                        admin, orgId, destinationLedger, EntryEventType.INVOICE, 1L, LocalDate.of(2025, 3, 2),
                        "Stray", null, key());
        jdbc.sql("UPDATE app.journal_entry SET reversed_by_entry_id = :s WHERE organization_id = :o AND id = :e")
                .param("s", stray.entry().id())
                .param("o", orgId)
                .param("e", transfer.inbound().entry().id())
                .update();
        assertThatThrownBy(() -> reverse(admin, id, "One sided", key()))
                .isInstanceOf(LedgerValidationException.class);
        assertThat(reversalRows(id)).isZero();
        assertThat(countReversalsOf(transfer.outbound().entry().id())).isZero();
        assertThat(reversedBy(transfer.outbound().entry().id())).isNull();
    }

    @Test
    void failureAfterBothSidesArePostedRollsBackEverything() {
        TransferDetail transfer = transfer(6_000L);
        long sourceBefore = balance(sourceLedger);
        long destinationBefore = balance(destinationLedger);
        Mockito.doThrow(new IllegalStateException("simulated failure"))
                .when(ledgerTransferRepository)
                .insertReversal(any(), any(), any(), any(), any(), any());
        String k = key();
        assertThatThrownBy(() -> reverse(admin, transfer.transfer().id(), "Rollback", k))
                .isInstanceOf(IllegalStateException.class);
        Mockito.reset(ledgerTransferRepository);
        assertThat(countReversalsOf(transfer.outbound().entry().id())).isZero();
        assertThat(countReversalsOf(transfer.inbound().entry().id())).isZero();
        assertThat(reversedBy(transfer.outbound().entry().id())).isNull();
        assertThat(reversedBy(transfer.inbound().entry().id())).isNull();
        assertThat(balance(sourceLedger)).isEqualTo(sourceBefore);
        assertThat(balance(destinationLedger)).isEqualTo(destinationBefore);
        // The same key works afterwards because nothing was registered.
        var ok = reverse(admin, transfer.transfer().id(), "Rollback", k);
        assertThat(ok.reversal().transferId()).isEqualTo(transfer.transfer().id());
    }

    @Test
    void httpEndpointRequiresKeyAndReturnsBothSides() throws Exception {
        TransferDetail transfer = transfer(1_200L);
        String token = jwtTokenService.issueAccessToken(manager).token();
        String path = "/api/v1/organizations/" + orgId + "/ledgers/transfers/" + transfer.transfer().id();
        String body = "{\"description\":\"Undo transfer\",\"reason\":\"Posted to wrong ledger\"}";
        mockMvc.perform(
                        post(path + "/reverse")
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isBadRequest());
        String k = key();
        String json =
                mockMvc.perform(
                                post(path + "/reverse")
                                        .header("Authorization", "Bearer " + token)
                                        .header("Idempotency-Key", k)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode node = objectMapper.readTree(json);
        assertThat(node.get("transferId").asText()).isEqualTo(transfer.transfer().id().toString());
        assertThat(node.get("reason").asText()).isEqualTo("Posted to wrong ledger");
        assertThat(node.get("outboundReversal").get("reversalReason").asText()).isEqualTo("Posted to wrong ledger");
        assertThat(node.get("inboundReversal").get("reversesEntryId").asText())
                .isEqualTo(transfer.inbound().entry().id().toString());
        mockMvc.perform(
                        post(path + "/reverse")
                                .header("Authorization", "Bearer " + token)
                                .header("Idempotency-Key", k)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"description\":\"Undo transfer\",\"reason\":\"Changed\"}"))
                .andExpect(status().isConflict());
        String viewerToken = jwtTokenService.issueAccessToken(viewer).token();
        mockMvc.perform(get(path + "/reversal").header("Authorization", "Bearer " + viewerToken))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post(path + "/reverse")
                                .header("Authorization", "Bearer " + viewerToken)
                                .header("Idempotency-Key", key())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isForbidden());
    }

    /** Phase 4 decision: reversal entries use today's date in the organization time zone. */
    @Test
    void reversalEntriesAreDatedTodayInTheOrganizationTimeZone() {
        // UTC+14, so "today" here differs from UTC for most of the day.
        organizationRepository.updateTimezone(orgId, "Pacific/Kiritimati");
        java.time.ZoneId zone = java.time.ZoneId.of("Pacific/Kiritimati");
        TransferDetail transfer = transfer(3_000L);
        assertThat(transfer.outbound().entry().entryDate()).isEqualTo(LocalDate.of(2025, 3, 5));

        LocalDate before = LocalDate.now(zone);
        var result = reverse(manager, transfer.transfer().id(), "Wrong date", key());
        LocalDate after = LocalDate.now(zone);

        for (var side : List.of(result.outboundReversal().entry(), result.inboundReversal().entry())) {
            assertThat(side.entryDate()).isBetween(before, after);
            assertThat(side.entryDate()).isNotEqualTo(LocalDate.of(2025, 3, 5));
        }
        // The originals keep their own date.
        assertThat(transfer.inbound().entry().entryDate()).isEqualTo(LocalDate.of(2025, 3, 5));
    }

    @Test
    void singleEntryReversalIsDatedTodayInTheOrganizationTimeZone() {
        organizationRepository.updateTimezone(orgId, "Pacific/Kiritimati");
        java.time.ZoneId zone = java.time.ZoneId.of("Pacific/Kiritimati");
        var invoice =
                ledgerJournalService.postEvent(
                        admin, orgId, sourceLedger, EntryEventType.INVOICE, 4_000L, LocalDate.of(2025, 2, 10),
                        "Old invoice", null, key());

        LocalDate before = LocalDate.now(zone);
        var reversal =
                ledgerJournalService.reverseLedgerEntry(
                        manager, orgId, sourceLedger, invoice.entry().id(), "Reverse invoice", null, "Duplicate", key());
        LocalDate after = LocalDate.now(zone);

        assertThat(reversal.entry().entryDate()).isBetween(before, after);
        assertThat(reversal.entry().reversesEntryId()).isEqualTo(invoice.entry().id());
    }

    private LedgerJournalService.TransferReversalDetail reverse(UUID caller, UUID transferId, String reason, String key) {
        return ledgerJournalService.reverseTransfer(caller, orgId, transferId, "Reverse transfer", null, reason, key);
    }

    private TransferDetail transfer(long paise) {
        return ledgerJournalService.transfer(
                admin, orgId, sourceLedger, destinationLedger, paise, LocalDate.of(2025, 3, 5), "Move", null, key());
    }

    private long balance(UUID ledgerId) {
        return ledgerJournalService.getLedger(admin, orgId, ledgerId).balancePaise();
    }

    private UUID reversedBy(UUID entryId) {
        return jdbc.sql("SELECT reversed_by_entry_id FROM app.journal_entry WHERE organization_id = :o AND id = :e")
                .param("o", orgId)
                .param("e", entryId)
                .query(UUID.class)
                .optional()
                .orElse(null);
    }

    private long amountOf(UUID entryId) {
        return jdbc.sql("SELECT amount_paise FROM app.journal_entry WHERE organization_id = :o AND id = :e")
                .param("o", orgId)
                .param("e", entryId)
                .query(Long.class)
                .single();
    }

    private int reversalRows(UUID transferId) {
        return jdbc.sql("SELECT COUNT(*) FROM app.ledger_transfer_reversal WHERE organization_id = :o AND transfer_id = :t")
                .param("o", orgId)
                .param("t", transferId)
                .query(Integer.class)
                .single();
    }

    private int countReversalsOf(UUID entryId) {
        return jdbc.sql("SELECT COUNT(*) FROM app.journal_entry WHERE organization_id = :o AND reverses_entry_id = :e")
                .param("o", orgId)
                .param("e", entryId)
                .query(Integer.class)
                .single();
    }

    private int nonZeroAccountNets(List<UUID> entryIds) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM (
                          SELECT account_id, SUM(debit_paise - credit_paise) AS net
                          FROM app.journal_entry_line
                          WHERE organization_id = :o AND journal_entry_id IN (:ids)
                          GROUP BY account_id
                        ) t WHERE net <> 0
                        """)
                .param("o", orgId)
                .param("ids", entryIds)
                .query(Integer.class)
                .single();
    }

    private long orgDebitMinusCredit() {
        return jdbc.sql(
                        """
                        SELECT COALESCE(SUM(l.debit_paise - l.credit_paise), 0)
                        FROM app.journal_entry_line l
                        JOIN app.journal_entry e ON e.organization_id = l.organization_id AND e.id = l.journal_entry_id
                        WHERE l.organization_id = :o AND e.status = 'POSTED'
                        """)
                .param("o", orgId)
                .query(Long.class)
                .single();
    }

    private int auditCount(String action, UUID target) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM app.audit_event
                        WHERE organization_id = :o AND action = :a AND target_id = :t
                        """)
                .param("o", orgId)
                .param("a", action)
                .param("t", target.toString())
                .query(Integer.class)
                .single();
    }

    private UUID user(String prefix, String name) {
        return appUserRepository.insert(prefix + "@example.com", name, UserStatus.ACTIVE).id();
    }

    private UUID account(String code, String name, GlAccountType type, NormalBalance balance) {
        return chartOfAccountsService.createAccount(admin, orgId, code, name, type, balance, null).id();
    }

    private UUID receivable(String name, UUID primary, UUID sales, UUID opening, UUID clearing) {
        return ledgerJournalService
                .createLedger(
                        admin,
                        orgId,
                        name,
                        null,
                        LedgerDirection.RECEIVABLE,
                        Map.of(
                                LedgerAccountRole.PRIMARY.name(), primary,
                                LedgerAccountRole.SALES.name(), sales,
                                LedgerAccountRole.OPENING_BALANCE.name(), opening,
                                LedgerAccountRole.CLEARING.name(), clearing))
                .id();
    }

    private static String key() {
        return "tr-" + UUID.randomUUID();
    }
}
