package com.loctell.businessledger.server.platform;

import org.springframework.http.HttpStatus;

/**
 * A platform organization failure with a stable code and a message that is safe to show to a platform admin.
 * Messages never contain submitted values (passwords especially).
 */
public class PlatformOrganizationException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private PlatformOrganizationException(HttpStatus status, String code, String message) {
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

    public static PlatformOrganizationException validation(String message) {
        return new PlatformOrganizationException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
    }

    public static PlatformOrganizationException passwordPolicy() {
        return new PlatformOrganizationException(
                HttpStatus.BAD_REQUEST, "PASSWORD_POLICY", "Password does not meet the password policy");
    }

    public static PlatformOrganizationException slugTaken() {
        return new PlatformOrganizationException(
                HttpStatus.CONFLICT, "SLUG_TAKEN", "Organization slug is already in use");
    }

    public static PlatformOrganizationException adminIdentityTaken() {
        return new PlatformOrganizationException(
                HttpStatus.CONFLICT, "ADMIN_IDENTITY_TAKEN", "Administrator email or username is already in use");
    }

    public static PlatformOrganizationException permanentlyBlocked() {
        return new PlatformOrganizationException(
                HttpStatus.CONFLICT,
                "ORGANIZATION_PERMANENTLY_BLOCKED",
                "Organization is permanently blocked and cannot be changed");
    }

    public static PlatformOrganizationException confirmationMismatch() {
        return new PlatformOrganizationException(
                HttpStatus.BAD_REQUEST, "CONFIRMATION_MISMATCH", "Confirmation does not match the organization slug");
    }

    public static PlatformOrganizationException notFound() {
        return new PlatformOrganizationException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Organization not found");
    }
}
