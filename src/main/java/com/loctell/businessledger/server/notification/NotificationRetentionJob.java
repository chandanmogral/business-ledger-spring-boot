package com.loctell.businessledger.server.notification;

import com.loctell.businessledger.server.notification.persistence.NotificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** Deletes notifications older than {@code business-ledger.notifications.retention-days} (ADR-0005). */
@Component
public class NotificationRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(NotificationRetentionJob.class);

    private final NotificationRepository notificationRepository;
    private final int retentionDays;

    public NotificationRetentionJob(
            NotificationRepository notificationRepository,
            @Value("${business-ledger.notifications.retention-days:90}") int retentionDays) {
        this.notificationRepository = notificationRepository;
        this.retentionDays = Math.max(1, retentionDays);
    }

    @Scheduled(
            initialDelayString = "${business-ledger.notifications.retention-interval-ms:3600000}",
            fixedDelayString = "${business-ledger.notifications.retention-interval-ms:3600000}")
    public void purge() {
        int deleted = notificationRepository.deleteCreatedBefore(Instant.now().minus(Duration.ofDays(retentionDays)));
        if (deleted > 0) {
            log.info("Deleted {} notification(s) older than {} days", deleted, retentionDays);
        }
    }
}
