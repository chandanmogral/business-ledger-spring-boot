package com.loctell.businessledger.server.reminders.persistence;

import com.loctell.businessledger.server.reminders.domain.ReminderFrequency;
import com.loctell.businessledger.server.reminders.domain.ReminderSchedule;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Admin reminders (V35). */
@Repository
public class ReminderRepository {

    private static final String COLUMNS =
            """
            r.id, r.organization_id, r.title, r.notes, r.frequency, r.interval_count, r.start_date, r.remind_time,
            r.time_zone, r.end_date, r.active, r.next_run_at, r.last_sent_at, r.sent_count, r.created_by_user_id,
            u.display_name AS created_by_name, r.created_at
            """;

    private static final RowMapper<ReminderRow> MAPPER = (rs, rowNum) -> new ReminderRow(
            rs.getObject("id", UUID.class),
            rs.getObject("organization_id", UUID.class),
            rs.getString("title"),
            rs.getString("notes"),
            ReminderFrequency.valueOf(rs.getString("frequency")),
            rs.getInt("interval_count"),
            rs.getDate("start_date").toLocalDate(),
            rs.getTime("remind_time").toLocalTime(),
            ZoneId.of(rs.getString("time_zone")),
            toLocalDate(rs.getDate("end_date")),
            rs.getBoolean("active"),
            toInstant(rs.getTimestamp("next_run_at")),
            toInstant(rs.getTimestamp("last_sent_at")),
            rs.getInt("sent_count"),
            rs.getObject("created_by_user_id", UUID.class),
            rs.getString("created_by_name"),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcClient jdbc;

    public ReminderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The organization's timezone, which new reminders are scheduled in. */
    public ZoneId organizationZone(UUID organizationId) {
        String zone = jdbc.sql("SELECT timezone FROM app.organization WHERE id = :org")
                .param("org", organizationId)
                .query(String.class)
                .optional()
                .orElse("Asia/Kolkata");
        try {
            return ZoneId.of(zone);
        } catch (RuntimeException e) {
            return ZoneId.of("Asia/Kolkata");
        }
    }

    public UUID insert(UUID organizationId, NewReminder reminder, Instant nextRunAt, UUID createdBy) {
        ReminderSchedule s = reminder.schedule();
        return jdbc.sql(
                        """
                        INSERT INTO app.reminder
                            (organization_id, title, notes, frequency, interval_count, start_date, remind_time,
                             time_zone, end_date, next_run_at, created_by_user_id)
                        VALUES (:org, :title, :notes, :frequency, :interval, :startDate, :time, :zone, :endDate,
                                :next, :by)
                        RETURNING id
                        """)
                .param("org", organizationId)
                .param("title", reminder.title())
                .param("notes", reminder.notes())
                .param("frequency", s.frequency().name())
                .param("interval", s.interval())
                .param("startDate", Date.valueOf(s.startDate()))
                .param("time", Time.valueOf(s.time()))
                .param("zone", s.zone().getId())
                .param("endDate", s.endDate() == null ? null : Date.valueOf(s.endDate()))
                .param("next", Timestamp.from(nextRunAt))
                .param("by", createdBy)
                .query(UUID.class)
                .single();
    }

    /** Scheduled first (soonest due), then paused, then completed; newest first within each. */
    public List<ReminderRow> list(UUID organizationId) {
        return jdbc.sql(
                        "SELECT " + COLUMNS
                                + """
                                FROM app.reminder r JOIN app.app_user u ON u.id = r.created_by_user_id
                                WHERE r.organization_id = :org
                                ORDER BY CASE WHEN r.next_run_at IS NULL THEN 2 WHEN r.active THEN 0 ELSE 1 END,
                                         r.next_run_at, r.created_at DESC
                                """)
                .param("org", organizationId)
                .query(MAPPER)
                .list();
    }

    public Optional<ReminderRow> find(UUID organizationId, UUID reminderId) {
        return jdbc.sql(
                        "SELECT " + COLUMNS
                                + """
                                FROM app.reminder r JOIN app.app_user u ON u.id = r.created_by_user_id
                                WHERE r.organization_id = :org AND r.id = :id
                                """)
                .param("org", organizationId)
                .param("id", reminderId)
                .query(MAPPER)
                .optional();
    }

    /**
     * Locks up to {@code limit} active reminders due at {@code now}, skipping rows another instance holds. Call inside
     * a transaction; the locks last until it ends.
     */
    public List<ReminderRow> lockDue(Instant now, int limit) {
        return jdbc.sql(
                        "SELECT " + COLUMNS
                                + """
                                FROM app.reminder r JOIN app.app_user u ON u.id = r.created_by_user_id
                                WHERE r.active AND r.next_run_at IS NOT NULL AND r.next_run_at <= :now
                                ORDER BY r.next_run_at
                                LIMIT :limit
                                FOR UPDATE OF r SKIP LOCKED
                                """)
                .param("now", Timestamp.from(now))
                .param("limit", limit)
                .query(MAPPER)
                .list();
    }

    /** Records a sent occurrence and moves to the next one ({@code null}: none left, the reminder is completed). */
    public void markSent(UUID reminderId, Instant sentAt, Instant nextRunAt) {
        jdbc.sql(
                        """
                        UPDATE app.reminder
                        SET last_sent_at = :sent, sent_count = sent_count + 1, next_run_at = :next, updated_at = NOW()
                        WHERE id = :id
                        """)
                .param("id", reminderId)
                .param("sent", Timestamp.from(sentAt))
                .param("next", nextRunAt == null ? null : Timestamp.from(nextRunAt))
                .update();
    }

    public void setActive(UUID organizationId, UUID reminderId, boolean active, Instant nextRunAt) {
        jdbc.sql(
                        """
                        UPDATE app.reminder SET active = :active, next_run_at = :next, updated_at = NOW()
                        WHERE organization_id = :org AND id = :id
                        """)
                .param("org", organizationId)
                .param("id", reminderId)
                .param("active", active)
                .param("next", nextRunAt == null ? null : Timestamp.from(nextRunAt))
                .update();
    }

    public boolean delete(UUID organizationId, UUID reminderId) {
        return jdbc.sql("DELETE FROM app.reminder WHERE organization_id = :org AND id = :id")
                        .param("org", organizationId)
                        .param("id", reminderId)
                        .update()
                > 0;
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static LocalDate toLocalDate(Date date) {
        return date == null ? null : date.toLocalDate();
    }

    public record NewReminder(String title, String notes, ReminderSchedule schedule) {}

    public record ReminderRow(
            UUID id,
            UUID organizationId,
            String title,
            String notes,
            ReminderFrequency frequency,
            int interval,
            LocalDate startDate,
            LocalTime time,
            ZoneId zone,
            LocalDate endDate,
            boolean active,
            Instant nextRunAt,
            Instant lastSentAt,
            int sentCount,
            UUID createdByUserId,
            String createdByName,
            Instant createdAt) {

        public ReminderSchedule schedule() {
            return new ReminderSchedule(frequency, interval, startDate, time, zone, endDate);
        }
    }
}
