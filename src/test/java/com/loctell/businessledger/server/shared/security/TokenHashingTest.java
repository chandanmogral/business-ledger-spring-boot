package com.loctell.businessledger.server.shared.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TokenHashingTest {

    @Test
    void hashesAndComparesConstantTime() {
        String raw = TokenHashing.newOpaqueToken();
        byte[] hash = TokenHashing.hashToken(raw);
        assertThat(TokenHashing.constantTimeEquals(hash, TokenHashing.hashToken(raw))).isTrue();
        assertThat(TokenHashing.constantTimeEquals(hash, TokenHashing.hashToken(TokenHashing.newOpaqueToken())))
                .isFalse();
    }
}