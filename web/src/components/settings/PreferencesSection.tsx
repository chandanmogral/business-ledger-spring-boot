"use client";

import { useEffect, useState } from "react";
import { failureText, getJson, sendJson } from "./settings-fetch";
import styles from "./settings.module.css";

type Onboarding = {
  tourCompleted: boolean;
  passwordReminderMuted: boolean;
  passkeyReminderMuted: boolean;
  hasPasskey: boolean;
};

type Props = {
  /** The walkthrough is for organization admins, so only they get the replay option. */
  showWalkthrough: boolean;
  /** Bumped when passkeys change, so the reminder note stays accurate. */
  refreshKey: number;
};

/** Account-level reminders: the only configuration every user controls for themselves. */
export function PreferencesSection({ showWalkthrough, refreshKey }: Props) {
  const [state, setState] = useState<Onboarding | null>(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ kind: "success" | "error"; text: string } | null>(null);

  useEffect(() => {
    let cancelled = false;
    void getJson<Onboarding>("/api/bff/account/preferences").then((result) => {
      if (!cancelled) {
        if (result.ok) {
          setState(result.data);
        } else {
          setMessage({ kind: "error", text: failureText(result, "Your preferences could not be loaded.") });
        }
      }
    });
    return () => {
      cancelled = true;
    };
  }, [refreshKey]);

  async function save(change: Partial<Pick<Onboarding, "passkeyReminderMuted" | "tourCompleted">>, done: string) {
    setBusy(true);
    setMessage(null);
    const result = await sendJson<Onboarding>("/api/bff/account/preferences", "PATCH", change);
    setBusy(false);
    if (!result.ok) {
      setMessage({ kind: "error", text: failureText(result, "Your preference was not saved. Try again.") });
      return;
    }
    setState(result.data);
    setMessage({ kind: "success", text: done });
  }

  const reminderOn = state ? !state.passkeyReminderMuted : false;

  return (
    <section id="preferences" className={styles.card} aria-labelledby="preferences-heading">
      <header className={styles.cardHeader}>
        <div>
          <h2 id="preferences-heading">Preferences</h2>
          <p>Reminders and help for your account only. They do not affect anyone else.</p>
        </div>
      </header>
      {message ? (
        <p className={message.kind === "success" ? styles.success : styles.error} role={message.kind === "success" ? "status" : "alert"}>
          {message.text}
        </p>
      ) : null}
      {state === null && !message ? <p className={styles.muted}>Loading preferences…</p> : null}
      {state ? (
        <div>
          <div className={styles.toggleRow}>
            <span className={styles.toggleText} id="pref-passkey-label">
              <strong>Passkey setup reminder</strong>
              <span className={styles.hint} id="pref-passkey-hint">
                {state.hasPasskey
                  ? "You already have a passkey, so this reminder is not shown."
                  : "After you sign in, suggest adding a passkey to this account."}
              </span>
            </span>
            <button
              type="button"
              role="switch"
              className={styles.switch}
              aria-checked={reminderOn}
              aria-labelledby="pref-passkey-label"
              aria-describedby="pref-passkey-hint"
              disabled={busy}
              onClick={() =>
                void save(
                  { passkeyReminderMuted: reminderOn },
                  reminderOn ? "Passkey reminder turned off." : "Passkey reminder turned on.",
                )
              }
            />
          </div>
          {showWalkthrough ? (
            <div className={styles.toggleRow}>
              <span className={styles.toggleText}>
                <strong>Getting-started walkthrough</strong>
                <span className={styles.hint}>
                  {state.tourCompleted
                    ? "Completed. Show it again the next time you sign in."
                    : "It will show the next time you sign in."}
                </span>
              </span>
              <button
                type="button"
                className={styles.secondary}
                disabled={busy || !state.tourCompleted}
                onClick={() => void save({ tourCompleted: false }, "The walkthrough will show the next time you sign in.")}
              >
                Show again
              </button>
            </div>
          ) : null}
        </div>
      ) : null}
    </section>
  );
}
