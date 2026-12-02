package com.loctell.businessledger.server.ledger;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.JournalEntryStatus;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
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
class JournalIdempotencyIntegrationTest extends PostgresIntegrationSupport {

  @Autowired JournalEntryService journalEntryService;
  @Autowired ChartOfAccountsService chartOfAccountsService;
  @Autowired AppUserRepository appUserRepository;
  @Autowired OrganizationRepository organizationRepository;
  @Autowired OrganizationMembershipRepository membershipRepository;
  @Autowired JdbcClient jdbc;

  UUID orgId;
  UUID admin;
  UUID cash;
  UUID equity;

  @BeforeEach
  void seed() {
    String run = UUID.randomUUID().toString().substring(0, 8);
    admin = appUserRepository.insert("idem-" + run + "@example.com", "Admin", UserStatus.ACTIVE).id();
    orgId = organizationRepository.insert("Idem " + run, "idem-" + run, OrganizationStatus.ACTIVE);
    membershipRepository.insert(orgId, admin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
    cash =
        chartOfAccountsService
            .createAccount(admin, orgId, "1000", "Cash", GlAccountType.ASSET, NormalBalance.DEBIT, null)
            .id();
    equity =
        chartOfAccountsService
            .createAccount(admin, orgId, "3000", "Equity", GlAccountType.EQUITY, NormalBalance.CREDIT, null)
            .id();
  }

  @Test
  void identicalCreateRetryReturnsSameDraft() {
    String key = "create-" + UUID.randomUUID();
    var first = create(key, "50.00");
    var second = create(key, "50.00");
    assertThat(second.entry().id()).isEqualTo(first.entry().id());
    assertThat(countEntries()).isEqualTo(1);
  }

  @Test
  void reorderedLinesAreDifferentIdempotencyBody() {
    String key = "order-" + UUID.randomUUID();
    BigDecimal value = new BigDecimal("12.34");
    createWithLineOrder(key, true, value);
    assertThatThrownBy(() -> createWithLineOrder(key, false, value))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(countEntries()).isEqualTo(1);
  }

  @Test
  void createKeyWithDifferentBodyConflicts() {
    String key = "conflict-" + UUID.randomUUID();
    create(key, "10.00");
    assertThatThrownBy(() -> create(key, "11.00")).isInstanceOf(IdempotencyConflictException.class);
    assertThat(countEntries()).isEqualTo(1);
  }

  @Test
  void createKeyCannotBeReusedForReversal() {
    String key = "cross-op-" + UUID.randomUUID();
    var draft = create(key, "25.00");
    var posted = journalEntryService.postDraft(admin, orgId, draft.entry().id());
    assertThatThrownBy(
            () ->
                journalEntryService.reversePosted(
                    admin, orgId, posted.entry().id(), "Rev", null, "Because", key))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(
            journalEntryService.getEntry(admin, orgId, draft.entry().id()).entry().reversedByEntryId())
        .isNull();
  }

  @Test
  void identicalReversalRetryReturnsSameReversal() {
    String key = "rev-" + UUID.randomUUID();
    var posted =
        journalEntryService.postDraft(
            admin, orgId, create(null, "30.00").entry().id());
    var first =
        journalEntryService.reversePosted(admin, orgId, posted.entry().id(), "R", null, "Mistake", key);
    var second =
        journalEntryService.reversePosted(admin, orgId, posted.entry().id(), "R", null, "Mistake", key);
    assertThat(second.entry().id()).isEqualTo(first.entry().id());
    assertThat(countEntries()).isEqualTo(2);
  }

  @Test
  void concurrentIdenticalCreateProducesOneEntry() throws Exception {
    String key = "concurrent-" + UUID.randomUUID();
    var pool = Executors.newFixedThreadPool(4);
    try {
      Callable<UUID> task =
          () ->
              create(key, "15.00")
                  .entry()
                  .id();
      List<Future<UUID>> futures = pool.invokeAll(List.of(task, task, task, task));
      UUID winner = futures.get(0).get(10, TimeUnit.SECONDS);
      for (Future<UUID> future : futures) {
        assertThat(future.get(10, TimeUnit.SECONDS)).isEqualTo(winner);
      }
      assertThat(countEntries()).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void conflictDoesNotCreateAuditEvent() {
    String key = "audit-" + UUID.randomUUID();
    create(key, "3.00");
    assertThatThrownBy(() -> create(key, "4.00")).isInstanceOf(IdempotencyConflictException.class);
    Integer audits =
        jdbc.sql("SELECT COUNT(*) FROM app.audit_event WHERE organization_id = :org AND action = 'JOURNAL_DRAFT_CREATED'")
            .param("org", orgId)
            .query(Integer.class)
            .single();
    assertThat(audits).isEqualTo(1);
  }

  private JournalEntryService.EntryWithLines createWithLineOrder(
      String key, boolean cashFirst, BigDecimal value) {
    var lines =
        cashFirst
            ? List.of(
                new JournalEntryService.LineInput(cash, value, null),
                new JournalEntryService.LineInput(equity, null, value))
            : List.of(
                new JournalEntryService.LineInput(equity, null, value),
                new JournalEntryService.LineInput(cash, value, null));
    return journalEntryService.createDraft(admin, orgId, LocalDate.now(), "Draft", null, lines, key);
  }

  private JournalEntryService.EntryWithLines create(String key, String amount) {
    BigDecimal value = new BigDecimal(amount);
    return journalEntryService.createDraft(
        admin,
        orgId,
        LocalDate.now(),
        "Draft",
        null,
        List.of(
            new JournalEntryService.LineInput(cash, value, null),
            new JournalEntryService.LineInput(equity, null, value)),
        key);
  }

  private int countEntries() {
    Integer count =
        jdbc.sql("SELECT COUNT(*) FROM app.journal_entry WHERE organization_id = :org")
            .param("org", orgId)
            .query(Integer.class)
            .single();
    return count == null ? 0 : count;
  }
}