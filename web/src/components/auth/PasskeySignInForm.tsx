"use client";

import { useState } from "react";
import { useRouter } from "next/navigation";
import { performPasskeySignIn, submitPasskeyVerification } from "@/lib/client/passkey-auth";
import { rememberCsrfToken } from "@/lib/client/session-client";
import styles from "./PasskeySignIn.module.css";

type SignInState = "idle" | "passkey" | "password" | "error" | "cancelled" | "unsupported";

export function PasskeySignInForm({ expired }: { expired?: boolean }) {
  const router = useRouter();
  const [state, setState] = useState<SignInState>("idle");
  const [message, setMessage] = useState<string | null>(expired ? "Your session ended. Sign in again." : null);
  const [username, setUsername] = useState("");
  const [organizationSlug, setOrganizationSlug] = useState("");
  const [password, setPassword] = useState("");

  async function onSignIn() {
    setState("passkey");
    setMessage(null);
    try {
      if (!window.PublicKeyCredential) {
        setState("unsupported");
        setMessage("Passkeys are not available in this browser.");
        return;
      }
      const payload = await performPasskeySignIn();
      const verifyRes = await submitPasskeyVerification(payload);
      const bodyText = await verifyRes.text();
      if (!verifyRes.ok) {
        setState("error");
        setMessage("Authentication failed. Try again.");
        return;
      }
      const body = JSON.parse(bodyText) as { csrfToken?: string };
      if (body.csrfToken) {
        rememberCsrfToken(body.csrfToken);
      }
      router.replace("/");
      router.refresh();
    } catch (err) {
      const name = err instanceof Error ? err.name : "";
      if (name === "NotAllowedError") {
        setState("cancelled");
        setMessage("Sign-in was cancelled.");
        return;
      }
      setState("error");
      setMessage("Authentication failed. Try again.");
    }
  }

  return (
    <div className={styles.card}>
      <h1 className={styles.title}>Sign in</h1>
      <p className={styles.lead}>
        Sign in with a passkey, or with your username or email, organization slug, and password. Passwords are not stored
        in this browser.
      </p>
      {message ? (
        <p className={styles.status} role="status">
          {message}
        </p>
      ) : null}
      <button
        type="button"
        className={styles.primaryButton}
        onClick={() => void onSignIn()}
        disabled={state === "passkey" || state === "password"}
        aria-busy={state === "passkey"}
      >
        {state === "passkey" ? "Waiting for passkey…" : "Continue with passkey"}
      </button>
      <form
        className={styles.form}
        onSubmit={(event) => {
          event.preventDefault();
          void onPasswordSignIn();
        }}
      >
        <label className={styles.label} htmlFor="sign-in-username">
          Username or email
          <input id="sign-in-username" className={styles.input} value={username} autoComplete="username" onChange={(event) => setUsername(event.target.value)} />
        </label>
        <label className={styles.label} htmlFor="sign-in-slug">
          Organization slug
          <input id="sign-in-slug" className={styles.input} value={organizationSlug} autoComplete="organization" onChange={(event) => setOrganizationSlug(event.target.value)} />
        </label>
        <label className={styles.label} htmlFor="sign-in-password">
          Password
          <input id="sign-in-password" className={styles.input} type="password" value={password} autoComplete="current-password" onChange={(event) => setPassword(event.target.value)} />
        </label>
        <button type="submit" className={styles.secondaryButton} disabled={state === "passkey" || state === "password"}>
          {state === "password" ? "Signing in…" : "Sign in with password"}
        </button>
      </form>
    </div>
  );

  async function onPasswordSignIn() {
    setState("password");
    setMessage(null);
    try {
      const response = await fetch("/api/bff/auth/password/login", {
        method: "POST",
        credentials: "same-origin",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ username, organizationSlug, password }),
      });
      if (!response.ok) {
        setState("error");
        setMessage("Authentication failed. Try again.");
        return;
      }
      const body = (await response.json()) as {
        csrfToken?: string;
        passwordChangeRequired?: boolean;
        realm?: string;
      };
      if (body.csrfToken) {
        rememberCsrfToken(body.csrfToken);
      }
      if (body.passwordChangeRequired) {
        router.replace("/account/password");
      } else if (body.realm === "platform") {
        router.replace("/platform");
      } else {
        router.replace("/");
      }
      router.refresh();
    } catch {
      setState("error");
      setMessage("Authentication failed. Try again.");
    }
  }
}