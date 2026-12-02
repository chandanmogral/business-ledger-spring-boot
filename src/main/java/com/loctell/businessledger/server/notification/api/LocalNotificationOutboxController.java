package com.loctell.businessledger.server.notification.api;

import com.loctell.businessledger.server.notification.persistence.NotificationOutboxRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@Profile("local")
@RequestMapping("/api/v1/dev/notification-outbox")
public class LocalNotificationOutboxController {

    private final NotificationOutboxRepository outboxRepository;

    public LocalNotificationOutboxController(NotificationOutboxRepository outboxRepository) {
        this.outboxRepository = outboxRepository;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<OutboxView> recent() {
        return outboxRepository.listRecent(20).stream()
                .map(row -> new OutboxView(
                        row.id(),
                        row.messageType(),
                        row.status(),
                        row.attemptCount(),
                        row.createdAt(),
                        row.processedAt(),
                        redactedPayload(row.payloadJson())))
                .toList();
    }

    private static String redactedPayload(String payloadJson) {
        if (payloadJson == null) {
            return "{}";
        }
        return payloadJson
                .replaceAll("(?i)token", "redacted")
                .replaceAll("(?i)\\\\?t=", "redacted=");
    }

    public record OutboxView(
            java.util.UUID id,
            String messageType,
            String status,
            int attemptCount,
            java.time.Instant createdAt,
            java.time.Instant processedAt,
            String payloadSummary) {}
}