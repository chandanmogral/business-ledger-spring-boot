package com.loctell.businessledger.server.organizations.invitations.domain;

import com.loctell.businessledger.server.organizations.domain.OrgRole;

import java.time.Instant;
import java.util.UUID;

public record OrganizationInvitation(
        UUID id,
        UUID organizationId,
        String inviteeEmail,
        String inviteeDisplayName,
        OrgRole proposedOrgRole,
        UUID inviterUserId,
        byte[] tokenHash,
        InvitationStatus status,
        Instant expiresAt,
        Instant acceptedAt,
        UUID acceptedUserId,
        Instant revokedAt,
        UUID revokedByUserId,
        Instant createdAt,
        Instant updatedAt) {

    public boolean isUsable() {
        return status == InvitationStatus.PENDING && expiresAt.isAfter(Instant.now());
    }
}