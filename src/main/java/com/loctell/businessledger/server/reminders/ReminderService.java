package com.loctell.businessledger.server.reminders;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.reminders.domain.ReminderFrequency;
import com.loctell.businessledger.server.reminders.domain.ReminderSchedule;
import com.loctell.businessledger.server.reminders.persistence.ReminderRepository;
import com.loctell.businessledger.server.reminders.persistence.ReminderRepository.NewReminder;
import com.loctell.businessledger.server.reminders.persistence.ReminderRepository.ReminderRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

/**
 * Reminders that organization admins schedule for themselves (a yearly emission test, a daily payment review). Every
 * call is for organization admins only; changes are audited. {@link ReminderDispatcher} sends them when due.
 */
@Service
public class ReminderService {

    static final int TITLE_MAX = 120;
    static final int NOTES_MAX = 1000;
    static final int INTERVAL_MAX = 365;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final AuthorizationService authorizationService;
    private final ReminderRepository reminderRepository;
    private final AuditEventRepository auditEventRepository;
    private final Clock clock;

    public ReminderService(
            AuthorizationService authorizationService,
            ReminderRepository reminderRepository,
            AuditEventRepository auditEventRepository) {
        this.authorizationService = authorizationService;
        this.reminderRepository = reminderRepository;
        this.auditEventRepository = auditEventRepository;
        this.clock = Clock.systemUTC();
    }

    public ReminderList list(UUID callerId, UUID organizationId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        List<ReminderView> items = reminderRepository.list(organizationId).stream().map(ReminderService::toView).toList();
        return new ReminderList(reminderRepository.organizationZone(organizationId).getId(), items);
    }

