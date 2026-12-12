"use client";

import { useCallback, useEffect, useId, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import {
  clearAllNotifications,
  clearNotification,
  getNotifications,
  markAllNotificationsRead,
  markNotificationRead,
  notificationHref,
  announceNotificationsChanged,
  notificationsPageHref,
  onNotificationsChanged,
  relativeTime,
  type AppNotification,
} from "@/lib/client/notifications-client";
import { BellIcon } from "./icons";
import styles from "./NotificationBell.module.css";

type Props = {
  /** The organization in scope; no bell without one (platform-only sessions). */
  organizationId: string | null;
  scopeStatus: "ok" | "forbidden" | "loading";
};

/**
 * Header bell with the unread count, and a panel of recent notifications (ADR-0005). Loads on page load, when the
 * organization changes, and each time the panel opens. Nothing streams.
 */
export function NotificationBell({ organizationId, scopeStatus }: Props) {
  const router = useRouter();
  const panelId = useId();
  const wrapperRef = useRef<HTMLDivElement>(null);
  const buttonRef = useRef<HTMLButtonElement>(null);
  const [open, setOpen] = useState(false);
  const [items, setItems] = useState<AppNotification[] | null>(null);
  const [unread, setUnread] = useState(0);
  const [failed, setFailed] = useState(false);

  const apply = useCallback((result: Awaited<ReturnType<typeof getNotifications>>) => {
    if (result.ok) {
      setItems(result.data.items);
      setUnread(result.data.unreadCount);
      setFailed(false);
    } else {
      setFailed(true);
      setItems((current) => current ?? []);
    }
  }, []);

  const load = useCallback(async () => {
    if (!organizationId) return;
    apply(await getNotifications(organizationId));
  }, [organizationId, apply]);

  useEffect(() => {
    // The shell remounts the bell per organization (key), so there is no earlier organization's state to clear.
    if (scopeStatus !== "ok" || !organizationId) return;
    let cancelled = false;
    void getNotifications(organizationId).then((result) => {
      if (!cancelled) apply(result);
    });
    return () => {
      cancelled = true;
    };
  }, [scopeStatus, organizationId, apply]);

  // Another part of the page (the Notifications page) changed a notification: reload the count.
  useEffect(() => onNotificationsChanged("bell", () => void load()), [load]);

  useEffect(() => {
    if (!open) return;
    function onPointer(event: PointerEvent) {
      if (wrapperRef.current && !wrapperRef.current.contains(event.target as Node)) setOpen(false);
    }
    function onKey(event: KeyboardEvent) {
      if (event.key === "Escape") {
        setOpen(false);
        buttonRef.current?.focus();
      }
    }
    document.addEventListener("pointerdown", onPointer);
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("pointerdown", onPointer);
      document.removeEventListener("keydown", onKey);
    };
  }, [open]);

  if (!organizationId) {
    return null;
  }

  function toggle() {
    const next = !open;
    setOpen(next);
    if (next) void load();
  }

  async function openItem(item: AppNotification) {
    if (!organizationId) return;
    if (!item.readAt) {
      const result = await markNotificationRead(organizationId, item.id);
      if (result.ok) {
        setItems(result.data.items);
        setUnread(result.data.unreadCount);
      }
    }
    const href = notificationHref(item.link, organizationId);
    if (href) {
      setOpen(false);
      router.push(href);
    }
  }

  async function readAll() {
    if (!organizationId) return;
    const result = await markAllNotificationsRead(organizationId);
    if (result.ok) {
      setItems(result.data.items);
      setUnread(result.data.unreadCount);
      announceNotificationsChanged("bell");
    }
  }

  async function clearOne(item: AppNotification) {
    if (!organizationId) return;
    // Take it off the list straight away; the server's answer then replaces the list.
    setItems((current) => current?.filter((row) => row.id !== item.id) ?? current);
    if (!item.readAt) setUnread((count) => Math.max(0, count - 1));
    const result = await clearNotification(organizationId, item.id);
    apply(result);
    if (result.ok) announceNotificationsChanged("bell");
  }

  async function clearAll() {
    if (!organizationId) return;
    const result = await clearAllNotifications(organizationId);
    apply(result);
    if (result.ok) announceNotificationsChanged("bell");
  }

  function openPage() {
    if (!organizationId) return;
    setOpen(false);
    router.push(notificationsPageHref(organizationId));
  }

  const label = unread > 0 ? `Notifications, ${unread} unread` : "Notifications";

  return (
    <div className={styles.wrapper} ref={wrapperRef}>
      <button
        ref={buttonRef}
        type="button"
        className={styles.bell}
        aria-label={label}
        aria-expanded={open}
        aria-controls={panelId}
        onClick={toggle}
      >
        <BellIcon />
        {unread > 0 ? (
          <span className={styles.badge} aria-hidden="true">
            {unread > 99 ? "99+" : unread}
          </span>
        ) : null}
      </button>
      {open ? (
        <div id={panelId} className={styles.panel} role="dialog" aria-label="Notifications">
          <header className={styles.panelHeader}>
            <h2 className={styles.panelTitle}>Notifications</h2>
            <span className={styles.headerActions}>
              {unread > 0 ? (
                <button type="button" className={styles.readAll} onClick={() => void readAll()}>
                  Mark all read
                </button>
              ) : null}
              {items !== null && items.length > 0 ? (
                <button type="button" className={styles.readAll} onClick={() => void clearAll()}>
                  Clear all
                </button>
              ) : null}
            </span>
          </header>
          {failed ? <p className={styles.state}>Notifications could not be loaded. Try again shortly.</p> : null}
          {items === null && !failed ? <p className={styles.state}>Loading…</p> : null}
          {items !== null && items.length === 0 && !failed ? (
            <p className={styles.state}>You&apos;re all caught up.</p>
          ) : null}
          {items !== null && items.length > 0 ? (
            <ul className={styles.list}>
              {items.map((item) => (
                <li key={item.id} className={item.readAt ? styles.row : `${styles.row} ${styles.unread}`}>
                  <button
                    type="button"
                    className={styles.item}
                    onClick={() => void openItem(item)}
                  >
                    <span className={styles.dot} aria-hidden="true" />
                    <span className={styles.text}>
                      <span className={styles.itemTitle}>{item.title}</span>
                      {item.body ? <span className={styles.itemBody}>{item.body}</span> : null}
                      <time className={styles.time} dateTime={item.createdAt} title={new Date(item.createdAt).toLocaleString("en-IN")}>
                        {relativeTime(item.createdAt)}
                      </time>
                    </span>
                    {!item.readAt ? <span className="bl-sr-only">Unread.</span> : null}
                  </button>
                  <button
                    type="button"
                    className={styles.clear}
                    aria-label={`Clear: ${item.title}`}
                    title="Clear"
                    onClick={() => void clearOne(item)}
                  >
                    <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true" fill="none">
                      <path d="M6 6l12 12M18 6L6 18" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" />
                    </svg>
                  </button>
                </li>
              ))}
            </ul>
          ) : null}
          <footer className={styles.panelFooter}>
            <button type="button" className={styles.footerLink} onClick={openPage}>
              View older and cleared notifications
            </button>
          </footer>
        </div>
      ) : null}
    </div>
  );
}
