package com.loctell.businessledger.server.notification.domain;

import java.util.Optional;

/**
 * Kinds of notification an organization can switch on or off (ADR-0005). Each is on by default once the
 * organization's master switch is on. Stored by name: never rename a constant.
 */
public enum NotificationType {
    /** An entry is held for approval, or resent after changes were asked for. To everyone who may approve it now. */
    ENTRY_APPROVAL_REQUESTED(true),
    /** The last required approval posted the entry. To its approvers and organization admins. */
    ENTRY_APPROVED(true),
    /** An approver rejected the entry. To its approvers and organization admins. */
    ENTRY_REJECTED(true),
    /** An approver sent the entry back for changes. To its approvers and organization admins. */
    ENTRY_CHANGES_REQUESTED(true),
    /** Someone accepted an invitation or was added by an admin. To organization admins. */
    MEMBER_JOINED(true),
    /**
     * A reminder an organization admin scheduled is due. To the organization's active admins. Not switchable: the
     * admin asked for it, and pausing or deleting the reminder is how it stops.
     */
    REMINDER_DUE(true, false);

    private final boolean enabledByDefault;
    private final boolean switchable;

    NotificationType(boolean enabledByDefault) {
        this(enabledByDefault, true);
    }

    NotificationType(boolean enabledByDefault, boolean switchable) {
        this.enabledByDefault = enabledByDefault;
        this.switchable = switchable;
    }

    public boolean enabledByDefault() {
        return enabledByDefault;
    }

    /** Whether organization admins can switch this type off in Settings (the master switch applies only to these). */
    public boolean switchable() {
        return switchable;
    }

    public static Optional<NotificationType> parse(String name) {
        if (name == null) {
            return Optional.empty();
        }
        for (NotificationType type : values()) {
            if (type.name().equals(name)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}