    /**
     * Schedules a reminder in the organization's timezone. The first notification goes out at the first occurrence
     * after now: a recurring reminder may start in the past, a one-time reminder may not.
     */
    @Transactional
    public ReminderView create(UUID callerId, UUID organizationId, CreateReminder request) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        if (request == null) {
            throw ReminderException.validation("Reminder details are required");
        }
        String title = trimToNull(request.title());
        if (title == null) {
            throw ReminderException.validation("Enter a title");
        }
        if (title.length() > TITLE_MAX) {
            throw ReminderException.validation("The title can be at most " + TITLE_MAX + " characters");
        }
        String notes = trimToNull(request.notes());
        if (notes != null && notes.length() > NOTES_MAX) {
            throw ReminderException.validation("Notes can be at most " + NOTES_MAX + " characters");
        }
        ReminderFrequency frequency = ReminderFrequency.parse(request.frequency())
                .orElseThrow(() -> ReminderException.validation("Choose how often the reminder repeats"));
        int interval = request.interval() == null ? 1 : request.interval();
        if (frequency != ReminderFrequency.ONCE && (interval < 1 || interval > INTERVAL_MAX)) {
            throw ReminderException.validation("Repeat every 1 to " + INTERVAL_MAX);
        }
        LocalDate startDate = parseDate(request.startDate(), "Choose a start date");
        LocalTime time = parseTime(request.time());
        LocalDate endDate = request.endDate() == null || request.endDate().isBlank()
                ? null
                : parseDate(request.endDate(), "The end date is not valid");
        if (frequency == ReminderFrequency.ONCE) {
            endDate = null;
        }
        if (endDate != null && endDate.isBefore(startDate)) {
            throw ReminderException.validation("The end date cannot be before the start date");
        }
        ZoneId zone = reminderRepository.organizationZone(organizationId);
        ReminderSchedule schedule = new ReminderSchedule(frequency, interval, startDate, time, zone, endDate);
        Instant next = schedule.nextAfter(clock.instant())
                .orElseThrow(() -> ReminderException.validation(frequency == ReminderFrequency.ONCE
                        ? "Choose a date and time in the future"
                        : "The end date has passed, so this reminder would never be sent"));
        UUID id = reminderRepository.insert(organizationId, new NewReminder(title, notes, schedule), next, callerId);
        auditEventRepository.recordWithDetail(
                callerId, organizationId, "REMINDER_CREATED", "reminder", id.toString(), "frequency", frequency.name());
        return toView(reminderRepository.find(organizationId, id).orElseThrow());
    }

    /** Stops notifications until resumed. Pausing a completed reminder is a no-op. */
    @Transactional
    public ReminderView pause(UUID callerId, UUID organizationId, UUID reminderId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        ReminderRow row = reminderRepository.find(organizationId, reminderId).orElseThrow(ReminderException::notFound);
        if (row.active() && row.nextRunAt() != null) {
            reminderRepository.setActive(organizationId, reminderId, false, row.nextRunAt());
            auditEventRepository.record(callerId, organizationId, "REMINDER_PAUSED", "reminder", reminderId.toString(), null);
        }
        return toView(reminderRepository.find(organizationId, reminderId).orElseThrow());
    }

    /** Starts again from the next occurrence after now; occurrences missed while paused are not sent. */
    @Transactional
    public ReminderView resume(UUID callerId, UUID organizationId, UUID reminderId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        ReminderRow row = reminderRepository.find(organizationId, reminderId).orElseThrow(ReminderException::notFound);
        if (row.nextRunAt() == null) {
            throw ReminderException.completed();
        }
        if (!row.active()) {
            Instant next = row.schedule().nextAfter(clock.instant()).orElseThrow(ReminderException::completed);
            reminderRepository.setActive(organizationId, reminderId, true, next);
            auditEventRepository.record(callerId, organizationId, "REMINDER_RESUMED", "reminder", reminderId.toString(), null);
        }
        return toView(reminderRepository.find(organizationId, reminderId).orElseThrow());
    }

    @Transactional
    public void delete(UUID callerId, UUID organizationId, UUID reminderId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        if (!reminderRepository.delete(organizationId, reminderId)) {
            throw ReminderException.notFound();
        }
        auditEventRepository.record(callerId, organizationId, "REMINDER_DELETED", "reminder", reminderId.toString(), null);
    }

    static ReminderView toView(ReminderRow row) {
        String status = row.nextRunAt() == null ? "COMPLETED" : row.active() ? "SCHEDULED" : "PAUSED";
        return new ReminderView(
                row.id(),
                row.title(),
                row.notes(),
                row.frequency().name(),
                row.interval(),
                row.startDate().toString(),
                row.time().format(TIME),
                row.endDate() == null ? null : row.endDate().toString(),
                row.zone().getId(),
                status,
                row.nextRunAt(),
                row.lastSentAt(),
                row.sentCount(),
                row.createdByName(),
                row.createdAt());
    }

    private static LocalDate parseDate(String value, String message) {
        if (value == null || value.isBlank()) {
            throw ReminderException.validation(message);
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw ReminderException.validation(message);
        }
    }

    private static LocalTime parseTime(String value) {
        if (value == null || value.isBlank()) {
            throw ReminderException.validation("Choose a time of day");
        }
        try {
            return LocalTime.parse(value.trim(), TIME);
        } catch (DateTimeParseException e) {
            throw ReminderException.validation("The time must look like 09:30");
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * @param frequency {@code ONCE}, {@code DAILY}, {@code WEEKLY}, {@code MONTHLY} or {@code YEARLY}
     * @param interval repeat every this many days, weeks, months or years (default 1; ignored for {@code ONCE})
     * @param startDate {@code yyyy-MM-dd}, the first occurrence
     * @param time {@code HH:mm}, in the organization's timezone
     * @param endDate optional {@code yyyy-MM-dd}; no occurrence after it
     */
    public record CreateReminder(
            String title, String notes, String frequency, Integer interval, String startDate, String time, String endDate) {}

    public record ReminderList(String timeZone, List<ReminderView> items) {}

    /** {@code status}: {@code SCHEDULED}, {@code PAUSED} or {@code COMPLETED} (no occurrence left). */
    public record ReminderView(
            UUID id,
            String title,
            String notes,
            String frequency,
            int interval,
            String startDate,
            String time,
            String endDate,
            String timeZone,
            String status,
            Instant nextRunAt,
            Instant lastSentAt,
            int sentCount,
            String createdByName,
            Instant createdAt) {}
}
