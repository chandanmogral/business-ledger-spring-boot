"use client";

import { FormEvent, useState } from "react";
import { useRouter } from "next/navigation";
import { rememberPasswordReminderSkipped } from "@/lib/auth/password-reminder";
import { performPasskeySignIn } from "@/lib/client/passkey-auth";
import { getCsrfToken } from "@/lib/client/session-client";
import styles from "./password.module.css";

export default function PasswordChangePage() {
  const router = useRouter();
  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [message, setMessage] = useState<string | null>(null);
  const [working, setWorking] = useState(false);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    const csrf = getCsrfToken();
    if (!csrf) {
      setMessage("Refresh the page and try again.");
      return;
    }
    setWorking(true);
    setMessage(null);
    try {
      const response = await fetch("/api/bff/auth/password/change", {
        method: "POST",
        credentials: "same-origin",
        headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
        body: JSON.stringify({ currentPassword, newPassword }),
      });
      if (!response.ok) {
        setMessage(response.status === 400 ? "Choose a different password of at least 12 characters." : "Password change failed.");
        return;
      }
      const body = (await response.json()) as { realm?: string };
      router.replace(body.realm === "platform" ? "/platform" : "/");
      router.refresh();
    } catch {
      setMessage("Password change failed.");
    } finally {
      setWorking(false);
    }
  }

  return (
    <section className={styles.page} aria-labelledby="password-heading">
      <div className={styles.icon} aria-hidden="true">🔒</div>
      <h1 id="password-heading">Choose your own password</h1>
      <p className={styles.lead}>You signed in with a temporary password. Replace it with one only you know.</p>
      <form className={styles.form} onSubmit={(event) => void onSubmit(event)}>
        <label>
          Current password
          <input type="password" autoComplete="current-password" value={currentPassword} onChange={(event) => setCurrentPassword(event.target.value)} required />
        </label>
        <label>
          New password
          <input type="password" autoComplete="new-password" minLength={12} value={newPassword} onChange={(event) => setNewPassword(event.target.value)} required />
          <small>At least 12 characters.</small>
        </label>
        {message ? <p className={styles.message} role="status">{message}</p> : null}
        <button type="submit" disabled={working}>
          {working ? "Saving…" : "Save password"}
        </button>
      </form>
      <div className={styles.alternatives}>
        <button type="button" className={styles.secondary} disabled={working} onClick={() => void onPasskeyChange()}>
          Confirm with passkey instead
        </button>
        <button type="button" className={styles.secondary} disabled={working} onClick={() => void onSkip()}>
          Not now
        </button>
      </div>
      <button type="button" className={styles.link} disabled={working} onClick={() => void onMute()}>
        Don’t remind me again
      </button>
    </section>
  );

  async function onMute() {
    const csrf = getCsrfToken();
    if (!csrf) {
      setMessage("Refresh the page and try again.");
      return;
    }
    setWorking(true);
    const response = await fetch("/api/bff/onboarding", {
      method: "POST",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
      body: JSON.stringify({ action: "mutePassword" }),
    });
    if (!response.ok) {
      setWorking(false);
      setMessage("Could not save that choice. Try again.");
      return;
    }
    router.replace("/");
    router.refresh();
  }

  async function onSkip() {
    const csrf = getCsrfToken();
    if (!csrf) {
      setMessage("Refresh the page and try again.");
      return;
    }
    setWorking(true);
    const response = await fetch("/api/bff/auth/password/reminder/skip", {
      method: "POST",
      credentials: "same-origin",
      headers: { "X-CSRF-Token": csrf },
    });
    if (!response.ok) {
      setWorking(false);
      setMessage("Could not skip the reminder.");
      return;
    }
    const session = await fetch("/api/bff/session", { credentials: "same-origin", cache: "no-store" });
    if (session.ok) {
      const body = (await session.json()) as { sessionId?: string };
      if (body.sessionId) {
        rememberPasswordReminderSkipped(window.sessionStorage, body.sessionId);
      }
    }
    router.replace("/");
    router.refresh();
  }

  async function onPasskeyChange() {
    const csrf = getCsrfToken();
    if (!csrf || newPassword.length < 12) {
      setMessage("Enter a new password of at least 12 characters, then confirm with a passkey.");
      return;
    }
    setWorking(true);
    setMessage(null);
    try {
      const proof = await performPasskeySignIn();
      const response = await fetch("/api/bff/auth/password/change", {
        method: "POST",
        credentials: "same-origin",
        headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
        body: JSON.stringify({
          newPassword,
          passkeyChallengeId: proof.challengeId,
          passkeyAssertion: proof.assertion,
        }),
      });
      if (!response.ok) {
        setMessage("Password change failed. First login still requires the current password.");
        return;
      }
      const body = (await response.json()) as { realm?: string };
      router.replace(body.realm === "platform" ? "/platform" : "/");
      router.refresh();
    } catch {
      setMessage("Password change failed.");
    } finally {
      setWorking(false);
    }
  }
}
