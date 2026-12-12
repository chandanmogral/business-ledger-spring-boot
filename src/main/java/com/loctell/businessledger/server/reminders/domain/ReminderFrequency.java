package com.loctell.businessledger.server.reminders.domain;

import java.time.temporal.ChronoUnit;
import java.util.Optional;

/** How often a reminder repeats. Stored by name: never rename a constant. */
public enum ReminderFrequency {
    /** One occurrence only, at the start date and time. */
    ONCE(null),
    DAILY(ChronoUnit.DAYS),
    WEEKLY(ChronoUnit.WEEKS),
    MONTHLY(ChronoUnit.MONTHS),
    YEARLY(ChronoUnit.YEARS);

    private final ChronoUnit unit;

    ReminderFrequency(ChronoUnit unit) {
        this.unit = unit;
    }

    /** The calendar unit one interval counts in; {@code null} for {@link #ONCE}. */
    public ChronoUnit unit() {
        return unit;
    }

    public static Optional<ReminderFrequency> parse(String name) {
        if (name == null) {
            return Optional.empty();
        }
        for (ReminderFrequency frequency : values()) {
            if (frequency.name().equals(name)) {
                return Optional.of(frequency);
            }
        }
        return Optional.empty();
    }
}
