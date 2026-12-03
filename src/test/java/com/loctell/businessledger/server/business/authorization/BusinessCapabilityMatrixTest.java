package com.loctell.businessledger.server.business.authorization;

import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessCapabilityMatrixTest {

    @Test
    void loggerPresentationOmitsTransferAndReversal() {
        List<String> caps = BusinessCapabilityMatrix.capabilitiesForBusinessRole(BusinessRole.LEDGER_LOGGER);
        assertThat(caps).contains(BusinessCapabilityMatrix.WRITE_LEDGER_ENTRY, BusinessCapabilityMatrix.NAV_NEW_ENTRY);
        assertThat(caps).doesNotContain(BusinessCapabilityMatrix.WRITE_TRANSFER, BusinessCapabilityMatrix.WRITE_REVERSAL);
    }

    @Test
    void selectionUnionUsesOnlyChosenBusinesses() {
        UUID viewerBiz = UUID.randomUUID();
        UUID adminBiz = UUID.randomUUID();
        List<String> merged =
                BusinessCapabilityMatrix.effectiveCapabilitiesForSelection(
                        OrgRole.MEMBER,
                        List.of(),
                        Map.of(
                                viewerBiz,
                                BusinessCapabilityMatrix.capabilitiesForBusinessRole(BusinessRole.LEDGER_VIEWER),
                                adminBiz,
                                BusinessCapabilityMatrix.capabilitiesForBusinessRole(BusinessRole.BUSINESS_ADMIN)),
                        List.of(viewerBiz));
        assertThat(merged).doesNotContain(BusinessCapabilityMatrix.NAV_ADMIN, BusinessCapabilityMatrix.WRITE_TRANSFER);
        assertThat(merged).contains(BusinessCapabilityMatrix.NAV_LEDGERS);
    }
}