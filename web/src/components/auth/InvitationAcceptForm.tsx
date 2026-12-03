"use client";

import { startRegistration } from "@simplewebauthn/browser";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { rememberCsrfToken } from "@/lib/client/session-client";
import styles from "./PasskeySignIn.module.css";

type InviteState = "loading" | "ready" | "working" | "error" | "cancelled" | "unsupported" | "success" | "missing";

function readFragmentToken(): string | null {
  if (typeof window === "undefined") {
    return null;
  }
  const hash = window.location.hash.startsWith("#") ? window.location.hash.slice(1) : window.location.hash;
  const params = new URLSearchParams(hash);
  const token = params.get("t");
  if (token) {
    window.history.replaceState(null, "", window.location.pathname + window.location.search);
  }
  return token;
}

function initialInviteState(): { token: string | null; state: InviteState; message: string | null } {
  const parsed = readFragmentToken();
  if (!parsed) {
    return {
      token: null,
      state: "missing",
      message: "This invitation link is invalid or expired.",
    };
  }
  return { token: parsed, state: "ready", message: null };
}

export function InvitationAcceptForm() {
  const router = useRouter();
  const [initial] = useState(initialInviteState);
  const token = initial.token;
  const [state, setState] = useState<InviteState>(initial.state);
  const [message, setMessage] = useState<string | null>(initial.message);

  async function onAccept() {
    if (!token) {
      return;
    }
    setState("working");
    setMessage(null);
    try {
      if (!window.PublicKeyCredential) {
        setState("unsupported");
        setMessage("Passkeys are not available in this browser.");
        return;
      }
      const optionsRes = await fetch("/api/bff/auth/invitation/onboard/register/options", {
        method: "POST",
        credentials: "same-origin",
        cache: "no-store",
        headers: {
          "Content-Type": "application/json",
          "X-Invitation-Token": token,
        },
        body: JSON.stringify({}),
      });
      if (!optionsRes.ok) {
        setState("error");
        setMessage("This invitation is invalid or expired. Request a new invitation.");
        return;
      }
      const options = (await optionsRes.json()) as {
        challengeId: string;
        publicKey: Parameters<typeof startRegistration>[0]["optionsJSON"];
      };
      const attestation = await startRegistration({ optionsJSON: options.publicKey });
      const verifyRes = await fetch("/api/bff/auth/invitation/onboard/register/verify", {
        method: "POST",
        credentials: "same-origin",
        cache: "no-store",
        headers: {
          "Content-Type": "application/json",
          "X-Invitation-Token": token,
        },
        body: JSON.stringify({
          challengeId: options.challengeId,
          attestation,
        }),
      });
      if (!verifyRes.ok) {
        setState("error");
        setMessage("Invitation acceptance failed. Try again or request a new invitation.");
        return;
      }
      const body = (await verifyRes.json()) as { csrfToken?: string };
      if (body.csrfToken) {
        rememberCsrfToken(body.csrfToken);
      }
      setState("success");
      setMessage("Invitation accepted. Redirecting to your workspace…");
      router.replace("/");
      router.refresh();
    } catch (err) {
      const name = err instanceof Error ? err.name : "";
      if (name === "NotAllowedError") {
        setState("cancelled");
        setMessage("Passkey registration was cancelled.");
        return;
      }
      setState("error");
      setMessage("Invitation acceptance failed. Try again.");
    }
  }

  return (
    <div className={styles.card}>
      <h1 className={styles.title}>Accept invitation</h1>
      <p className={styles.lead}>Register a passkey to join the organization. The invitation token stays off server logs and browser storage.</p>
      {message ? (
        <p className={styles.status} role="status">
          {message}
        </p>
      ) : null}
      <button
        type="button"
        className={styles.primaryButton}
        disabled={state !== "ready" && state !== "error" && state !== "cancelled"}
        onClick={() => void onAccept()}
      >
        {state === "working" ? "Working…" : "Create passkey and join"}
      </button>
    </div>
  );
}