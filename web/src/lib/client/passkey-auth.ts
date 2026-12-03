"use client";

import { startAuthentication } from "@simplewebauthn/browser";
import type { AuthenticationResponseJSON } from "@simplewebauthn/types";

type OptionsResponse = {
  challengeId: string;
  publicKey: {
    challenge: string;
    timeout: number;
    rpId: string;
    userVerification: string;
  };
};

export type PasskeySignInResult = {
  challengeId: string;
  assertion: {
    id: string;
    response: {
      authenticatorData: string;
      clientDataJSON: string;
      signature: string;
      transports?: string[];
    };
  };
};

function toBackendAssertion(credential: AuthenticationResponseJSON): PasskeySignInResult["assertion"] {
  const { response } = credential;
  const base = {
    authenticatorData: response.authenticatorData,
    clientDataJSON: response.clientDataJSON,
    signature: response.signature,
  };
  const transports =
    "transports" in response && Array.isArray((response as { transports?: string[] }).transports)
      ? (response as { transports: string[] }).transports
      : undefined;
  return {
    id: credential.id,
    response: transports ? { ...base, transports } : base,
  };
}

export async function performPasskeySignIn(): Promise<PasskeySignInResult> {
  const optionsRes = await fetch("/api/bff/auth/passkey/authenticate/options", {
    method: "POST",
    credentials: "same-origin",
  });
  if (!optionsRes.ok) {
    throw new Error("Authentication failed");
  }
  const options = (await optionsRes.json()) as OptionsResponse;
  const credential = await startAuthentication({
    optionsJSON: {
      challenge: options.publicKey.challenge,
      timeout: options.publicKey.timeout,
      rpId: options.publicKey.rpId,
      userVerification: options.publicKey.userVerification as UserVerificationRequirement,
    },
  });
  return {
    challengeId: options.challengeId,
    assertion: toBackendAssertion(credential),
  };
}

export async function submitPasskeyVerification(payload: PasskeySignInResult): Promise<Response> {
  return fetch("/api/bff/auth/passkey/authenticate/verify", {
    method: "POST",
    credentials: "same-origin",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });
}