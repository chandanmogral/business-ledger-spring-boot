"use client";

import { clearPasswordReminderSkip } from "@/lib/auth/password-reminder";
import { clearAllAdminCreateAttempts } from "./admin-create-attempt";
import { clearAllExportCreateAttempts } from "@/lib/reports/export-attempt";

let csrfTokenMemory: string | null = null;

type ClientRouter = { push: (href: string) => void; refresh: () => void };

export function rememberCsrfToken(token: string): void {
  csrfTokenMemory = token;
}

export function getCsrfToken(): string | null {
  return csrfTokenMemory;
}

export function clearCsrfToken(): void {
  csrfTokenMemory = null;
}

export async function signOut(router: ClientRouter): Promise<void> {
  const csrf = getCsrfToken();
  await fetch("/api/bff/auth/logout", {
    method: "POST",
    credentials: "same-origin",
    headers: csrf ? { "X-CSRF-Token": csrf } : {},
  });
  clearCsrfToken();
  clearPasswordReminderSkip(window.sessionStorage);
  clearAllAdminCreateAttempts(window.sessionStorage);
  clearAllExportCreateAttempts(window.sessionStorage);
  router.push("/sign-in");
  router.refresh();
}