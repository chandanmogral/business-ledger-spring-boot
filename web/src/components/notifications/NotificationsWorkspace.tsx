"use client";

import { useCallback, useEffect, useState } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { EmptyState } from "@/components/ui/EmptyState";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import {
  announceNotificationsChanged,
  clearNotification,
  getNotifications,
  markNotificationRead,
  notificationHref,
  onNotificationsChanged,
  relativeTime,
  type AppNotification,
} from "@/lib/client/notifications-client";
import styles from "./NotificationsWorkspace.module.css";

const PAGE_SIZE = 25;

type Tab = "all" | "cleared";

/**
 * Every notification the caller still has (ADR-0005): the ones on the bell, older ones past the bell's first page,
 * and the ones they cleared. Newest first, a page at a time.
 */
export function NotificationsWorkspace() {
  const { organizationId, scopeStatus } = useShellScope();
  const searchParams = useSearchParams();
  const router = useRouter();
  const tab: Tab = searchParams.get("view") === "cleared" ? "cleared" : "all";

  const [items, setItems] = useState<AppNotification[] | null>(null);
  const [hasMore, setHasMore] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // Bumped when the bell clears or reads notifications, so this list reloads its first page.
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => onNotificationsChanged("page", () => setReloadKey((key) => key + 1)), []);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) return;
    let cancelled = false;
    void getNotifications(organizationId, { view: tab, limit: PAGE_SIZE }).then((result) => {
      if (cancelled) return;
      if (result.ok) {
        setItems(result.data.items);
        setHasMore(result.data.hasMore);
        setError(null);
      } else {
        setItems([]);
        setHasMore(false);
        setError("Notifications could not be loaded. Try again shortly.");
      }
    });
    return () => {
      cancelled = true;
    };
  }, [scopeStatus, organizationId, tab, reloadKey]);

  const loadOlder = useCallback(async () => {
    if (!organizationId || !items || items.length === 0) return;
    setLoadingMore(true);
    const result = await getNotifications(organizationId, {
      view: tab,
      limit: PAGE_SIZE,
      before: items[items.length - 1].createdAt,
    });
    setLoadingMore(false);
    if (result.ok) {
      setItems([...items, ...result.data.items.filter((row) => !items.some((have) => have.id === row.id))]);
      setHasMore(result.data.hasMore);
    } else {
      setError("Older notifications could not be loaded. Try again.");
    }
  }, [organizationId, items, tab]);

  function selectTab(next: Tab) {
    const params = new URLSearchParams(searchParams.toString());
    if (next === "cleared") params.set("view", "cleared");
    else params.delete("view");
    setItems(null);
    router.replace(`/notifications?${params.toString()}`);
  }

  async function open(item: AppNotification) {
    if (!organizationId) return;
    if (!item.readAt) {
      void markNotificationRead(organizationId, item.id).then(() => announceNotificationsChanged("page"));
    }
    const href = notificationHref(item.link, organizationId);
    if (href) router.push(href);
  }

  async function clear(item: AppNotification) {
    if (!organizationId) return;
    const result = await clearNotification(organizationId, item.id);
    if (!result.ok) {
      setError("That notification was not cleared. Try again.");
      return;
    }
    announceNotificationsChanged("page");
    const now = new Date().toISOString();
    setItems((rows) =>
      rows?.map((row) => (row.id === item.id ? { ...row, clearedAt: now, readAt: row.readAt ?? now } : row)) ?? rows,
    );
  }

  if (scopeStatus === "forbidden") {
    return <EmptyState title="No access" description="Choose an organization you belong to." />;
  }

  return (
    <div className={styles.page}>
      <header className={styles.header}>
        <div>
          <h1 className={styles.heading}>Notifications</h1>
          <p className={styles.subheading}>
            Everything sent to you in this organization, newest first, including notifications you cleared from the
            bell. Notifications are kept for 90 days.
          </p>
        </div>
        <div className={styles.tabs} role="tablist" aria-label="Notification views">
          <button
            type="button"
            role="tab"
            aria-selected={tab === "all"}
            className={tab === "all" ? styles.tabActive : styles.tab}
            onClick={() => selectTab("all")}
          >
            All
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={tab === "cleared"}
            className={tab === "cleared" ? styles.tabActive : styles.tab}
            onClick={() => selectTab("cleared")}
          >
            Cleared
          </button>
        </div>
      </header>

      {error ? (
        <p className={styles.error} role="alert">
          {error}
        </p>
      ) : null}
      {items === null ? <p className={styles.muted}>Loading notifications…</p> : null}
      {items !== null && items.length === 0 && !error ? (
        <EmptyState
          title={tab === "cleared" ? "Nothing cleared" : "No notifications"}
          description={
            tab === "cleared"
              ? "Notifications you clear from the bell show up here."
              : "When something needs you, it shows up here and under the bell."
          }
        />
      ) : null}

      {items !== null && items.length > 0 ? (
        <ul className={styles.list}>
          {items.map((item) => (
            <li key={item.id} className={item.readAt ? styles.card : `${styles.card} ${styles.unread}`}>
              <button type="button" className={styles.main} onClick={() => void open(item)}>
                <span className={styles.title}>{item.title}</span>
                {item.body ? <span className={styles.body}>{item.body}</span> : null}
                <span className={styles.meta}>
                  <time dateTime={item.createdAt} title={new Date(item.createdAt).toLocaleString("en-IN")}>
                    {relativeTime(item.createdAt)}
                  </time>
                  {item.clearedAt ? <span className={styles.pill}>Cleared</span> : null}
                  {!item.readAt ? <span className={`${styles.pill} ${styles.pillUnread}`}>Unread</span> : null}
                </span>
              </button>
              {!item.clearedAt ? (
                <button type="button" className={styles.clearButton} onClick={() => void clear(item)}>
                  Clear
                </button>
              ) : null}
            </li>
          ))}
        </ul>
      ) : null}

      {hasMore ? (
        <div className={styles.more}>
          <button type="button" className={styles.moreButton} disabled={loadingMore} onClick={() => void loadOlder()}>
            {loadingMore ? "Loading…" : "Load older notifications"}
          </button>
        </div>
      ) : null}
    </div>
  );
}
