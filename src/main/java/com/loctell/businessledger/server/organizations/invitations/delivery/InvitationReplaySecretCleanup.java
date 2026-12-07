package com.loctell.businessledger.server.organizations.invitations.delivery;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Commits replay-secret removal even when the caller later rolls back with a conflict. */
@Component
public class InvitationReplaySecretCleanup {

    private final InvitationIdempotencyReplayRepository replayRepository;

    public InvitationReplaySecretCleanup(InvitationIdempotencyReplayRepository replayRepository) {
        this.replayRepository = replayRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void delete(UUID invitationId) {
        replayRepository.deleteByInvitationId(invitationId);
    }
}
