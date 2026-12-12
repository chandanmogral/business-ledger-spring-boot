package com.loctell.businessledger.server.notification.push;

import com.loctell.businessledger.server.notification.persistence.DevicePushTokenRepository;
import com.loctell.businessledger.server.notification.persistence.NotificationOutboxRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Queues a push for notifications just written, in the same transaction, through the notification outbox. Nothing is
 * queued while push is off or when no recipient has a registered device.
 */
@Component
public class PushQueue {

    public static final String MESSAGE_TYPE = "PUSH_NOTIFICATION";

    private final PushDeliveryGateway gateway;
    private final DevicePushTokenRepository deviceRepository;
    private final NotificationOutboxRepository outboxRepository;
    private final ApplicationEventPublisher events;

    public PushQueue(
            PushDeliveryGateway gateway,
            DevicePushTokenRepository deviceRepository,
            NotificationOutboxRepository outboxRepository,
            ApplicationEventPublisher events) {
        this.gateway = gateway;
        this.deviceRepository = deviceRepository;
        this.outboxRepository = outboxRepository;
        this.events = events;
    }

    /** @return whether a push was queued */
    public boolean enqueue(List<UUID> notificationIds, Collection<UUID> recipients) {
        if (notificationIds.isEmpty() || !gateway.isConfigured() || !deviceRepository.anyPushable(recipients)) {
            return false;
        }
        String ids = notificationIds.stream().map(UUID::toString).collect(Collectors.joining(","));
        outboxRepository.insert(MESSAGE_TYPE, Map.of("notificationIds", ids), "push:" + notificationIds.get(0));
        events.publishEvent(new PushQueuedEvent());
        return true;
    }

    /** Published inside the writing transaction; the worker sends once it commits. */
    public record PushQueuedEvent() {}
}
