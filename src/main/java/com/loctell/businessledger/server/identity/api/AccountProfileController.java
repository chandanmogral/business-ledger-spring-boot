package com.loctell.businessledger.server.identity.api;

import com.loctell.businessledger.server.identity.account.AccountProfileService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The caller's own account details. Every signed-in user, tenant or platform, manages only their own. */
@RestController
@RequestMapping("/api/v1/me/profile")
public class AccountProfileController {

    private final AccountProfileService accountProfileService;
    private final CurrentUserProvider currentUserProvider;

    public AccountProfileController(AccountProfileService accountProfileService, CurrentUserProvider currentUserProvider) {
        this.accountProfileService = accountProfileService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public AccountProfileService.AccountView get() {
        return accountProfileService.get(currentUserProvider.requireUserId());
    }

    /** Name, phones and postal address. Email and username are not accepted here. */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public AccountProfileService.AccountView update(@RequestBody AccountProfileService.ProfileCommand body) {
        return accountProfileService.update(currentUserProvider.requireUserId(), body);
    }
}
