package com.loctell.businessledger.server.shared.errors;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * {@code code} is a stable, non-secret machine-readable reason, present only where a client needs to tell failures
 * apart (for example duplicate slug vs. duplicate admin identity).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiErrorResponse(
        Instant timestamp,
        int status,
        String error,
        String message,
        String path,
        String code) {

    public ApiErrorResponse(Instant timestamp, int status, String error, String message, String path) {
        this(timestamp, status, error, message, path, null);
    }
}
