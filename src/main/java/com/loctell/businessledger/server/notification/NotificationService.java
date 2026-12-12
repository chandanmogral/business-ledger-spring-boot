package com.loctell.businessledger.server.notification;

import com.loctell.businessledger.server.notification.domain.NotificationType;
import com.loctell.businessledger.server.notification.persistence.NotificationRepository;
import com.loctell.businessledger.server.notification.persistence.NotificationRepository.Content;
import com.loctell.businessledger.server.notification.persistence.NotificationRepository.NotificationRow;
import com.loctell.businessledger.server.notification.persistence.NotificationRepository.View;
import com.loctell.businessledger.server.notification.persistence.NotificationSettingRepository;
import com.loctell.businessledger.server.notification.push.PushQueue;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Writes and reads the notification inbox (ADR-0005). {@link #publish} runs inside the caller's transaction, so a
 * rolled-back action leaves no notification behind.
 */
@Service
public class NotificationService {

    static final int DEFAULT_LIMIT = 20;
    static final int MAX_LIMIT = 50;

    private final NotificationRepository notificationRepository;
    private final NotificationSettingRepository settingRepository;
    private final AuthorizationService authorizationService;
    private final PushQueue pushQueue;

    public NotificationService(
            NotificationRepository notificationRepository,
            NotificationSettingRepository settingRepository,
            AuthorizationService authorizationService,
            PushQueue pushQueue) {
        this.notificationRepository = notificationRepository;
        this.settingRepository = settingRepository;
        this.authorizationService = authorizationService;
        this.pushQueue = pushQueue;
    }

    /**
     * Notifies each recipient, unless notifications or this type are switched off for the organization. The actor
     * (who caused it) never receives it, and neither does anyone who is no longer an active member. When push is on, a
     * push to the recipients' phones is queued in the same transaction and sent once it commits.
     *
     * @return how many notifications were written
     */
    @Transactional
    public int publish(UUID organizationId, UUID actorId, NotificationType type, Collection<UUID> recipients, Content content) {
        if (recipients.isEmpty()
                || !settingRepository.isEnabled(organizationId)
                || !settingRepository.isTypeEnabled(organizationId, type)) {
            return 0;
        }
        Set<UUID> to = new LinkedHashSet<>(recipients);
        if (actorId != null) {
            to.remove(actorId);
        }
        List<UUID> written = notificationRepository.insertForRecipients(organizationId, to, type, content);
        pushQueue.enqueue(written, to);
        return written.size();
    }

    /** {@link #publish} to the organization's active admins. */
    @Transactional
    public int publishToOrganizationAdmins(UUID organizationId, UUID actorId, NotificationType type, Content content) {
        if (!settingRepository.isEnabled(organizationId) || !settingRepository.isTypeEnabled(organizationId, type)) {
            return 0;
        }
        return publish(organizationId, actorId, type, notificationRepository.listActiveOrgAdminIds(organizationId), content);
    }

    /**
     * Notifies the organization's active admins of a type that is not switchable ({@link NotificationType#switchable}),
     * whatever the organization's switches say. Used by the reminder scheduler: the admins asked for these.
     *
     * @return how many notifications were written
     */
    @Transactional
    public int publishUnswitchableToOrganizationAdmins(UUID organizationId, NotificationType type, Content content) {
        if (type.switchable()) {
            throw new IllegalArgumentException(type + " is switchable; use publishToOrganizationAdmins");
        }
        Set<UUID> to = new LinkedHashSet<>(notificationRepository.listActiveOrgAdminIds(organizationId));
        if (to.isEmpty()) {
            return 0;
        }
        List<UUID> written = notificationRepository.insertForRecipients(organizationId, to, type, content);
        pushQueue.enqueue(written, to);
        return written.size();
    }

    /** The bell: the caller's latest notifications that are not cleared, and how many are unread. */
    public Inbox recent(UUID callerId, UUID organizationId, Instant before, Integer limit) {
        return list(callerId, organizationId, View.ACTIVE, before, limit);
    }

    /**
     * The caller's notifications in this organization for one view, newest first. {@code before} pages back;
     * {@code hasMore} says whether an older page exists. The unread count is always for the bell (not cleared).
     */
    public Inbox list(UUID callerId, UUID organizationId, View view, Instant before, Integer limit) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        int size = limit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, limit));
        List<NotificationRow> rows = notificationRepository.listForRecipient(organizationId, callerId, view, before, size + 1);
        List<NotificationView> items = rows.stream().limit(size).map(NotificationService::toView).toList();
        return new Inbox(items, notificationRepository.countUnread(organizationId, callerId), rows.size() > size);
    }

    @Transactional
    public Inbox markRead(UUID callerId, UUID organizationId, UUID notificationId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        notificationRepository.markRead(organizationId, callerId, notificationId);
        return recent(callerId, organizationId, null, null);
    }

    @Transactional
    public Inbox markAllRead(UUID callerId, UUID organizationId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        notificationRepository.markAllRead(organizationId, callerId);
        return recent(callerId, organizationId, null, null);
    }

    /** Takes one notification off the bell; it stays listed under cleared until the retention purge. */
    @Transactional
    public Inbox clear(UUID callerId, UUID organizationId, UUID notificationId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        notificationRepository.clear(organizationId, callerId, notificationId);
        return recent(callerId, organizationId, null, null);
    }

    @Transactional
    public Inbox clearAll(UUID callerId, UUID organizationId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        notificationRepository.clearAll(organizationId, callerId);
        return recent(callerId, organizationId, null, null);
    }

    private static NotificationView toView(NotificationRow row) {
        return new NotificationView(
                row.id(), row.type(), row.title(), row.body(), row.link(), row.businessId(), row.subjectId(),
                row.createdAt(), row.readAt(), row.clearedAt());
    }

    public record Inbox(List<NotificationView> items, int unreadCount, boolean hasMore) {}

    public record NotificationView(
            UUID id,
            String type,
            String title,
            String body,
            String link,
            UUID businessId,
            UUID subjectId,
            Instant createdAt,
            Instant readAt,
            Instant clearedAt) {}
}
