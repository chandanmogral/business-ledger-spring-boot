package com.loctell.businessledger.server.reminders;

import org.springframework.http.HttpStatus;

/** A reminder failure with a stable code and a message that is safe to show to the admin. */
public class ReminderException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private ReminderException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public static ReminderException validation(String message) {
        return new ReminderException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
    }

    public static ReminderException notFound() {
        return new ReminderException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Reminder not found");
    }

    public static ReminderException completed() {
        return new ReminderException(
                HttpStatus.CONFLICT, "REMINDER_COMPLETED", "This reminder has no occurrence left to resume");
    }
}
