package com.loctell.businessledger.server.organizations.persistence;

import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;

import java.util.UUID;

public record MembershipRow(
        UUID id,
        UUID organizationId,
        String organizationName,
        String organizationSlug,
        String organizationStatus,
        UUID userId,
        OrgRole orgRole,
        MembershipStatus membershipStatus) {}