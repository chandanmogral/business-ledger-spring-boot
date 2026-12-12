package com.loctell.businessledger.server.reminders;

import com.loctell.businessledger.server.reminders.domain.ReminderFrequency;
import com.loctell.businessledger.server.reminders.domain.ReminderSchedule;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class ReminderScheduleTest {

    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final LocalTime NINE = LocalTime.of(9, 0);

    static Instant ist(int year, int month, int day, int hour, int minute) {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, IST).toInstant();
    }

    static ReminderSchedule schedule(ReminderFrequency frequency, int interval, LocalDate start, LocalDate end) {
        return new ReminderSchedule(frequency, interval, start, NINE, IST, end);
    }

    @Test
    void onceIsDueOnlyAtItsStart() {
        ReminderSchedule once = schedule(ReminderFrequency.ONCE, 5, LocalDate.of(2026, 12, 20), null);
        assertThat(once.nextAfter(ist(2026, 12, 12, 10, 0))).contains(ist(2026, 12, 20, 9, 0));
        assertThat(once.nextAfter(ist(2026, 12, 20, 9, 0))).isEmpty();
    }

    @Test
    void dailyMovesToTomorrowOnceTodaysTimeHasPassed() {
        ReminderSchedule daily = schedule(ReminderFrequency.DAILY, 1, LocalDate.of(2020, 1, 1), null);
        assertThat(daily.nextAfter(ist(2026, 12, 12, 8, 59))).contains(ist(2026, 12, 12, 9, 0));
        assertThat(daily.nextAfter(ist(2026, 12, 12, 9, 0))).contains(ist(2026, 12, 13, 9, 0));
    }

    @Test
    void everyTwoWeeksKeepsTheStartWeekday() {
        ReminderSchedule fortnightly = schedule(ReminderFrequency.WEEKLY, 2, LocalDate.of(2026, 12, 1), null);
        assertThat(fortnightly.nextAfter(ist(2026, 12, 2, 0, 0))).contains(ist(2026, 12, 15, 9, 0));
    }

    @Test
    void monthlyFromThe31stUsesTheLastDayOfShortMonths() {
        ReminderSchedule monthly = schedule(ReminderFrequency.MONTHLY, 1, LocalDate.of(2027, 1, 31), null);
        assertThat(monthly.nextAfter(ist(2027, 2, 1, 0, 0))).contains(ist(2027, 2, 28, 9, 0));
        assertThat(monthly.nextAfter(ist(2027, 3, 1, 0, 0))).contains(ist(2027, 3, 31, 9, 0));
    }

    @Test
    void yearlyFromAPastStartGoesToNextYear() {
        ReminderSchedule yearly = schedule(ReminderFrequency.YEARLY, 1, LocalDate.of(2024, 3, 15), null);
        assertThat(yearly.nextAfter(ist(2026, 12, 12, 0, 0))).contains(ist(2027, 3, 15, 9, 0));
    }

    @Test
    void nothingAfterTheEndDate() {
        ReminderSchedule daily = schedule(ReminderFrequency.DAILY, 1, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 12));
        assertThat(daily.nextAfter(ist(2026, 12, 12, 8, 0))).contains(ist(2026, 12, 12, 9, 0));
        assertThat(daily.nextAfter(ist(2026, 12, 12, 9, 0))).isEmpty();
    }
}
