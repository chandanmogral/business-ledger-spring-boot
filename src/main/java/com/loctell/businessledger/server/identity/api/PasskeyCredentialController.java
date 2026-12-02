package com.loctell.businessledger.server.identity.api;

import com.loctell.businessledger.server.identity.domain.PasskeyCredential;
import com.loctell.businessledger.server.identity.persistence.PasskeyCredentialRepository;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth/passkeys")
public class PasskeyCredentialController {

    private final PasskeyCredentialRepository passkeyCredentialRepository;
    private final CurrentUserProvider currentUserProvider;
    private final WebAuthnPasskeyService webAuthnPasskeyService;

    public PasskeyCredentialController(
            PasskeyCredentialRepository passkeyCredentialRepository,
            CurrentUserProvider currentUserProvider,
            WebAuthnPasskeyService webAuthnPasskeyService) {
        this.passkeyCredentialRepository = passkeyCredentialRepository;
        this.currentUserProvider = currentUserProvider;
        this.webAuthnPasskeyService = webAuthnPasskeyService;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<PasskeySummary> list() {
        UUID userId = currentUserProvider.requireUserId();
        return passkeyCredentialRepository.findActiveByUserId(userId).stream()
                .map(c -> new PasskeySummary(c.id(), c.label(), c.createdAt(), c.lastUsedAt()))
                .toList();
    }

    @PatchMapping(path = "/{passkeyId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public PasskeySummary rename(@PathVariable UUID passkeyId, @Valid @RequestBody RenameRequest body) {
        UUID userId = currentUserProvider.requireUserId();
        passkeyCredentialRepository.updateLabel(passkeyId, userId, body.label());
        PasskeyCredential updated = passkeyCredentialRepository.findActiveByUserId(userId).stream()
                .filter(c -> c.id().equals(passkeyId))
                .findFirst()
                .orElseThrow(() -> new WebAuthnPasskeyService.WebAuthnException("Passkey not found"));
        return new PasskeySummary(updated.id(), updated.label(), updated.createdAt(), updated.lastUsedAt());
    }

    @DeleteMapping(path = "/{passkeyId}")
    public void revoke(@PathVariable UUID passkeyId, @Valid @RequestBody RecentAuthRequest body) {
        UUID userId = currentUserProvider.requireUserId();
        webAuthnPasskeyService.revokePasskeyForUser(userId, passkeyId, body.challengeId(), body.assertion());
    }

    public record PasskeySummary(UUID id, String label, java.time.Instant createdAt, java.time.Instant lastUsedAt) {}

    public record RenameRequest(@NotBlank String label) {}

    public record RecentAuthRequest(
            @NotNull UUID challengeId, @NotNull WebAuthnPasskeyService.AuthenticationVerifyRequest assertion) {}
}