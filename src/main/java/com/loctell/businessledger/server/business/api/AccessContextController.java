package com.loctell.businessledger.server.business.api;

import com.loctell.businessledger.server.business.AccessContextService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class AccessContextController {

    private final CurrentUserProvider currentUserProvider;
    private final AccessContextService accessContextService;

    public AccessContextController(CurrentUserProvider currentUserProvider, AccessContextService accessContextService) {
        this.currentUserProvider = currentUserProvider;
        this.accessContextService = accessContextService;
    }

    @GetMapping(path = "/access-context", produces = MediaType.APPLICATION_JSON_VALUE)
    public AccessContextService.AccessContextResponse accessContext() {
        UUID userId = currentUserProvider.requireUserId();
        return accessContextService.buildForUser(userId);
    }
}