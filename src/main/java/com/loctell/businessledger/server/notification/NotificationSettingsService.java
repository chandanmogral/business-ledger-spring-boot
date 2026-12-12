package com.loctell.businessledger.server.notification;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.notification.domain.NotificationType;
import com.loctell.businessledger.server.notification.persistence.NotificationSettingRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Organization notification switches on the Settings page (ADR-0005). Organization admins only; changes are audited. */
@Service
public class NotificationSettingsService {

    private final AuthorizationService authorizationService;
    private final NotificationSettingRepository settingRepository;
    private final AuditEventRepository auditEventRepository;

    public NotificationSettingsService(
            AuthorizationService authorizationService,
            NotificationSettingRepository settingRepository,
            AuditEventRepository auditEventRepository) {
        this.authorizationService = authorizationService;
        this.settingRepository = settingRepository;
        this.auditEventRepository = auditEventRepository;
    }

    public SettingsView get(UUID callerId, UUID organizationId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        return view(organizationId);
    }

    /**
     * Applies the master switch when present, and each listed type. An unknown type name is refused before anything
     * changes.
     */
    @Transactional
    public SettingsView update(UUID callerId, UUID organizationId, Boolean enabled, Map<String, Boolean> types) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        List<Map.Entry<NotificationType, Boolean>> typeChanges = new ArrayList<>();
        if (types != null) {
            for (Map.Entry<String, Boolean> entry : types.entrySet()) {
                NotificationType type = NotificationType.parse(entry.getKey())
                        .filter(NotificationType::switchable)
                        .orElseThrow(() -> LedgerValidationException.badRequest("Unknown notification type"));
                if (entry.getValue() == null) {
                    throw LedgerValidationException.badRequest("Notification type value is required");
                }
                typeChanges.add(Map.entry(type, entry.getValue()));
            }
        }
        if (enabled != null) {
            boolean before = settingRepository.isEnabled(organizationId);
            if (before != enabled) {
                settingRepository.saveEnabled(organizationId, enabled, callerId);
                auditEventRepository.recordWithDetail(
                        callerId, organizationId, "ORGANIZATION_NOTIFICATIONS_UPDATED", "organization",
                        organizationId.toString(), "notificationsEnabled", before + "->" + enabled);
            }
        }
        for (Map.Entry<NotificationType, Boolean> change : typeChanges) {
            boolean before = settingRepository.isTypeEnabled(organizationId, change.getKey());
            if (before != change.getValue()) {
                settingRepository.saveType(organizationId, change.getKey(), change.getValue(), callerId);
                auditEventRepository.recordWithDetail(
                        callerId, organizationId, "ORGANIZATION_NOTIFICATION_TYPE_UPDATED", "organization",
                        organizationId.toString(), change.getKey().name(), before + "->" + change.getValue());
            }
        }
        return view(organizationId);
    }

    private SettingsView view(UUID organizationId) {
        Map<NotificationType, Boolean> settings = settingRepository.typeSettings(organizationId);
        List<TypeSetting> types = settings.entrySet().stream()
                .map(e -> new TypeSetting(e.getKey().name(), e.getValue(), e.getKey().enabledByDefault()))
                .toList();
        return new SettingsView(settingRepository.isEnabled(organizationId), types);
    }

    public record SettingsView(boolean enabled, List<TypeSetting> types) {}

    public record TypeSetting(String type, boolean enabled, boolean enabledByDefault) {}
}
