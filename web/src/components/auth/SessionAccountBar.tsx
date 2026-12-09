"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useMemo } from "react";
import { getCsrfToken, rememberCsrfToken, signOut } from "@/lib/client/session-client";
import styles from "./SessionAccountBar.module.css";

type SessionAccountBarProps = {
  displayName: string;
  loginEmail: string;
  idleExpiresAt: string;
  absoluteExpiresAt: string;
  platform?: boolean;
};

export function SessionAccountBar(props: SessionAccountBarProps) {
  const router = useRouter();
  const initials = useMemo(() => nameInitials(props.displayName), [props.displayName]);

  const pingActivity = useCallback(() => {
    const csrf = getCsrfToken();
    if (!csrf) {
      return;
    }
    void fetch("/api/bff/session/activity", {
      method: "POST",
      credentials: "same-origin",
      headers: { "X-CSRF-Token": csrf },
    });
  }, []);

  useEffect(() => {
    void (async () => {
      if (getCsrfToken()) {
        return;
      }
      const res = await fetch("/api/bff/session/csrf", { credentials: "same-origin" });
      if (res.ok) {
        const body = (await res.json()) as { csrfToken: string };
        rememberCsrfToken(body.csrfToken);
      }
    })();
  }, []);

  useEffect(() => {
    const onVisibleActivity = () => {
      if (document.visibilityState !== "visible") {
        return;
      }
      pingActivity();
    };
    window.addEventListener("pointerdown", onVisibleActivity);
    window.addEventListener("keydown", onVisibleActivity);
    return () => {
      window.removeEventListener("pointerdown", onVisibleActivity);
      window.removeEventListener("keydown", onVisibleActivity);
    };
  }, [pingActivity]);

  return (
    <div className={styles.bar} aria-label="Account">
      <span className={styles.avatar} aria-hidden="true">
        {initials}
      </span>
      <div className={styles.identity}>
        <span className={styles.name}>{props.displayName}</span>
        <span className={styles.email}>{props.loginEmail}</span>
      </div>
      {props.platform ? (
        <Link className={styles.signOut} href="/platform">
          Platform
        </Link>
      ) : null}
      <button type="button" className={styles.signOut} onClick={() => void signOut(router)}>
        Sign out
      </button>
    </div>
  );
}

function nameInitials(displayName: string): string {
  const parts = displayName.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) {
    return "•";
  }
  if (parts.length === 1) {
    return parts[0].slice(0, 2).toUpperCase();
  }
  return `${parts[0][0] ?? ""}${parts[parts.length - 1][0] ?? ""}`.toUpperCase();
}
