package com.loctell.businessledger.server.reminders;

import com.loctell.businessledger.server.notification.NotificationService;
import com.loctell.businessledger.server.notification.domain.NotificationType;
import com.loctell.businessledger.server.notification.persistence.NotificationRepository.Content;
import com.loctell.businessledger.server.reminders.domain.ReminderFrequency;
import com.loctell.businessledger.server.reminders.persistence.ReminderRepository;
import com.loctell.businessledger.server.reminders.persistence.ReminderRepository.ReminderRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

/**
 * Sends reminders that are due. Every poll it locks a batch of due reminders ({@code SKIP LOCKED}, so several
 * instances can run), writes one {@code REMINDER_DUE} notification per active organization admin (inbox and push), and
 * moves each reminder to its next occurrence after now. A reminder that fell due several times while the server was
 * down is sent once, not once per missed occurrence.
 */
@Component
public class ReminderDispatcher {

    static final int BATCH_SIZE = 50;
    static final String LINK = "/reminders";
    private static final Logger log = LoggerFactory.getLogger(ReminderDispatcher.class);

    private final ReminderRepository reminderRepository;
    private final NotificationService notificationService;
    private final TransactionTemplate transactionTemplate;

    public ReminderDispatcher(
            ReminderRepository reminderRepository,
            NotificationService notificationService,
            TransactionTemplate transactionTemplate) {
        this.reminderRepository = reminderRepository;
        this.notificationService = notificationService;
        this.transactionTemplate = transactionTemplate;
    }

    @Scheduled(
            initialDelayString = "${business-ledger.reminders.poll-interval-ms:60000}",
            fixedDelayString = "${business-ledger.reminders.poll-interval-ms:60000}")
    public void poll() {
        try {
            dispatchDue(Instant.now());
        } catch (RuntimeException e) {
            log.warn("Reminder dispatch failed; will retry on the next poll", e);
        }
    }

    /** Sends everything due at {@code now}, batch by batch. @return how many reminders were sent */
    public int dispatchDue(Instant now) {
        int total = 0;
        while (true) {
            Integer sent = transactionTemplate.execute(status -> dispatchBatch(now));
            int count = sent == null ? 0 : sent;
            total += count;
            if (count < BATCH_SIZE) {
                return total;
            }
        }
    }

    private int dispatchBatch(Instant now) {
        List<ReminderRow> due = reminderRepository.lockDue(now, BATCH_SIZE);
        for (ReminderRow reminder : due) {
            notificationService.publishUnswitchableToOrganizationAdmins(
                    reminder.organizationId(),
                    NotificationType.REMINDER_DUE,
                    new Content(
                            "Reminder: " + reminder.title(),
                            reminder.notes() != null ? reminder.notes() : describe(reminder),
                            LINK,
                            null,
                            reminder.id()));
            Instant next = reminder.schedule().nextAfter(now).orElse(null);
            reminderRepository.markSent(reminder.id(), now, next);
        }
        return due.size();
    }

    /** "Repeats every 2 weeks", "Repeats yearly", or "One-time reminder". */
    static String describe(ReminderRow reminder) {
        if (reminder.frequency() == ReminderFrequency.ONCE) {
            return "One-time reminder";
        }
        String unit = switch (reminder.frequency()) {
            case DAILY -> "day";
            case WEEKLY -> "week";
            case MONTHLY -> "month";
            default -> "year";
        };
        if (reminder.interval() == 1) {
            return "Repeats " + (reminder.frequency() == ReminderFrequency.DAILY ? "daily" : unit + "ly");
        }
        return "Repeats every " + reminder.interval() + " " + unit + "s";
    }
}
