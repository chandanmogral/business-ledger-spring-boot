"use client";

import { FormEvent, useCallback, useEffect, useState } from "react";
import { startRegistration } from "@simplewebauthn/browser";
import { formatDateOnly } from "@/lib/dates";
import { performPasskeySignIn } from "@/lib/client/passkey-auth";
import { getCsrfToken } from "@/lib/client/session-client";
import { failureText, getJson, sendJson } from "./settings-fetch";
import styles from "./settings.module.css";

type Passkey = { id: string; label: string | null; createdAt: string; lastUsedAt: string | null };
type Message = { kind: "success" | "error"; text: string } | null;

const PASSWORD_MIN = 12;

function day(value: string | null): string {
  return value ? formatDateOnly(value.slice(0, 10)) : "Never";
}

function cancelled(error: unknown): boolean {
  return error instanceof Error && (error.name === "NotAllowedError" || error.name === "AbortError");
}

type Props = {
  hasPassword: boolean;
  onChanged: () => void;
};

export function SecuritySection({ hasPassword, onChanged }: Props) {
  return (
    <section id="security" className={styles.card} aria-labelledby="security-heading">
      <header className={styles.cardHeader}>
        <div>
          <h2 id="security-heading">Sign-in &amp; security</h2>
          <p>How you prove it is you. Changes here apply to every organization you belong to.</p>
        </div>
      </header>
      <PasskeyManager onChanged={onChanged} />
      <hr className={styles.divider} />
      <PasswordChange hasPassword={hasPassword} onChanged={onChanged} />
    </section>
  );
}

