"use client";

import { useState } from "react";
import { useRouter } from "next/navigation";
import { performPasskeySignIn, submitPasskeyVerification } from "@/lib/client/passkey-auth";
import { rememberCsrfToken } from "@/lib/client/session-client";
import styles from "./PasskeySignIn.module.css";

type SignInState = "idle" | "working" | "error" | "cancelled" | "unsupported";

export function PasskeySignInForm({ expired }: { expired?: boolean }) {
  const router = useRouter();
  const [state, setState] = useState<SignInState>("idle");
  const [message, setMessage] = useState<string | null>(expired ? "Your session ended. Sign in again with your passkey." : null);

  async function onSignIn() {
    setState("working");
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
      <p className={styles.lead}>Use your passkey to access Business Ledger. No password is stored in the browser.</p>
      {message ? (
        <p className={styles.status} role="status">
          {message}
        </p>
      ) : null}
      <button
        type="button"
        className={styles.primaryButton}
        onClick={() => void onSignIn()}
        disabled={state === "working"}
        aria-busy={state === "working"}
      >
        {state === "working" ? "Waiting for passkey…" : "Continue with passkey"}
      </button>
    </div>
  );
}