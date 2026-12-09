export const CSV_EXPORT_TYPES = ["OVERVIEW", "LEDGER_ACTIVITY", "ORG_ACTIVITY", "ENTRY_SEARCH"] as const;
export type CsvExportType = (typeof CSV_EXPORT_TYPES)[number];

export const EXPORT_STATUSES = ["PENDING", "PROCESSING", "COMPLETED", "FAILED", "EXPIRED"] as const;
export type ExportJobStatus = (typeof EXPORT_STATUSES)[number];

export const EXPORT_ENTRY_EVENTS = [
  "OPENING",
  "INVOICE",
  "RECEIPT",
  "CREDIT_NOTE",
  "BILL",
  "PAYMENT",
  "DEBIT_NOTE",
  "TRANSFER_OUT",
  "TRANSFER_IN",
] as const;

const UUID =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

export type ExportParameters = {
  fromDate?: string;
  toDate?: string;
  ledgerId?: string;
  entryEvent?: string;
  textQuery?: string;
  businessIds?: string[];
};

export type ExportCreateBody = {
  reportType: CsvExportType;
  format: "CSV";
  parameters: ExportParameters;
};

export type ExportJob = {
  id: string;
  reportType: CsvExportType;
  format: "CSV";
  status: ExportJobStatus;
  lastError: string | null;
  rowCount: number | null;
  fileSizeBytes: number | null;
  createdAt: string;
  completedAt: string | null;
  expiresAt: string | null;
};

export function isUuid(value: string): boolean {
  return UUID.test(value);
}

export function exportPollShouldContinue(status: string): boolean {
  return status === "PENDING" || status === "PROCESSING";
}

export function nextExportPollDelayMs(previousDelayMs: number): number {
  return Math.min(8000, previousDelayMs + 1000);
}

export function parseExportCreateBody(input: unknown): { ok: true; body: ExportCreateBody } | { ok: false; error: string } {
  if (!input || typeof input !== "object") {
    return { ok: false, error: "Invalid export request" };
  }
  const record = input as Record<string, unknown>;
  if (record.format === "PDF") {
    return { ok: false, error: "PDF export is not available. Use CSV." };
  }
  if (record.format !== "CSV") {
    return { ok: false, error: "Only CSV exports are available." };
  }
  if (typeof record.reportType !== "string" || !CSV_EXPORT_TYPES.includes(record.reportType as CsvExportType)) {
    return { ok: false, error: "Unsupported export type." };
  }
  const parameters = parseParameters(record.parameters);
  if (!parameters.ok) {
    return parameters;
  }
  const reportType = record.reportType as CsvExportType;
  if (reportType === "LEDGER_ACTIVITY" || reportType === "ORG_ACTIVITY") {
    if (!parameters.value.fromDate || !parameters.value.toDate) {
      return { ok: false, error: "fromDate and toDate are required." };
    }
  }
  if (reportType === "LEDGER_ACTIVITY" && !parameters.value.ledgerId) {
    return { ok: false, error: "A ledger is required for ledger activity export." };
  }
  if (reportType === "ENTRY_SEARCH") {
    const hasFilter = Boolean(
      parameters.value.fromDate ||
        parameters.value.ledgerId ||
        parameters.value.entryEvent ||
        (parameters.value.textQuery && parameters.value.textQuery.length >= 2),
    );
    if (!hasFilter) {
      return { ok: false, error: "Entry search export needs a date, ledger, event, or search text." };
    }
  }
  return { ok: true, body: { reportType, format: "CSV", parameters: parameters.value } };
}

