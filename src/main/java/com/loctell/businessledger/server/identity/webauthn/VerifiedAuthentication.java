package com.loctell.businessledger.server.identity.webauthn;

import java.util.UUID;

public record VerifiedAuthentication(UUID userId, UUID passkeyDbId) {}