import type { ScopeSelection } from "@/lib/access-context-shared";
import type { Submission, SubmissionList } from "@/lib/approvals/types";
import { scopeQuery } from "./financial-fetch";
import { getCsrfToken } from "./session-client";

export type ApprovalResult<T> = { ok: true; data: T } | { ok: false; status: number; code?: string; message?: string };

function withScope(path: string, scope: ScopeSelection): string {
  const [pathname, search = ""] = path.split("?");
  const merged = new URLSearchParams(search);
  for (const [key, value] of scopeQuery(scope)) {
    merged.set(key, value);
  }
  return merged.size ? `${pathname}?${merged.toString()}` : pathname;
}

async function parse<T>(response: Response): Promise<ApprovalResult<T>> {
  const body = (await response.json().catch(() => null)) as (T & { code?: unknown; message?: unknown }) | null;
  if (response.ok) {
    return { ok: true, data: body as T };
  }
  return {
    ok: false,
    status: response.status,
    code: typeof body?.code === "string" ? body.code : undefined,
    message: typeof body?.message === "string" ? body.message : undefined,
  };
}

export async function getApprovals<T = SubmissionList>(path: string, scope: ScopeSelection): Promise<ApprovalResult<T>> {
  try {
    return await parse<T>(await fetch(withScope(path, scope), { credentials: "same-origin", cache: "no-store" }));
  } catch {
    return { ok: false, status: 0 };
  }
}

/** Act on one held entry. A send-back (request-changes) and a rejection need a note. */
export type SubmissionAction = "approve" | "reject" | "withdraw" | "request-changes" | "review";

export async function decideSubmission(
  submissionId: string,
  action: SubmissionAction,
  scope: ScopeSelection,
  note?: string,
): Promise<ApprovalResult<Submission>> {
  const csrf = getCsrfToken();
  if (!csrf) {
    return { ok: false, status: 0, message: "Refresh the page and try again." };
  }
  try {
    return await parse<Submission>(
      await fetch(withScope(`/api/bff/approvals/submissions/${submissionId}/${action}`, scope), {
        method: "POST",
        credentials: "same-origin",
        headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
        body: JSON.stringify(action === "withdraw" ? {} : { note: note?.trim() || null }),
      }),
    );
  } catch {
    return { ok: false, status: 0 };
  }
}

/** A plain-language message for a failed approvals request. */
export function approvalFailureText(result: { status: number; message?: string }, fallback: string): string {
  if (result.message) {
    return result.message.endsWith(".") ? result.message : `${result.message}.`;
  }
  if (result.status === 401) return "Your session has ended. Sign in again.";
  if (result.status === 403) return "You are not allowed to do this.";
  if (result.status === 404) return "This entry is not available to you.";
  if (result.status === 0) return "The server could not be reached. Nothing was changed; try again.";
  return fallback;
}

export type ResubmitInput = {
  revision: number;
  amountPaise: string;
  entryDate: string;
  description: string;
  reference: string | null;
  note: string | null;
};

/** The submitter resends an entry that was sent back, with its corrected details. */
export async function resubmitSubmission(
  submissionId: string,
  input: ResubmitInput,
  scope: ScopeSelection,
): Promise<ApprovalResult<Submission>> {
  const csrf = getCsrfToken();
  if (!csrf) {
    return { ok: false, status: 0, message: "Refresh the page and try again." };
  }
  try {
    return await parse<Submission>(
      await fetch(withScope(`/api/bff/approvals/submissions/${submissionId}/resubmit`, scope), {
        method: "POST",
        credentials: "same-origin",
        headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
        body: JSON.stringify(input),
      }),
    );
  } catch {
    return { ok: false, status: 0 };
  }
}
