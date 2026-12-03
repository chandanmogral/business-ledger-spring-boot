import { isIsoDateOnly, validateDateRange } from "../dates";

export const ENTRY_SEARCH_MIN_QUERY = 2;
export const DEFAULT_PAGE_SIZE = 25;
export const MAX_PAGE_SIZE = 100;

export type ActivityFilterState = {
  fromDate: string;
  toDate: string;
  ledgerId: string;
  entryEvent: string;
  q: string;
  page: number;
  size: number;
};

export function parseActivityFilters(searchParams: URLSearchParams): ActivityFilterState {
  const page = Math.max(0, Number(searchParams.get("page") ?? "0") || 0);
  const size = Math.min(
    MAX_PAGE_SIZE,
    Math.max(1, Number(searchParams.get("size") ?? String(DEFAULT_PAGE_SIZE)) || DEFAULT_PAGE_SIZE),
  );
  return {
    fromDate: searchParams.get("fromDate") ?? "",
    toDate: searchParams.get("toDate") ?? "",
    ledgerId: searchParams.get("ledgerId") ?? "",
    entryEvent: searchParams.get("entryEvent") ?? "",
    q: searchParams.get("q") ?? "",
    page,
    size,
  };
}

export function validateActivityFilters(state: ActivityFilterState): string | null {
  if (state.fromDate && !isIsoDateOnly(state.fromDate)) {
    return "Invalid from date.";
  }
  if (state.toDate && !isIsoDateOnly(state.toDate)) {
    return "Invalid to date.";
  }
  if (state.fromDate && state.toDate) {
    const rangeError = validateDateRange(state.fromDate, state.toDate);
    if (rangeError) {
      return rangeError;
    }
  }
  if (state.q.trim().length === 1) {
    return `Search text must be at least ${ENTRY_SEARCH_MIN_QUERY} characters.`;
  }
  const hasDateRange = Boolean(state.fromDate && state.toDate);
  const hasOther =
    Boolean(state.ledgerId) || Boolean(state.entryEvent) || state.q.trim().length >= ENTRY_SEARCH_MIN_QUERY;
  if (!hasDateRange && !hasOther) {
    return "Add a date range, ledger, event type, or search text.";
  }
  return null;
}

export function activityFiltersToQuery(state: ActivityFilterState): URLSearchParams {
  const params = new URLSearchParams();
  if (state.fromDate) params.set("fromDate", state.fromDate);
  if (state.toDate) params.set("toDate", state.toDate);
  if (state.ledgerId) params.set("ledgerId", state.ledgerId);
  if (state.entryEvent) params.set("entryEvent", state.entryEvent);
  if (state.q.trim()) params.set("q", state.q.trim());
  if (state.page > 0) params.set("page", String(state.page));
  if (state.size !== DEFAULT_PAGE_SIZE) params.set("size", String(state.size));
  return params;
}