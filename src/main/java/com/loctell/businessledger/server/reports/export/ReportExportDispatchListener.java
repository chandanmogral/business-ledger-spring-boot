package com.loctell.businessledger.server.reports.export;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class ReportExportDispatchListener {

    private final ReportExportProcessor processor;
    private final ReportExportProperties properties;

    public ReportExportDispatchListener(ReportExportProcessor processor, ReportExportProperties properties) {
        this.processor = processor;
        this.properties = properties;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onExportReady(ReportExportService.ReportExportReadyEvent event) {
        if (!properties.autoDispatchAfterCommit()) {
            return;
        }
        processor.processSingleJob();
    }
}