function PasskeyManager({ onChanged }: { onChanged: () => void }) {
  const [passkeys, setPasskeys] = useState<Passkey[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [message, setMessage] = useState<Message>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [renaming, setRenaming] = useState<{ id: string; label: string } | null>(null);

  const reload = useCallback(async () => {
    const result = await getJson<Passkey[]>("/api/bff/account/passkeys");
    if (result.ok) {
      setPasskeys(result.data);
      setLoadError(null);
    } else {
      setLoadError(failureText(result, "Your passkeys could not be loaded."));
    }
  }, []);

  useEffect(() => {
    let cancelledLoad = false;
    void getJson<Passkey[]>("/api/bff/account/passkeys").then((result) => {
      if (cancelledLoad) {
        return;
      }
      if (result.ok) {
        setPasskeys(result.data);
      } else {
        setLoadError(failureText(result, "Your passkeys could not be loaded."));
      }
    });
    return () => {
      cancelledLoad = true;
    };
  }, []);

  async function addPasskey() {
    const csrf = getCsrfToken();
    if (!csrf) {
      setMessage({ kind: "error", text: "Refresh the page and try again." });
      return;
    }
    setBusy("add");
    setMessage(null);
    try {
      const optionsRes = await fetch("/api/bff/auth/passkey/register/options", {
        method: "POST",
        credentials: "same-origin",
        headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
        body: "{}",
      });
      if (!optionsRes.ok) {
        throw new Error("options");
      }
      const options = (await optionsRes.json()) as {
        challengeId: string;
        publicKey: Parameters<typeof startRegistration>[0]["optionsJSON"];
      };
      const attestation = await startRegistration({ optionsJSON: options.publicKey });
      const verifyRes = await fetch("/api/bff/auth/passkey/register/verify", {
        method: "POST",
        credentials: "same-origin",
        headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
        body: JSON.stringify({ challengeId: options.challengeId, attestation }),
      });
      if (!verifyRes.ok) {
        throw new Error("verify");
      }
      setMessage({ kind: "success", text: "Passkey added. You can now sign in with it on this device." });
      await reload();
      onChanged();
    } catch (error) {
      setMessage({
        kind: "error",
        text: cancelled(error) ? "Adding the passkey was cancelled." : "This device could not add a passkey. Try again.",
      });
    } finally {
      setBusy(null);
    }
  }

  async function saveLabel(event: FormEvent) {
    event.preventDefault();
    if (!renaming) {
      return;
    }
    const label = renaming.label.trim();
    if (!label) {
      setMessage({ kind: "error", text: "Enter a name for the passkey." });
      return;
    }
    setBusy(renaming.id);
    const result = await sendJson<Passkey>(`/api/bff/account/passkeys/${renaming.id}`, "PATCH", { label });
    setBusy(null);
    if (!result.ok) {
      setMessage({ kind: "error", text: failureText(result, "The passkey was not renamed. Try again.") });
      return;
    }
    setRenaming(null);
    setMessage({ kind: "success", text: "Passkey renamed." });
    await reload();
  }

  async function remove(passkey: Passkey) {
    const name = passkey.label || "this passkey";
    if (
      !window.confirm(
        `Remove ${name}?\n\nYour device will ask you to confirm with ${name} itself. You will no longer be able to sign in with it.`,
      )
    ) {
      return;
    }
    setBusy(passkey.id);
    setMessage(null);
    try {
      const proof = await performPasskeySignIn();
      const result = await sendJson(`/api/bff/account/passkeys/${passkey.id}`, "DELETE", proof);
      if (!result.ok) {
        setMessage({
          kind: "error",
          text:
            result.status === 400
              ? `Not removed. Confirm with ${name} itself, and keep at least one passkey on your account.`
              : failureText(result, "The passkey was not removed. Try again."),
        });
        return;
      }
      setMessage({ kind: "success", text: `${name} was removed.` });
      await reload();
      onChanged();
    } catch (error) {
      setMessage({ kind: "error", text: cancelled(error) ? "Removal was cancelled." : "The passkey check failed. Nothing was removed." });
    } finally {
      setBusy(null);
    }
  }

  const onlyOne = (passkeys?.length ?? 0) <= 1;

  return (
    <div className={styles.stack}>
      <div className={styles.cardHeader}>
        <div>
          <h3 className={styles.subheading}>Passkeys</h3>
          <p className={styles.muted}>Sign in with your fingerprint, face or device PIN instead of a password.</p>
        </div>
        <button type="button" className={styles.primary} onClick={() => void addPasskey()} disabled={busy !== null}>
          {busy === "add" ? "Waiting for device…" : "+ Add passkey"}
        </button>
      </div>
      {message ? (
        <p className={message.kind === "success" ? styles.success : styles.error} role={message.kind === "success" ? "status" : "alert"}>
          {message.text}
        </p>
      ) : null}
      {loadError ? <p className={styles.error} role="alert">{loadError}</p> : null}
      {passkeys === null && !loadError ? <p className={styles.muted}>Loading passkeys…</p> : null}
      {passkeys && passkeys.length === 0 ? (
        <p className={styles.notice}>You have no passkeys yet. Add one to sign in without typing a password.</p>
      ) : null}
      {passkeys && passkeys.length > 0 ? (
        <ul className={styles.list}>
          {passkeys.map((passkey) => (
            <li key={passkey.id} className={styles.row}>
              {renaming?.id === passkey.id ? (
                <form className={styles.inlineForm} onSubmit={(event) => void saveLabel(event)}>
                  <label htmlFor={`passkey-label-${passkey.id}`} className={styles.muted}>
                    Name
                  </label>
                  <input
                    id={`passkey-label-${passkey.id}`}
                    value={renaming.label}
                    maxLength={64}
                    autoFocus
                    onChange={(event) => setRenaming({ id: passkey.id, label: event.target.value })}
                    onKeyDown={(event) => {
                      if (event.key === "Escape") {
                        setRenaming(null);
                      }
                    }}
                  />
                  <button type="submit" className={styles.primary} disabled={busy !== null}>
                    Save
                  </button>
                  <button type="button" className={styles.secondary} onClick={() => setRenaming(null)}>
                    Cancel
                  </button>
                </form>
              ) : (
                <>
                  <span className={styles.rowMain}>
                    <strong>{passkey.label || "Unnamed passkey"}</strong>
                    <span>
                      Added {day(passkey.createdAt)} · Last used {day(passkey.lastUsedAt)}
                    </span>
                  </span>
                  <span className={styles.rowActions}>
                    <button
                      type="button"
                      className={styles.secondary}
                      onClick={() => setRenaming({ id: passkey.id, label: passkey.label ?? "" })}
                      disabled={busy !== null}
                      aria-label={`Rename ${passkey.label || "passkey"}`}
                    >
                      Rename
                    </button>
                    <button
                      type="button"
                      className={styles.danger}
                      onClick={() => void remove(passkey)}
                      disabled={busy !== null || onlyOne}
                      title={onlyOne ? "Your only passkey cannot be removed. Add another first." : undefined}
                      aria-label={`Remove ${passkey.label || "passkey"}`}
                    >
                      {busy === passkey.id ? "Confirm on device…" : "Remove"}
                    </button>
                  </span>
                </>
              )}
            </li>
          ))}
        </ul>
      ) : null}
      {passkeys && passkeys.length === 1 ? (
        <p className={styles.hint}>Your only passkey cannot be removed. Add another passkey first if you are replacing this device.</p>
      ) : null}
    </div>
  );
}

function PasswordChange({ hasPassword, onChanged }: { hasPassword: boolean; onChanged: () => void }) {
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [confirm, setConfirm] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<Message>(null);
  // Without a password, or when it is forgotten, a fresh passkey check proves it is you instead.
  const [withPasskey, setWithPasskey] = useState(!hasPassword);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    setMessage(null);
    if (next.length < PASSWORD_MIN) {
      setMessage({ kind: "error", text: `Use at least ${PASSWORD_MIN} characters.` });
      return;
    }
    if (next !== confirm) {
      setMessage({ kind: "error", text: "The new passwords do not match." });
      return;
    }
    if (!withPasskey && !current) {
      setMessage({ kind: "error", text: "Enter your current password." });
      return;
    }
    setBusy(true);
    try {
      const proof = withPasskey ? await performPasskeySignIn() : null;
      const result = await sendJson("/api/bff/auth/password/change", "POST", {
        newPassword: next,
        ...(proof ? { passkeyChallengeId: proof.challengeId, passkeyAssertion: proof.assertion } : { currentPassword: current }),
      });
      if (!result.ok) {
        setMessage({
          kind: "error",
          text:
            result.status === 400
              ? `Choose a different password of at least ${PASSWORD_MIN} characters.`
              : result.status === 401
                ? withPasskey
                  ? "The passkey check failed. Use a passkey on this account."
                  : "Your current password is not correct."
                : failureText(result, "The password was not changed."),
        });
        return;
      }
      setCurrent("");
      setNext("");
      setConfirm("");
      setMessage({ kind: "success", text: hasPassword ? "Password changed." : "Password set. You can now also sign in with it." });
      onChanged();
    } catch (error) {
      setMessage({ kind: "error", text: cancelled(error) ? "The passkey check was cancelled." : "The password was not changed." });
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className={styles.grid} onSubmit={(event) => void onSubmit(event)} noValidate>
      <div className={styles.wide}>
        <h3 className={styles.subheading}>{hasPassword ? "Change password" : "Set a password"}</h3>
        <p className={styles.muted}>
          {hasPassword
            ? "Changing it signs you out on your other devices. Use at least 12 characters you do not use elsewhere."
            : "Your account has no password. You will confirm with a passkey before setting one."}
        </p>
      </div>
      {message ? (
        <p className={`${message.kind === "success" ? styles.success : styles.error} ${styles.wide}`} role={message.kind === "success" ? "status" : "alert"}>
          {message.text}
        </p>
      ) : null}
      {hasPassword && !withPasskey ? (
        <div className={`${styles.field} ${styles.wide}`}>
          <label htmlFor="password-current">Current password</label>
          <input
            id="password-current"
            type="password"
            autoComplete="current-password"
            value={current}
            onChange={(event) => setCurrent(event.target.value)}
            disabled={busy}
          />
          <button type="button" className={styles.linkButton} onClick={() => setWithPasskey(true)} disabled={busy}>
            Forgot it? Confirm with a passkey instead
          </button>
        </div>
      ) : null}
      {hasPassword && withPasskey ? (
        <p className={`${styles.muted} ${styles.wide}`}>
          Your device will ask for a passkey before the password changes.{" "}
          <button type="button" className={styles.linkButton} onClick={() => setWithPasskey(false)} disabled={busy}>
            Use my current password instead
          </button>
        </p>
      ) : null}
      <div className={styles.field}>
        <label htmlFor="password-new">New password</label>
        <input
          id="password-new"
          type="password"
          autoComplete="new-password"
          minLength={PASSWORD_MIN}
          value={next}
          onChange={(event) => setNext(event.target.value)}
          aria-describedby="password-new-hint"
          disabled={busy}
        />
        <p id="password-new-hint" className={styles.hint}>
          At least {PASSWORD_MIN} characters.
        </p>
      </div>
      <div className={styles.field}>
        <label htmlFor="password-confirm">Confirm new password</label>
        <input
          id="password-confirm"
          type="password"
          autoComplete="new-password"
          value={confirm}
          onChange={(event) => setConfirm(event.target.value)}
          aria-invalid={confirm && confirm !== next ? true : undefined}
          disabled={busy}
        />
      </div>
      <div className={`${styles.actions} ${styles.wide}`}>
        <button type="submit" className={styles.primary} disabled={busy || !next || !confirm}>
          {busy ? "Saving…" : hasPassword ? "Change password" : "Set password"}
        </button>
      </div>
    </form>
  );
}
