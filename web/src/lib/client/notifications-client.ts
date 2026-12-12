import { getCsrfToken } from "./session-client";

/** One notification from the inbox (ADR-0005). */
export type AppNotification = {
  id: string;
  type: string;
  title: string;
  body: string | null;
  link: string | null;
  businessId: string | null;
  subjectId: string | null;
  createdAt: string;
  readAt: string | null;
  clearedAt: string | null;
};

export type NotificationInbox = { items: AppNotification[]; unreadCount: number; hasMore: boolean };

/** active: not cleared (the bell); cleared: cleared only; all: both. */
export type NotificationView = "active" | "cleared" | "all";

export type NotificationResult = { ok: true; data: NotificationInbox } | { ok: false; status: number };

function withOrg(path: string, organizationId: string, extra?: Record<string, string>): string {
  const params = new URLSearchParams({ org: organizationId, ...extra });
  return `${path}?${params.toString()}`;
}

async function parse(response: Response): Promise<NotificationResult> {
  if (!response.ok) {
    return { ok: false, status: response.status };
  }
  const body = (await response.json().catch(() => null)) as NotificationInbox | null;
  if (!body || !Array.isArray(body.items) || typeof body.unreadCount !== "number") {
    return { ok: false, status: 502 };
  }
  return { ok: true, data: { ...body, hasMore: body.hasMore === true } };
}

/**
 * Notifications in the organization, newest first. The bell uses the default (active, latest page); the older and
 * cleared page passes a view and `before` (the oldest createdAt it has) to load the next page.
 */
export async function getNotifications(
  organizationId: string,
  options: { view?: NotificationView; before?: string; limit?: number } = {},
): Promise<NotificationResult> {
  const extra: Record<string, string> = {};
  if (options.view) extra.view = options.view;
  if (options.before) extra.before = options.before;
  if (options.limit) extra.limit = String(options.limit);
  try {
    return await parse(
      await fetch(withOrg("/api/bff/notifications", organizationId, extra), {
        credentials: "same-origin",
        cache: "no-store",
      }),
    );
  } catch {
    return { ok: false, status: 0 };
  }
}

async function post(path: string, organizationId: string): Promise<NotificationResult> {
  const csrf = getCsrfToken();
  if (!csrf) {
    return { ok: false, status: 0 };
  }
  try {
    return await parse(
      await fetch(withOrg(path, organizationId), {
        method: "POST",
        credentials: "same-origin",
        headers: { "X-CSRF-Token": csrf },
      }),
    );
  } catch {
    return { ok: false, status: 0 };
  }
}

export function markNotificationRead(organizationId: string, notificationId: string): Promise<NotificationResult> {
  return post(`/api/bff/notifications/${encodeURIComponent(notificationId)}/read`, organizationId);
}

export function markAllNotificationsRead(organizationId: string): Promise<NotificationResult> {
  return post("/api/bff/notifications/read-all", organizationId);
}

/** Takes one notification off the bell (and marks it read). It stays on the older and cleared page. */
export function clearNotification(organizationId: string, notificationId: string): Promise<NotificationResult> {
  return post(`/api/bff/notifications/${encodeURIComponent(notificationId)}/clear`, organizationId);
}

export function clearAllNotifications(organizationId: string): Promise<NotificationResult> {
  return post("/api/bff/notifications/clear-all", organizationId);
}

/**
 * Fired on window when notifications change, so the bell and the Notifications page stay in step. `detail` names who
 * changed them, so the sender can ignore its own event.
 */
export const NOTIFICATIONS_CHANGED_EVENT = "bl:notifications-changed";

export type NotificationsChangedSource = "bell" | "page";

export function announceNotificationsChanged(source: NotificationsChangedSource): void {
  window.dispatchEvent(new CustomEvent<NotificationsChangedSource>(NOTIFICATIONS_CHANGED_EVENT, { detail: source }));
}

/** Subscribes to changes made by the other side; returns the unsubscribe function. */
export function onNotificationsChanged(self: NotificationsChangedSource, listener: () => void): () => void {
  function handle(event: Event) {
    if ((event as CustomEvent<NotificationsChangedSource>).detail !== self) listener();
  }
  window.addEventListener(NOTIFICATIONS_CHANGED_EVENT, handle);
  return () => window.removeEventListener(NOTIFICATIONS_CHANGED_EVENT, handle);
}

/** The older and cleared notifications page, with the organization scope kept. */
export function notificationsPageHref(organizationId: string): string {
  return withOrg("/notifications", organizationId);
}

/** "just now", "5 min ago", "3 h ago", "2 d ago", else the date. */
export function relativeTime(iso: string, now: Date = new Date()): string {
  const then = new Date(iso);
  const seconds = Math.max(0, Math.round((now.getTime() - then.getTime()) / 1000));
  if (seconds < 60) return "just now";
  const minutes = Math.round(seconds / 60);
  if (minutes < 60) return `${minutes} min ago`;
  const hours = Math.round(minutes / 60);
  if (hours < 24) return `${hours} h ago`;
  const days = Math.round(hours / 24);
  if (days < 7) return `${days} d ago`;
  return then.toLocaleDateString("en-IN", { day: "numeric", month: "short", year: "numeric" });
}

/** A notification's link with the organization scope kept, or null for none. Only in-app paths are followed. */
export function notificationHref(link: string | null, organizationId: string): string | null {
  if (!link || !link.startsWith("/") || link.startsWith("//")) {
    return null;
  }
  const [path, search = ""] = link.split("?");
  const params = new URLSearchParams(search);
  params.set("org", organizationId);
  return `${path}?${params.toString()}`;
}
