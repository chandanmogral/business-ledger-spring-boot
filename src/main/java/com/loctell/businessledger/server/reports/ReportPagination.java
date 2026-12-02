package com.loctell.businessledger.server.reports;

import com.loctell.businessledger.server.ledger.LedgerValidationException;

public final class ReportPagination {

    public static final int DEFAULT_PAGE_SIZE = 25;
    public static final int MAX_PAGE_SIZE = 100;

    private ReportPagination() {}

    public record PageRequest(int page, int size) {
        public int offset() {
            return page * size;
        }
    }

    public static PageRequest validate(int page, int size) {
        if (page < 0) {
            throw LedgerValidationException.badRequest("page must be zero or positive");
        }
        int effectiveSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        return new PageRequest(page, effectiveSize);
    }
}