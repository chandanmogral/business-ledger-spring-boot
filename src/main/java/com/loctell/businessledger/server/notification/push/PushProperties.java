package com.loctell.businessledger.server.notification.push;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Server-level push settings (ADR-0005, phase 3). Push stays off until {@code enabled} is true and a Firebase service
 * account is configured; the in-app inbox works either way.
 *
 * @param enabled                 send pushes through Firebase Cloud Messaging
 * @param firebaseProjectId       the Firebase project; empty uses the service account's {@code project_id}
 * @param credentialsFile         path to the Firebase service account JSON key (keep it out of the repository)
 * @param autoDispatchAfterCommit send right after the action commits, instead of waiting for the next poll
 * @param pollIntervalMs          how often the worker picks up pushes waiting to be sent or retried
 * @param maxAttempts             attempts before a push is given up
 * @param maxAgeMinutes           a push older than this is given up instead of sent late
 */
@ConfigurationProperties(prefix = "business-ledger.notifications.push")
public record PushProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String firebaseProjectId,
        @DefaultValue("") String credentialsFile,
        @DefaultValue("true") boolean autoDispatchAfterCommit,
        @DefaultValue("5000") long pollIntervalMs,
        @DefaultValue("5") int maxAttempts,
        @DefaultValue("60") long maxAgeMinutes) {}
