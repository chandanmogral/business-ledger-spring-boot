package com.loctell.businessledger.server.identity.persistence;

import com.loctell.businessledger.server.identity.domain.CeremonyType;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class WebAuthnChallengeRepositoryIntegrationTest extends PostgresIntegrationSupport {

    @Autowired
    WebAuthnChallengeRepository challengeRepository;

    @Autowired
    AppUserRepository appUserRepository;

    @Test
    void challengeIsOneTimeAndCeremonySpecific() {
        byte[] challenge = new byte[] {1, 2, 3, 4, 5};
        var expired = challengeRepository.insert(
                challenge,
                CeremonyType.AUTHENTICATION,
                null,
                "business-ledger-test",
                "http://127.0.0.1:8080",
                Instant.now().minusSeconds(1));
        assertThat(challengeRepository.consumeAtomic(expired.id(), CeremonyType.AUTHENTICATION)).isEmpty();

        var regUser = appUserRepository.insert("reg-challenge@test.example", "Reg", UserStatus.ACTIVE);
        byte[] freshBytes = new byte[] {9, 8, 7, 6, 5};
        var fresh = challengeRepository.insert(
                freshBytes,
                CeremonyType.REGISTRATION,
                regUser.id(),
                "business-ledger-test",
                "http://127.0.0.1:8080",
                Instant.now().plusSeconds(300));
        assertThat(challengeRepository.consumeAtomic(fresh.id(), CeremonyType.AUTHENTICATION)).isEmpty();
        assertThat(challengeRepository.consumeAtomic(fresh.id(), CeremonyType.REGISTRATION)).isPresent();
        assertThat(challengeRepository.consumeAtomic(fresh.id(), CeremonyType.REGISTRATION)).isEmpty();
    }

    @Test
    void concurrentConsumersYieldSingleWinner() throws Exception {
        var row = challengeRepository.insert(
                new byte[] {4, 4, 4, 4},
                CeremonyType.AUTHENTICATION,
                null,
                "business-ledger-test",
                "http://127.0.0.1:8080",
                Instant.now().plusSeconds(300));
        var pool = Executors.newFixedThreadPool(8);
        var latch = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        for (int i = 0; i < 8; i++) {
            pool.submit(() -> {
                try {
                    latch.await();
                    if (challengeRepository.consumeAtomic(row.id(), CeremonyType.AUTHENTICATION).isPresent()) {
                        successes.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        latch.countDown();
        pool.shutdown();
        while (!pool.isTerminated()) {
            Thread.sleep(20);
        }
        assertThat(successes.get()).isEqualTo(1);
    }
}