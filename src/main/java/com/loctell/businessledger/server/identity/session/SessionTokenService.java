package com.loctell.businessledger.server.identity.session;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.shared.config.SecurityProperties;
import com.loctell.businessledger.server.shared.security.TokenHashing;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.UUID;

@Service
public class SessionTokenService {

    private final RefreshSessionRepository refreshSessionRepository;
    private final RefreshSessionMaintenanceService refreshSessionMaintenanceService;
    private final JwtTokenService jwtTokenService;
    private final AppUserRepository appUserRepository;
    private final SecurityProperties securityProperties;
    private final TransactionTemplate rotationTransaction;

    public SessionTokenService(
            RefreshSessionRepository refreshSessionRepository,
            RefreshSessionMaintenanceService refreshSessionMaintenanceService,
            JwtTokenService jwtTokenService,
            AppUserRepository appUserRepository,
            SecurityProperties securityProperties,
            PlatformTransactionManager transactionManager) {
        this.refreshSessionRepository = refreshSessionRepository;
        this.refreshSessionMaintenanceService = refreshSessionMaintenanceService;
        this.jwtTokenService = jwtTokenService;
        this.appUserRepository = appUserRepository;
        this.securityProperties = securityProperties;
        this.rotationTransaction = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public SessionTokens issueForUser(UUID userId) {
        var user = appUserRepository
                .findById(userId)
                .orElseThrow(() -> new SessionException("Authentication failed"));
        if (user.status() != UserStatus.ACTIVE) {
            throw new SessionException("Authentication failed");
        }
        JwtTokenService.AccessTokenIssueResult access = jwtTokenService.issueAccessToken(userId);
        String refreshRaw = TokenHashing.newOpaqueToken();
        UUID familyId = UUID.randomUUID();
        Instant now = Instant.now();
        Instant familyAbsolute = now.plus(securityProperties.refreshFamilyAbsoluteTtl());
        Instant refreshExp = minInstant(now.plus(securityProperties.refreshTokenTtl()), familyAbsolute);
        refreshSessionRepository.insert(
                userId, TokenHashing.hashToken(refreshRaw), familyId, refreshExp, familyAbsolute);
        return new SessionTokens(access.token(), access.expiresAt(), refreshRaw, refreshExp, familyId);
    }

    public SessionTokens rotateRefreshToken(String rawRefreshToken) {
        byte[] hash = TokenHashing.hashToken(rawRefreshToken);
        RotationLockResult lockResult =
                rotationTransaction.execute(status -> evaluateRefreshTokenUnderRowLock(hash));
        if (lockResult == null || lockResult.kind() == RotationLockResult.Kind.UNKNOWN_TOKEN) {
            throw new SessionException("Authentication failed");
        }
        if (lockResult.kind() == RotationLockResult.Kind.REUSE_DETECTED) {
            refreshSessionMaintenanceService.revokeFamilyCommitted(lockResult.tokenFamilyId());
            throw new SessionException("Authentication failed");
        }
        if (lockResult.kind() == RotationLockResult.Kind.INACTIVE_USER) {
            refreshSessionMaintenanceService.revokeAllSessionsForUserCommitted(lockResult.userId());
            throw new SessionException("Authentication failed");
        }
        if (lockResult.kind() == RotationLockResult.Kind.INACTIVE_SESSION) {
            throw new SessionException("Authentication failed");
        }
        return lockResult.sessionTokens();
    }

    /**
     * Runs inside one transaction that ends before family/user revocations, so {@code FOR UPDATE} is
     * released before {@link RefreshSessionMaintenanceService} updates the same rows.
     */
    private RotationLockResult evaluateRefreshTokenUnderRowLock(byte[] hash) {
        var session = refreshSessionRepository.findByTokenHashForUpdate(hash).orElse(null);
        if (session == null) {
            return RotationLockResult.unknownToken();
        }
        if (session.rotatedAt() != null || session.revokedAt() != null) {
            return RotationLockResult.reuseDetected(session.tokenFamilyId());
        }
        if (!session.isActive()) {
            return RotationLockResult.inactiveSession();
        }
        var user = appUserRepository.findById(session.userId()).orElse(null);
        if (user == null || user.status() != UserStatus.ACTIVE) {
            return RotationLockResult.inactiveUser(session.userId());
        }
        String nextRefreshRaw = TokenHashing.newOpaqueToken();
        Instant now = Instant.now();
        if (!session.familyAbsoluteExpiresAt().isAfter(now)) {
            return RotationLockResult.inactiveSession();
        }
        Instant refreshExp = minInstant(now.plus(securityProperties.refreshTokenTtl()), session.familyAbsoluteExpiresAt());
        Instant rotatedAt = now;
        RefreshSessionRow next = refreshSessionRepository.insert(
                session.userId(),
                TokenHashing.hashToken(nextRefreshRaw),
                session.tokenFamilyId(),
                refreshExp,
                session.familyAbsoluteExpiresAt());
        int rotated = refreshSessionRepository.markRotatedIfActive(session.id(), next.id(), rotatedAt);
        if (rotated != 1) {
            return RotationLockResult.unknownToken();
        }
        JwtTokenService.AccessTokenIssueResult access = jwtTokenService.issueAccessToken(session.userId());
        return RotationLockResult.rotated(new SessionTokens(
                access.token(), access.expiresAt(), nextRefreshRaw, refreshExp, session.tokenFamilyId()));
    }

    record RotationLockResult(Kind kind, UUID tokenFamilyId, UUID userId, SessionTokens sessionTokens) {
        enum Kind {
            ROTATED,
            REUSE_DETECTED,
            INACTIVE_USER,
            INACTIVE_SESSION,
            UNKNOWN_TOKEN
        }

        static RotationLockResult rotated(SessionTokens tokens) {
            return new RotationLockResult(Kind.ROTATED, null, null, tokens);
        }

        static RotationLockResult reuseDetected(UUID familyId) {
            return new RotationLockResult(Kind.REUSE_DETECTED, familyId, null, null);
        }

        static RotationLockResult inactiveUser(UUID userId) {
            return new RotationLockResult(Kind.INACTIVE_USER, null, userId, null);
        }

        static RotationLockResult inactiveSession() {
            return new RotationLockResult(Kind.INACTIVE_SESSION, null, null, null);
        }

        static RotationLockResult unknownToken() {
            return new RotationLockResult(Kind.UNKNOWN_TOKEN, null, null, null);
        }
    }

    @Transactional
    public void revokeCurrentRefreshToken(String rawRefreshToken) {
        byte[] hash = TokenHashing.hashToken(rawRefreshToken);
        refreshSessionRepository.findActiveByTokenHash(hash).ifPresent(s -> refreshSessionRepository.revoke(s.id(), Instant.now()));
    }

    public void revokeAllSessionsForUser(UUID userId) {
        refreshSessionMaintenanceService.revokeAllSessionsForUserCommitted(userId);
    }

    public record SessionTokens(
            String accessToken,
            Instant accessExpiresAt,
            String refreshToken,
            Instant refreshExpiresAt,
            UUID refreshTokenFamilyId) {}

    public static class SessionException extends RuntimeException {
        public SessionException(String message) {
            super(message);
        }
    }

    private static Instant minInstant(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }
}