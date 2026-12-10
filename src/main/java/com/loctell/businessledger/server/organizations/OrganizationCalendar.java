package com.loctell.businessledger.server.organizations;

import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.reports.OrganizationTimezoneSupport;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The organization's calendar date "now", in its configured time zone. Reversal entries are dated
 * with this (Phase 4 decision), not with the original entry's date and not with the server's zone.
 */
@Component
public class OrganizationCalendar {

    private final OrganizationRepository organizationRepository;
    private final Clock clock;

    public OrganizationCalendar(OrganizationRepository organizationRepository) {
        this.organizationRepository = organizationRepository;
        this.clock = Clock.systemUTC();
    }

    public LocalDate today(UUID organizationId) {
        String timezone = organizationRepository.findTimezoneOrDefault(organizationId);
        return LocalDate.now(clock.withZone(OrganizationTimezoneSupport.parseZoneId(timezone)));
    }
}
