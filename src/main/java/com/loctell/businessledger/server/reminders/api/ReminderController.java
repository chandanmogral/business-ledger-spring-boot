package com.loctell.businessledger.server.reminders.api;

import com.loctell.businessledger.server.reminders.ReminderService;
import com.loctell.businessledger.server.reminders.ReminderService.CreateReminder;
import com.loctell.businessledger.server.reminders.ReminderService.ReminderList;
import com.loctell.businessledger.server.reminders.ReminderService.ReminderView;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Admin reminders. Organization admins only. */
@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/reminders")
public class ReminderController {

    private final ReminderService reminderService;
    private final CurrentUserProvider currentUserProvider;

    public ReminderController(ReminderService reminderService, CurrentUserProvider currentUserProvider) {
        this.reminderService = reminderService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ReminderList list(@PathVariable UUID organizationId) {
        return reminderService.list(currentUserProvider.requireUserId(), organizationId);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ReminderView create(@PathVariable UUID organizationId, @RequestBody CreateReminder body) {
        return reminderService.create(currentUserProvider.requireUserId(), organizationId, body);
    }

    @PostMapping(path = "/{reminderId}/pause", produces = MediaType.APPLICATION_JSON_VALUE)
    public ReminderView pause(@PathVariable UUID organizationId, @PathVariable UUID reminderId) {
        return reminderService.pause(currentUserProvider.requireUserId(), organizationId, reminderId);
    }

    @PostMapping(path = "/{reminderId}/resume", produces = MediaType.APPLICATION_JSON_VALUE)
    public ReminderView resume(@PathVariable UUID organizationId, @PathVariable UUID reminderId) {
        return reminderService.resume(currentUserProvider.requireUserId(), organizationId, reminderId);
    }

    @DeleteMapping(path = "/{reminderId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID organizationId, @PathVariable UUID reminderId) {
        reminderService.delete(currentUserProvider.requireUserId(), organizationId, reminderId);
    }
}
