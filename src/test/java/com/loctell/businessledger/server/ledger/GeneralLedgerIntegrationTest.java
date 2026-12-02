package com.loctell.businessledger.server.ledger;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.domain.GlAccountStatus;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.JournalEntryStatus;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class GeneralLedgerIntegrationTest extends PostgresIntegrationSupport {

  @Autowired ChartOfAccountsService chartOfAccountsService;
  @Autowired JournalEntryService journalEntryService;
  @Autowired AppUserRepository appUserRepository;
  @Autowired OrganizationRepository organizationRepository;
  @Autowired OrganizationMembershipRepository membershipRepository;
  @Autowired JdbcClient jdbc;

  UUID org1;
  UUID org2;
  UUID admin;
  UUID member;
  UUID cash;
  UUID equity;

  @BeforeEach
  void seed() {
    String run = UUID.randomUUID().toString().substring(0, 8);
    admin = appUserRepository.insert("gl-admin-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
    member = appUserRepository.insert("gl-member-" + run + "@example.com", "Member", UserStatus.ACTIVE).id();
    org1 = organizationRepository.insert("Org GL " + run, "org-gl-" + run, OrganizationStatus.ACTIVE);
    org2 = organizationRepository.insert("Org GL 2 " + run, "org-gl-2-" + run, OrganizationStatus.ACTIVE);
    membershipRepository.insert(org1, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
    membershipRepository.insert(org1, member, OrgRole.MEMBER, MembershipStatus.ACTIVE);
    membershipRepository.insert(org2, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
    cash =
        chartOfAccountsService
            .createAccount(admin, org1, "1000", "Cash", GlAccountType.ASSET, NormalBalance.DEBIT, null)
            .id();
    equity =
        chartOfAccountsService
            .createAccount(admin, org1, "3000", "Equity", GlAccountType.EQUITY, NormalBalance.CREDIT, null)
            .id();
  }

  @Test
  void memberCanReadButCannotPost() {
    var draft =
        journalEntryService.createDraft(
            admin,
            org1,
            LocalDate.now(),
            "Opening",
            null,
            balancedLines("100.00"),
            null);
    assertThatThrownBy(() -> journalEntryService.postDraft(member, org1, draft.entry().id()))
        .isInstanceOf(AuthorizationService.AuthorizationException.class);
    assertThat(journalEntryService.getEntry(member, org1, draft.entry().id()).entry().status())
        .isEqualTo(JournalEntryStatus.DRAFT);
  }

  @Test
  void accountCodeUniquePerOrganizationNotGlobally() {
    chartOfAccountsService.createAccount(
        admin, org2, "1000", "Cash B", GlAccountType.ASSET, NormalBalance.DEBIT, null);
    assertThatThrownBy(
            () ->
                chartOfAccountsService.createAccount(
                    admin, org1, "1000", "Dup", GlAccountType.ASSET, NormalBalance.DEBIT, null))
        .isInstanceOf(LedgerValidationException.class);
  }

  @Test
  void crossOrganizationAccountReferenceForbidden() {
    var otherOrgCash =
        chartOfAccountsService
            .createAccount(admin, org2, "1000", "Cash", GlAccountType.ASSET, NormalBalance.DEBIT, null)
            .id();
    assertThatThrownBy(
            () ->
                journalEntryService.createDraft(
                    admin,
                    org1,
                    LocalDate.now(),
                    "Cross",
                    null,
                    List.of(
                        new JournalEntryService.LineInput(otherOrgCash, new BigDecimal("10.00"), null),
                        new JournalEntryService.LineInput(equity, null, new BigDecimal("10.00"))),
                    null))
        .isInstanceOf(AuthorizationService.AuthorizationException.class);
  }

  @Test
  void balancedPostSucceedsAndIsImmutable() {
    var draft =
        journalEntryService.createDraft(
            admin, org1, LocalDate.now(), "Balanced", null, balancedLines("250.00"), null);
    var posted = journalEntryService.postDraft(admin, org1, draft.entry().id());
    assertThat(posted.entry().status()).isEqualTo(JournalEntryStatus.POSTED);
    assertThatThrownBy(
            () ->
                journalEntryService.updateDraft(
                    admin,
                    org1,
                    posted.entry().id(),
                    LocalDate.now(),
                    "Changed",
                    null,
                    balancedLines("1.00")))
        .isInstanceOf(LedgerValidationException.class);
  }

  @Test
  void unbalancedPostFailsWithoutMarkingPosted() {
    var draft =
        journalEntryService.createDraft(
            admin,
            org1,
            LocalDate.now(),
            "Bad",
            null,
            List.of(
                new JournalEntryService.LineInput(cash, new BigDecimal("10.00"), null),
                new JournalEntryService.LineInput(equity, null, new BigDecimal("9.00"))),
            null);
    assertThatThrownBy(() -> journalEntryService.postDraft(admin, org1, draft.entry().id()))
        .isInstanceOf(LedgerValidationException.class);
    assertThat(journalEntryService.getEntry(admin, org1, draft.entry().id()).entry().status())
        .isEqualTo(JournalEntryStatus.DRAFT);
  }

  @Test
  void concurrentPostOnlyOnePosts() throws Exception {
    var draft =
        journalEntryService.createDraft(
            admin, org1, LocalDate.now(), "Concurrent", null, balancedLines("75.00"), null);
    UUID entryId = draft.entry().id();
    var pool = Executors.newFixedThreadPool(4);
    try {
      Callable<JournalEntryStatus> post = () -> journalEntryService.postDraft(admin, org1, entryId).entry().status();
      List<Future<JournalEntryStatus>> futures = pool.invokeAll(List.of(post, post, post, post));
      for (Future<JournalEntryStatus> future : futures) {
        assertThat(future.get(10, TimeUnit.SECONDS)).isEqualTo(JournalEntryStatus.POSTED);
      }
    } finally {
      pool.shutdownNow();
    }
    assertThat(journalEntryService.getEntry(admin, org1, entryId).entry().status()).isEqualTo(JournalEntryStatus.POSTED);
  }

  @Test
  void idempotentCreateReturnsSameEntry() {
    String key = "idem-" + UUID.randomUUID();
    var first =
        journalEntryService.createDraft(
            admin, org1, LocalDate.now(), "Idem", null, balancedLines("12.00"), key);
    var second =
        journalEntryService.createDraft(
            admin, org1, LocalDate.now(), "Idem", null, balancedLines("12.00"), key);
    assertThat(second.entry().id()).isEqualTo(first.entry().id());
  }

  @Test
  void archivedAccountRejectedOnDraft() {
    chartOfAccountsService.updateAccount(admin, org1, cash, "Cash", GlAccountStatus.ARCHIVED);
    assertThatThrownBy(
            () ->
                journalEntryService.createDraft(
                    admin, org1, LocalDate.now(), "Archive", null, balancedLines("5.00"), null))
        .isInstanceOf(LedgerValidationException.class);
  }

  @Test
  void reversalSwapsAmountsAndLinksOriginal() {
    var posted =
        journalEntryService.postDraft(
            admin,
            org1,
            journalEntryService
                .createDraft(admin, org1, LocalDate.now(), "Orig", null, balancedLines("40.00"), null)
                .entry()
                .id());
    var reversal =
        journalEntryService.reversePosted(admin, org1, posted.entry().id(), "Reverse orig", "REV-1", "Correction", null);
    assertThat(reversal.entry().reversesEntryId()).isEqualTo(posted.entry().id());
    assertThat(reversal.lines().get(0).debitAmount()).isEqualByComparingTo(new BigDecimal("0.00"));
    assertThat(reversal.lines().get(0).creditAmount()).isEqualByComparingTo(new BigDecimal("40.00"));
    assertThat(
            journalEntryService.getEntry(admin, org1, posted.entry().id()).entry().reversedByEntryId())
        .isEqualTo(reversal.entry().id());
  }

  @Test
  void duplicateReversalRejected() {
    var posted =
        journalEntryService.postDraft(
            admin,
            org1,
            journalEntryService
                .createDraft(admin, org1, LocalDate.now(), "Once", null, balancedLines("20.00"), null)
                .entry()
                .id());
    journalEntryService.reversePosted(admin, org1, posted.entry().id(), "Rev", null, "Correction", null);
    assertThatThrownBy(
            () -> journalEntryService.reversePosted(admin, org1, posted.entry().id(), "Rev2", null, "Again", null))
        .isInstanceOf(LedgerValidationException.class);
  }

  @Test
  void accountLedgerRunningBalance() {
    journalEntryService.postDraft(
        admin,
        org1,
        journalEntryService
            .createDraft(admin, org1, LocalDate.of(2026, 1, 1), "A", null, balancedLines("10.00"), null)
            .entry()
            .id());
    journalEntryService.postDraft(
        admin,
        org1,
        journalEntryService
            .createDraft(admin, org1, LocalDate.of(2026, 1, 2), "B", null, balancedLines("5.00"), null)
            .entry()
            .id());
    var ledger =
        journalEntryService.accountLedger(
            admin, org1, cash, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), 0, 50);
    assertThat(ledger.lines()).hasSize(2);
    assertThat(ledger.lines().get(1).runningBalance()).isEqualByComparingTo(new BigDecimal("15.00"));
  }

  @Test
  void auditRecordedOnPost() {
    var draft =
        journalEntryService.createDraft(
            admin, org1, LocalDate.now(), "Audit", null, balancedLines("1.00"), null);
    journalEntryService.postDraft(admin, org1, draft.entry().id());
    Integer count =
        jdbc.sql(
                """
                SELECT COUNT(*) FROM app.audit_event
                WHERE action = 'JOURNAL_POSTED' AND target_id = :targetId
                """)
            .param("targetId", draft.entry().id().toString())
            .query(Integer.class)
            .single();
    assertThat(count).isEqualTo(1);
  }

  private List<JournalEntryService.LineInput> balancedLines(String amount) {
    BigDecimal value = new BigDecimal(amount);
    return List.of(
        new JournalEntryService.LineInput(cash, value, null),
        new JournalEntryService.LineInput(equity, null, value));
  }
}