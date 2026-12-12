package com.loctell.businessledger.server.reminders.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;

/**
 * When a reminder falls due. Occurrence {@code k} is {@code startDate + k × interval} units at {@code time} in
 * {@code zone}, each counted from the start date (so a reminder started on 31 January lands on the last day of
 * shorter months and goes back to the 31st when a month has one). Occurrences after {@code endDate} do not exist.
 */
public record ReminderSchedule(
        ReminderFrequency frequency, int interval, LocalDate startDate, LocalTime time, ZoneId zone, LocalDate endDate) {

    public ReminderSchedule {
        if (frequency == ReminderFrequency.ONCE) {
            interval = 1;
        }
        if (interval < 1) {
            throw new IllegalArgumentException("interval must be at least 1");
        }
    }

    /** The first occurrence strictly after {@code after}, if the schedule has one. */
    public Optional<Instant> nextAfter(Instant after) {
        if (frequency == ReminderFrequency.ONCE) {
            Instant only = at(startDate);
            return only.isAfter(after) && !afterEnd(startDate) ? Optional.of(only) : Optional.empty();
        }
        // Jump close to the answer instead of walking every occurrence since the start date.
        LocalDate afterDate = after.atZone(zone).toLocalDate();
        long unitsSinceStart = frequency.unit().between(startDate, afterDate);
        long k = Math.max(0, unitsSinceStart / interval - 1);
        while (true) {
            LocalDate date = occurrenceDate(k);
            if (afterEnd(date)) {
                return Optional.empty();
            }
            Instant candidate = at(date);
            if (candidate.isAfter(after)) {
                return Optional.of(candidate);
            }
            k++;
        }
    }

    private LocalDate occurrenceDate(long k) {
        return startDate.plus(k * interval, frequency.unit());
    }

    private boolean afterEnd(LocalDate date) {
        return endDate != null && date.isAfter(endDate);
    }

    private Instant at(LocalDate date) {
        // A time skipped by a daylight-saving change moves forward by the gap, which ZonedDateTime.of already does.
        return ZonedDateTime.of(date, time, zone).toInstant();
    }
}
