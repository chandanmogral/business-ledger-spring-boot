package com.loctell.businessledger.server.identity.session;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Commits security revocations in an independent transaction so failures afterward cannot roll them back.
 */
@Service
public class RefreshSessionMaintenanceService {

    private final RefreshSessionRepository refreshSessionRepository;

    public RefreshSessionMaintenanceService(RefreshSessionRepository refreshSessionRepository) {
        this.refreshSessionRepository = refreshSessionRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeFamilyCommitted(UUID familyId) {
        refreshSessionRepository.revokeFamily(familyId, Instant.now());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeAllSessionsForUserCommitted(UUID userId) {
        refreshSessionRepository.revokeAllForUser(userId, Instant.now());
    }
}