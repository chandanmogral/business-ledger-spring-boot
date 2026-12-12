package com.loctell.businessledger.server.shared.errors;

import com.loctell.businessledger.server.identity.password.PasswordLoginLockedException;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.Instant;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        return buildResponse(HttpStatus.BAD_REQUEST, "Bad Request", "Validation failed", request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadable(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        return buildResponse(HttpStatus.BAD_REQUEST, "Bad Request", "Malformed request body", request);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(
            NoResourceFoundException ex, HttpServletRequest request) {
        return buildResponse(HttpStatus.NOT_FOUND, "Not Found", "Resource not found", request);
    }

    @ExceptionHandler(com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException.class)
    public ResponseEntity<ApiErrorResponse> handleIdempotencyConflict(
            com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException ex,
            HttpServletRequest request) {
        return buildResponse(HttpStatus.CONFLICT, "Conflict", "Idempotency key conflict", request);
    }

    @ExceptionHandler(com.loctell.businessledger.server.ledger.LedgerValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleLedgerValidation(
            com.loctell.businessledger.server.ledger.LedgerValidationException ex, HttpServletRequest request) {
        return buildResponse(HttpStatus.BAD_REQUEST, "Bad Request", "Request validation failed", request);
    }

    @ExceptionHandler(com.loctell.businessledger.server.platform.PlatformOrganizationException.class)
    public ResponseEntity<ApiErrorResponse> handlePlatformOrganization(
            com.loctell.businessledger.server.platform.PlatformOrganizationException ex, HttpServletRequest request) {
        var body = new ApiErrorResponse(
                Instant.now(),
                ex.status().value(),
                ex.status().getReasonPhrase(),
                ex.getMessage(),
                request.getRequestURI(),
                ex.code());
        return ResponseEntity.status(ex.status()).body(body);
    }

    @ExceptionHandler(com.loctell.businessledger.server.reminders.ReminderException.class)
    public ResponseEntity<ApiErrorResponse> handleReminder(
            com.loctell.businessledger.server.reminders.ReminderException ex, HttpServletRequest request) {
        var body = new ApiErrorResponse(
                Instant.now(),
                ex.status().value(),
                ex.status().getReasonPhrase(),
                ex.getMessage(),
                request.getRequestURI(),
                ex.code());
        return ResponseEntity.status(ex.status()).body(body);
    }

    @ExceptionHandler(com.loctell.businessledger.server.approvals.ApprovalException.class)
    public ResponseEntity<ApiErrorResponse> handleApproval(
            com.loctell.businessledger.server.approvals.ApprovalException ex, HttpServletRequest request) {
        var body = new ApiErrorResponse(
                Instant.now(),
                ex.status().value(),
                ex.status().getReasonPhrase(),
                ex.getMessage(),
                request.getRequestURI(),
                ex.code());
        return ResponseEntity.status(ex.status()).body(body);
    }

    @ExceptionHandler({
        WebAuthnPasskeyService.WebAuthnException.class,
        SessionTokenService.SessionException.class,
        com.loctell.businessledger.server.organizations.invitations.InvitationException.class
    })
    public ResponseEntity<ApiErrorResponse> handleAuthFailures(Exception ex, HttpServletRequest request) {
        String message =
                ex instanceof com.loctell.businessledger.server.organizations.invitations.InvitationException
                        ? "Invitation failed"
                        : "Authentication failed";
        return buildResponse(HttpStatus.UNAUTHORIZED, "Unauthorized", message, request);
    }

    @ExceptionHandler(PasswordLoginLockedException.class)
    public ResponseEntity<ApiErrorResponse> handlePasswordLock(PasswordLoginLockedException ex, HttpServletRequest request) {
        return buildResponse(HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", "Authentication failed", request);
    }

    @ExceptionHandler({AuthorizationService.AuthorizationException.class, CurrentUserProvider.UnauthorizedException.class})
    public ResponseEntity<ApiErrorResponse> handleForbidden(Exception ex, HttpServletRequest request) {
        return buildResponse(HttpStatus.FORBIDDEN, "Forbidden", "Forbidden", request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleGeneric(Exception ex, HttpServletRequest request) {
        log.error("Unhandled error on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return buildResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Internal Server Error",
                "An unexpected error occurred",
                request);
    }

    private static ResponseEntity<ApiErrorResponse> buildResponse(
            HttpStatus status, String error, String message, HttpServletRequest request) {
        var body = new ApiErrorResponse(
                Instant.now(), status.value(), error, message, request.getRequestURI());
        return ResponseEntity.status(status).body(body);
    }
}