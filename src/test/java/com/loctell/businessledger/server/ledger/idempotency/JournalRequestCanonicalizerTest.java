package com.loctell.businessledger.server.ledger.idempotency;

import com.loctell.businessledger.server.ledger.JournalEntryService.LineInput;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class JournalRequestCanonicalizerTest {

    @Test
    void draftDigestPreservesLineOrder() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        LocalDate date = LocalDate.of(2025, 1, 15);
        List<LineInput> first = List.of(
                new LineInput(a, new BigDecimal("10.00"), BigDecimal.ZERO),
                new LineInput(b, BigDecimal.ZERO, new BigDecimal("10.00")));
        List<LineInput> swapped = List.of(
                new LineInput(b, BigDecimal.ZERO, new BigDecimal("10.00")),
                new LineInput(a, new BigDecimal("10.00"), BigDecimal.ZERO));
        byte[] d1 = JournalRequestCanonicalizer.createDraftDigest(date, "d", "r", first);
        byte[] d2 = JournalRequestCanonicalizer.createDraftDigest(date, "d", "r", swapped);
        assertThat(Arrays.equals(d1, d2)).isFalse();
    }

    @Test
    void draftDigestDistinguishesDelimiterInDescription() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        LocalDate date = LocalDate.of(2025, 2, 1);
        List<LineInput> lines =
                List.of(
                        new LineInput(a, new BigDecimal("1.00"), BigDecimal.ZERO),
                        new LineInput(b, BigDecimal.ZERO, new BigDecimal("1.00")));
        byte[] plain =
                JournalRequestCanonicalizer.createDraftDigest(date, "a|b", "ref", lines);
        byte[] nested =
                JournalRequestCanonicalizer.createDraftDigest(date, "a", "b|ref", lines);
        assertThat(Arrays.equals(plain, nested)).isFalse();
    }
}