function parseParameters(
  input: unknown,
): { ok: true; value: ExportParameters } | { ok: false; error: string } {
  if (input == null) {
    return { ok: true, value: {} };
  }
  if (typeof input !== "object") {
    return { ok: false, error: "Invalid export parameters." };
  }
  const record = input as Record<string, unknown>;
  const allowed = ["fromDate", "toDate", "ledgerId", "entryEvent", "textQuery", "businessIds"];
  for (const key of Object.keys(record)) {
    if (!allowed.includes(key)) {
      return { ok: false, error: "Unsupported export parameter." };
    }
  }
  const value: ExportParameters = {};
  if (record.fromDate != null) {
    if (typeof record.fromDate !== "string" || !ISO_DATE.test(record.fromDate)) {
      return { ok: false, error: "Invalid fromDate." };
    }
    value.fromDate = record.fromDate;
  }
  if (record.toDate != null) {
    if (typeof record.toDate !== "string" || !ISO_DATE.test(record.toDate)) {
      return { ok: false, error: "Invalid toDate." };
    }
    value.toDate = record.toDate;
  }
  if (value.fromDate && value.toDate && value.fromDate > value.toDate) {
    return { ok: false, error: "fromDate must be on or before toDate." };
  }
  if (record.ledgerId != null) {
    if (typeof record.ledgerId !== "string" || !isUuid(record.ledgerId)) {
      return { ok: false, error: "Invalid ledger." };
    }
    value.ledgerId = record.ledgerId;
  }
  if (record.entryEvent != null && record.entryEvent !== "") {
    if (typeof record.entryEvent !== "string" || !EXPORT_ENTRY_EVENTS.includes(record.entryEvent as (typeof EXPORT_ENTRY_EVENTS)[number])) {
      return { ok: false, error: "Unsupported event type." };
    }
    value.entryEvent = record.entryEvent;
  }
  if (record.textQuery != null && record.textQuery !== "") {
    if (typeof record.textQuery !== "string" || record.textQuery.trim().length < 2 || record.textQuery.trim().length > 200) {
      return { ok: false, error: "Search text must be 2 to 200 characters." };
    }
    value.textQuery = record.textQuery.trim();
  }
  if (record.businessIds != null) {
    if (!Array.isArray(record.businessIds) || record.businessIds.length > 100) {
      return { ok: false, error: "Invalid business scope." };
    }
    const ids: string[] = [];
    for (const businessId of record.businessIds) {
      if (typeof businessId !== "string" || !isUuid(businessId) || ids.includes(businessId)) {
        return { ok: false, error: "Invalid business scope." };
      }
      ids.push(businessId);
    }
    if (ids.length > 0) {
      value.businessIds = [...ids].sort();
    }
  }
  return { ok: true, value };
}

export function canonicalExportBody(body: ExportCreateBody): string {
  return JSON.stringify({
    reportType: body.reportType,
    format: body.format,
    parameters: {
      fromDate: body.parameters.fromDate ?? null,
      toDate: body.parameters.toDate ?? null,
      ledgerId: body.parameters.ledgerId ?? null,
      entryEvent: body.parameters.entryEvent ?? null,
      textQuery: body.parameters.textQuery ?? null,
      businessIds: body.parameters.businessIds ? [...body.parameters.businessIds].sort() : null,
    },
  });
}

export type ExportFieldSupport = {
  dateRange: boolean;
  ledger: boolean;
  ledgerRequired: boolean;
  entryEvent: boolean;
  textQuery: boolean;
};

export function exportFieldSupport(reportType: CsvExportType): ExportFieldSupport {
  switch (reportType) {
    case "OVERVIEW":
      return { dateRange: false, ledger: false, ledgerRequired: false, entryEvent: false, textQuery: false };
    case "LEDGER_ACTIVITY":
      return { dateRange: true, ledger: true, ledgerRequired: true, entryEvent: true, textQuery: false };
    case "ORG_ACTIVITY":
      return { dateRange: true, ledger: false, ledgerRequired: false, entryEvent: false, textQuery: false };
    case "ENTRY_SEARCH":
      return { dateRange: true, ledger: true, ledgerRequired: false, entryEvent: true, textQuery: true };
  }
}

export function availableExportTypes(isOrgAdmin: boolean): Array<{ value: CsvExportType; label: string }> {
  const options: Array<{ value: CsvExportType; label: string }> = [
    { value: "OVERVIEW", label: "Overview balances" },
    { value: "LEDGER_ACTIVITY", label: "Ledger activity" },
  ];
  if (isOrgAdmin) {
    options.push({ value: "ORG_ACTIVITY", label: "Organization activity" });
  }
  options.push({ value: "ENTRY_SEARCH", label: "Entry search" });
  return options;
}

export function buildExportCreateBody(input: {
  reportType: CsvExportType;
  fromDate: string;
  toDate: string;
  ledgerId: string;
  entryEvent: string;
  textQuery: string;
  businessIds: string[];
}): ExportCreateBody {
  const support = exportFieldSupport(input.reportType);
  const parameters: ExportParameters = {};
  if (support.dateRange) {
    if (input.fromDate) parameters.fromDate = input.fromDate;
    if (input.toDate) parameters.toDate = input.toDate;
  }
  if (support.ledger && input.ledgerId) {
    parameters.ledgerId = input.ledgerId;
  }
  if (support.entryEvent && input.entryEvent) {
    parameters.entryEvent = input.entryEvent;
  }
  if (support.textQuery && input.textQuery.trim()) {
    parameters.textQuery = input.textQuery.trim();
  }
  if (input.businessIds.length > 0) {
    parameters.businessIds = [...input.businessIds].sort();
  }
  return { reportType: input.reportType, format: "CSV", parameters };
}
