package com.loctell.businessledger.server.notification.push;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.notification.persistence.DevicePushTokenRepository;
import com.loctell.businessledger.server.notification.persistence.NotificationOutboxRepository;
import com.loctell.businessledger.server.notification.persistence.NotificationOutboxRepository.OutboxRow;
import com.loctell.businessledger.server.notification.push.PushDeliveryRepository.PushTarget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Sends queued pushes (ADR-0005, phase 3). Each claim, and each result, is its own short transaction; Firebase is
 * called outside any transaction. A push that hits a passing failure is retried with growing delays; one that is too
 * old, or has used up its attempts, is given up: the notification is still in the inbox.
 */
@Component
public class PushOutboxProcessor {

    static final long PROCESSING_LEASE_SECONDS = 120;
    static final long FIRST_RETRY_SECONDS = 30;
    static final long MAX_RETRY_SECONDS = 600;

    private static final Logger log = LoggerFactory.getLogger(PushOutboxProcessor.class);

    private final NotificationOutboxRepository outboxRepository;
    private final PushDeliveryRepository deliveryRepository;
    private final DevicePushTokenRepository deviceRepository;
    private final PushDeliveryGateway gateway;
    private final PushProperties properties;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;

    public PushOutboxProcessor(
            NotificationOutboxRepository outboxRepository,
            PushDeliveryRepository deliveryRepository,
            DevicePushTokenRepository deviceRepository,
            PushDeliveryGateway gateway,
            PushProperties properties,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.outboxRepository = outboxRepository;
        this.deliveryRepository = deliveryRepository;
        this.deviceRepository = deviceRepository;
        this.gateway = gateway;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** Sends up to {@code max} queued pushes that are due. @return how many were handled */
    public int processPending(int max) {
        if (!gateway.isConfigured()) {
            return 0;
        }
        tx.executeWithoutResult(status -> outboxRepository.recoverStaleProcessing(PROCESSING_LEASE_SECONDS));
        int handled = 0;
        while (handled < max && processOne()) {
            handled++;
        }
        return handled;
    }

    /** @return false when nothing was due */
    boolean processOne() {
        OutboxRow row = tx.execute(status -> outboxRepository.claimNextPending(PushQueue.MESSAGE_TYPE).orElse(null));
        if (row == null) {
            return false;
        }
        if (row.createdAt().isBefore(Instant.now().minus(Duration.ofMinutes(properties.maxAgeMinutes())))) {
            tx.executeWithoutResult(status -> outboxRepository.markCancelled(row.id(), "push too old to send"));
            return true;
        }
        if (row.attemptCount() > properties.maxAttempts()) {
            tx.executeWithoutResult(status -> outboxRepository.markCancelled(row.id(), "push attempts used up"));
            return true;
        }
        List<UUID> ids;
        try {
            ids = notificationIds(row.payloadJson());
        } catch (RuntimeException e) {
            tx.executeWithoutResult(status -> outboxRepository.markCancelled(row.id(), "unreadable push message"));
            return true;
        }

        boolean retry = false;
        for (PushTarget target : deliveryRepository.listTargets(ids)) {
            PushResult result = gateway.send(message(target));
            switch (result) {
                case DELIVERED, REJECTED -> tx.executeWithoutResult(
                        status -> deliveryRepository.record(target.notificationId(), target.deviceId(), result));
                case INVALID_TOKEN -> tx.executeWithoutResult(status -> {
                    deliveryRepository.record(target.notificationId(), target.deviceId(), result);
                    deviceRepository.revoke(Set.of(target.deviceId()), "token no longer valid");
                });
                case RETRY, UNAVAILABLE -> retry = true;
            }
        }
        if (retry) {
            long delay = retryDelaySeconds(row.attemptCount());
            log.info("Push {} will be retried in {}s (attempt {})", row.id(), delay, row.attemptCount());
            tx.executeWithoutResult(status -> outboxRepository.markFailed(row.id(), "push will be retried", delay));
        } else {
            tx.executeWithoutResult(status -> outboxRepository.markSent(row.id()));
        }
        return true;
    }

    /** 30s, 60s, 120s … up to 10 minutes. */
    static long retryDelaySeconds(int attempt) {
        long delay = FIRST_RETRY_SECONDS << Math.min(Math.max(attempt - 1, 0), 10);
        return Math.min(delay, MAX_RETRY_SECONDS);
    }

    private List<UUID> notificationIds(String payloadJson) {
        try {
            Map<String, String> payload = objectMapper.readValue(payloadJson, new TypeReference<>() {});
            return Arrays.stream(payload.get("notificationIds").split(","))
                    .filter(s -> !s.isBlank())
                    .map(UUID::fromString)
                    .toList();
        } catch (Exception e) {
            throw new IllegalArgumentException("unreadable push payload", e);
        }
    }

    /** The app opens {@code link} (an in-app path) in {@code organizationId} when the push is tapped. */
    private static PushMessage message(PushTarget target) {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("notificationId", target.notificationId().toString());
        data.put("organizationId", target.organizationId().toString());
        data.put("type", target.type());
        if (target.link() != null) {
            data.put("link", target.link());
        }
        return new PushMessage(target.token(), target.title(), target.body(), data);
    }
}
