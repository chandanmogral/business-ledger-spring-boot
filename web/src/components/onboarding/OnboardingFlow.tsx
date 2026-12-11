"use client";

import { startRegistration } from "@simplewebauthn/browser";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import type { OnboardingAction } from "@/lib/auth/onboarding";
import { getCsrfToken } from "@/lib/client/session-client";
import styles from "./OnboardingFlow.module.css";

type Step = "passkey" | "tour";

const TOUR = [
  {
    title: "Welcome to Business Ledger",
    body: "Track what customers owe you and what you owe suppliers, for every business you run.",
    href: null,
  },
  {
    title: "Add your businesses and ledgers",
    body: "Each business has ledgers. A ledger is a customer you collect from or a supplier you pay.",
    href: "/admin",
    cta: "Open Administration",
  },
  {
    title: "Give your team access",
    body: "Create users and choose which businesses and ledgers each person can view or post to.",
    href: "/admin",
    cta: "Open Users",
  },
  {
    title: "Record entries",
    body: "Use New entry for invoices, bills, receipts and payments. Balances update instantly.",
    href: "/new-entry",
    cta: "Open New entry",
  },
  {
    title: "See where you stand",
    body: "Overview shows totals, Ledgers shows each balance, and Reports exports what you need.",
    href: "/",
    cta: "Open Overview",
  },
] as const;

async function postAction(action: OnboardingAction): Promise<boolean> {
  const csrf = getCsrfToken();
  if (!csrf) return false;
  const response = await fetch("/api/bff/onboarding", {
    method: "POST",
    credentials: "same-origin",
    headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
    body: JSON.stringify({ action }),
  });
  return response.ok;
}

/**
 * After sign-in: offers passkey setup (if the account has none and it was not muted), then a short walkthrough
 * for organization admins on their first sign-in. Every part can be skipped.
 */
export function OnboardingFlow(props: { passkey: boolean; tour: boolean; firstName: string }) {
  const router = useRouter();
  const [steps, setSteps] = useState<Step[]>(() => [
    ...(props.passkey ? (["passkey"] as const) : []),
    ...(props.tour ? (["tour"] as const) : []),
  ]);
  const [slide, setSlide] = useState(0);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [passkeyDone, setPasskeyDone] = useState(false);

  const step = steps[0];
  if (!step) return null;

  /** Moves to the next prompt; after the last one, reloads so the page reflects the saved choices. */
  function advance() {
    const last = steps.length === 1;
    setMessage(null);
    setSteps((current) => current.slice(1));
    if (last) router.refresh();
  }

  async function choose(action: OnboardingAction) {
    setBusy(true);
    const ok = await postAction(action);
    setBusy(false);
    if (!ok && action === "mutePasskey") {
      window.alert("Could not save that choice. You may see this reminder again next time.");
    }
    advance();
  }

  async function addPasskey() {
    const csrf = getCsrfToken();
    if (!csrf) {
      setMessage("Refresh the page and try again.");
      return;
    }
    setBusy(true);
    setMessage(null);
    try {
      const optionsRes = await fetch("/api/bff/auth/passkey/register/options", {
        method: "POST",
        credentials: "same-origin",
        headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
        body: "{}",
      });
      if (!optionsRes.ok) throw new Error("options");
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
      if (!verifyRes.ok) throw new Error("verify");
      setPasskeyDone(true);
    } catch (error) {
      const cancelled = error instanceof Error && error.name === "NotAllowedError";
      setMessage(cancelled ? "Passkey setup was cancelled." : "Could not add a passkey on this device. Try again or choose Not now.");
    } finally {
      setBusy(false);
    }
  }

  async function finishTour() {
    setBusy(true);
    await postAction("finishTour");
    setBusy(false);
    setSteps([]);
    router.refresh();
  }

  return (
    <div className={styles.backdrop}>
      <section className={styles.card} role="dialog" aria-modal="true" aria-labelledby="onboarding-title">
        {step === "passkey" ? (
          passkeyDone ? (
            <>
              <div className={styles.icon} aria-hidden="true">✓</div>
              <h2 id="onboarding-title">Passkey added</h2>
              <p>Next time, sign in with your fingerprint, face or device PIN.</p>
              <div className={styles.actions}>
                <button type="button" className={styles.primary} onClick={advance}>
                  Continue
                </button>
              </div>
            </>
          ) : (
            <>
              <div className={styles.icon} aria-hidden="true">🔑</div>
              <h2 id="onboarding-title">Sign in faster with a passkey</h2>
              <p>Use your fingerprint, face or device PIN instead of typing a password. It takes a few seconds.</p>
              {message ? <p className={styles.error} role="alert">{message}</p> : null}
              <div className={styles.actions}>
                <button type="button" className={styles.primary} disabled={busy} onClick={() => void addPasskey()}>
                  {busy ? "Waiting for your device…" : "Set up passkey"}
                </button>
                <button type="button" className={styles.secondary} disabled={busy} onClick={() => void choose("skipPasskey")}>
                  Not now
                </button>
              </div>
              <button type="button" className={styles.link} disabled={busy} onClick={() => void choose("mutePasskey")}>
                Don’t remind me again
              </button>
            </>
          )
        ) : (
          <>
            <p className={styles.eyebrow}>
              {slide === 0 && props.firstName ? `Hi ${props.firstName}` : `Step ${slide + 1} of ${TOUR.length}`}
            </p>
            <h2 id="onboarding-title">{TOUR[slide].title}</h2>
            <p>{TOUR[slide].body}</p>
            <div className={styles.dots} aria-hidden="true">
              {TOUR.map((item, index) => (
                <span key={item.title} className={index === slide ? styles.dotOn : styles.dot} />
              ))}
            </div>
            {message ? <p className={styles.error} role="alert">{message}</p> : null}
            <div className={styles.actions}>
              {slide > 0 ? (
                <button type="button" className={styles.secondary} onClick={() => setSlide(slide - 1)}>
                  Back
                </button>
              ) : null}
              {slide < TOUR.length - 1 ? (
                <button type="button" className={styles.primary} onClick={() => setSlide(slide + 1)}>
                  Next
                </button>
              ) : (
                <button type="button" className={styles.primary} disabled={busy} onClick={() => void finishTour()}>
                  Get started
                </button>
              )}
            </div>
            <div className={styles.footer}>
              <button type="button" className={styles.link} disabled={busy} onClick={() => void finishTour()}>
                Skip tour
              </button>
              {TOUR[slide].href ? (
                <Link className={styles.link} href={TOUR[slide].href} onClick={() => void finishTour()}>
                  {"cta" in TOUR[slide] ? TOUR[slide].cta : "Open"} →
                </Link>
              ) : null}
            </div>
          </>
        )}
      </section>
    </div>
  );
}
