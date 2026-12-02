package com.loctell.businessledger.server.identity.webauthn;

import com.loctell.businessledger.server.identity.domain.CeremonyType;
import com.loctell.businessledger.server.identity.persistence.WebAuthnChallengeRepository;
import com.loctell.businessledger.server.identity.persistence.WebAuthnChallengeRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class WebAuthnChallengeConsumptionService {

    private final WebAuthnChallengeRepository challengeRepository;

    public WebAuthnChallengeConsumptionService(WebAuthnChallengeRepository challengeRepository) {
        this.challengeRepository = challengeRepository;
    }

  /**
     * Commits challenge consumption even if later verification throws.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public WebAuthnChallengeRow consumeCommitted(UUID challengeId, CeremonyType ceremonyType) {
        return challengeRepository
                .consumeAtomic(challengeId, ceremonyType)
                .orElseThrow(() -> new WebAuthnPasskeyService.WebAuthnException("Authentication failed"));
    }
}