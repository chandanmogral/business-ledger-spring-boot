package com.loctell.businessledger.server.identity.session;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.shared.security.TokenHashing;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.ArrayList;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class RefreshSessionRotationIntegrationTest extends PostgresIntegrationSupport {

    @Autowired
    SessionTokenService sessionTokenService;

    @Autowired
    RefreshSessionRepository refreshSessionRepository;

    @Autowired
    AppUserRepository appUserRepository;

    @Test
    void refreshReuseCompletesWithinBoundedTimeAndRevokesFamily() {
        var user = appUserRepository.insert("reuse-time@example.com", "Reuse", UserStatus.ACTIVE);
        SessionTokenService.SessionTokens first = sessionTokenService.issueForUser(user.id());
        sessionTokenService.rotateRefreshToken(first.refreshToken());
        UUID familyId = refreshSessionRepository
                .findByTokenHash(TokenHashing.hashToken(first.refreshToken()))
                .orElseThrow()
                .tokenFamilyId();

        long startNanos = System.nanoTime();
        assertThatThrownBy(() -> sessionTokenService.rotateRefreshToken(first.refreshToken()))
                .isInstanceOf(SessionTokenService.SessionException.class);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);

        assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
        assertThat(refreshSessionRepository.isFamilyFullyRevoked(familyId)).isTrue();
    }

    @Test
    void refreshReuseRevokesFamilyAndCommits() {
        var user = appUserRepository.insert("rotate@example.com", "Rotate", UserStatus.ACTIVE);
        SessionTokenService.SessionTokens first = sessionTokenService.issueForUser(user.id());
        SessionTokenService.SessionTokens rotated = sessionTokenService.rotateRefreshToken(first.refreshToken());
        UUID familyId = refreshSessionRepository
                .findByTokenHash(TokenHashing.hashToken(first.refreshToken()))
                .orElseThrow()
                .tokenFamilyId();
        assertThatThrownBy(() -> sessionTokenService.rotateRefreshToken(first.refreshToken()))
                .isInstanceOf(SessionTokenService.SessionException.class);
        assertThat(refreshSessionRepository.isFamilyFullyRevoked(familyId)).isTrue();
        assertThatThrownBy(() -> sessionTokenService.rotateRefreshToken(rotated.refreshToken()))
                .isInstanceOf(SessionTokenService.SessionException.class);
    }

    @Test
    void concurrentRotationCannotBothSucceed() throws Exception {
        var user = appUserRepository.insert("concurrent@example.com", "Concurrent", UserStatus.ACTIVE);
        SessionTokenService.SessionTokens first = sessionTokenService.issueForUser(user.id());
        var pool = Executors.newFixedThreadPool(2);
        Callable<SessionTokenService.SessionTokens> task =
                () -> sessionTokenService.rotateRefreshToken(first.refreshToken());
        Future<SessionTokenService.SessionTokens> f1 = pool.submit(task);
        Future<SessionTokenService.SessionTokens> f2 = pool.submit(task);
        List<SessionTokenService.SessionTokens> successes = new ArrayList<>();
        List<Exception> failures = new ArrayList<>();
        for (Future<SessionTokenService.SessionTokens> future : List.of(f1, f2)) {
            try {
                successes.add(future.get());
            } catch (Exception e) {
                failures.add(e);
            }
        }
        pool.shutdownNow();
        assertThat(successes).hasSize(1);
        assertThat(failures).hasSize(1);
    }

    @Test
    void inactiveUserRefreshRevokesAllSessionsWithoutBlocking() throws Exception {
        var user = appUserRepository.insert("suspended@example.com", "Suspended", UserStatus.ACTIVE);
        SessionTokenService.SessionTokens tokens = sessionTokenService.issueForUser(user.id());
        assertThat(refreshSessionRepository.countActiveForUser(user.id())).isEqualTo(1);
        appUserRepository.updateStatus(user.id(), UserStatus.SUSPENDED);

        Callable<Void> refreshCall =
                () -> {
                    try {
                        sessionTokenService.rotateRefreshToken(tokens.refreshToken());
                    } catch (SessionTokenService.SessionException expected) {
                        // expected
                    }
                    return null;
                };
        var pool = Executors.newSingleThreadExecutor();
        Future<Void> future = pool.submit(refreshCall);
        future.get(5, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertThat(refreshSessionRepository.countActiveForUser(user.id())).isZero();
    }
}