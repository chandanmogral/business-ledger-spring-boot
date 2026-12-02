# ADR-0001: Identity and passkeys

## Status

Accepted (Phase 2)

## Context

Business Ledger needs passwordless sign-in for mobile and web clients, rotating API sessions,
and a tenant-aware authorization layer. Phase 2 must not invent cryptographic protocols or store
passwords. Production login domains and web origins are not defined in this repository yet.

## Decision

Use **WebAuthn4J** for ceremony verification — the same maintained library Spring Security’s
passkey documentation references. The separate `spring-security-webauthn` artifact ships with
**Spring Security 7** (Spring Boot 4). On the pinned **Spring Boot 3.5.x / Spring Security 6.5.x**
line we integrate **WebAuthn4J directly** and keep Spring Security for the stateless JWT filter
chain (default deny). When the stack upgrades to Spring Boot 4, we can re-evaluate
`spring-security-webauthn` adapters without changing the PostgreSQL schema or REST contract.

The default Spring Security passkey flow is browser- and session-oriented (`/webauthn/*`, CSRF,
default login pages). For Flutter and JSON API clients we implement **custom REST controllers**
under `/api/v1/auth` that:

1. Issue and consume one-time challenges persisted in PostgreSQL (`app.webauthn_challenge`).
2. Store credentials in PostgreSQL (`app.passkey_credential`) via adapters implementing Spring
   Security’s `UserCredentialRepository` / `PublicKeyCredentialUserEntityRepository` contracts
   where applicable, or equivalent JDBC calls into those tables.
3. Call **WebAuthn4J** directly for attestation/assertion validation,
   including origin, RP ID, challenge, signature, UV/UP policy, and signature counter updates.

**JWT access tokens** are issued with **Spring Security OAuth2 JOSE** (`spring-security-oauth2-jose`
/ Nimbus) using an **asymmetric signing key** from configuration (never hard-coded for production).
**Opaque refresh tokens** are stored only as hashes with rotation and reuse detection.

We do **not** add a second identity stack (no parallel OIDC IdP, no password login).

## Trust boundaries

| Layer | Responsibility |
|-------|----------------|
| Client | Platform authenticator, WebAuthn client; never sends private keys |
| API (`/api/v1/auth/*`) | Challenge lifecycle, ceremony orchestration, token issue/revoke |
| WebAuthn4J (via Spring) | Cryptographic verification of registration/authentication payloads |
| PostgreSQL | Users, credentials, challenges, sessions, tenant grants, audit |
| Configuration | `WEBAUTHN_RP_ID`, exact `WEBAUTHN_ALLOWED_ORIGINS`, JWT issuer/audience/key |

Caller-supplied RP ID or origin is **never** trusted. Browser ceremonies bind to the
request **`Origin`** header when it exactly matches `WEBAUTHN_ALLOWED_ORIGINS` (no default “first”
origin).

## Challenge and session transaction boundaries

| Operation | Commit behavior |
|-----------|-----------------|
| Refresh reuse detection | `RefreshSessionMaintenanceService` (`REQUIRES_NEW`) revokes the token family before the API returns a generic failure |
| Refresh rotation | Row lock + compare-and-set on `app.refresh_session` |
| Challenge consume | `WebAuthnChallengeConsumptionService` (`REQUIRES_NEW`) marks `consumed_at` before WebAuthn4J verification; failed crypto cannot unconsume |

## Local first passkey (local profile)

A one-time `LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN` (hashed at rest) allows the bootstrapped user
to register their **first** passkey without an existing session. Production and non-local profiles
reject bootstrap enrollment configuration at startup.

## Configuration and fail-closed production

| Variable | Purpose |
|----------|---------|
| `WEBAUTHN_RP_ID` | WebAuthn relying party ID (e.g. `localhost` in local dev only) |
| `WEBAUTHN_ALLOWED_ORIGINS` | Comma-separated exact origins (no `*`) |
| `JWT_ISSUER`, `JWT_AUDIENCE` | Access token claims |
| `JWT_SIGNING_KEY_LOCATION` | PEM private key (RSA) for signing |
| `JWT_SIGNING_KEY_ID` | `kid` header for rotation |

Non-`local` profiles **fail startup** if RP ID, origins, issuer, audience, or signing key are
missing or invalid. Wildcard origins are rejected.

## Schema deviation from Spring JDBC defaults

Spring’s sample JDBC WebAuthn schema is not used verbatim. Instead, `app.passkey_credential` and
`app.webauthn_challenge` implement the same guarantees (uniqueness, expiry, one-time use, tenant
binding) required by this product. Adapters map between Spring/WebAuthn4J types and our tables.

## Recovery

No email/password or SMS fallback in Phase 2. Account recovery requires **pre-registered backup
passkeys**, **organization/platform administrator provisioning** (Phase 3), or an audited
platform process. Documented only — not implemented here.

## Mobile domain association (future)

Production mobile passkeys require **Digital Asset Links** (Android) and **Associated Domains**
(iOS) for the real login domain. That domain is an external prerequisite; Phase 2 uses
`localhost` / configured dev origins only.

## References

- [Spring Security — Passkeys](https://docs.spring.io/spring-security/reference/servlet/authentication/passkeys.html)
- [Spring Security 6.5 — What’s New](https://docs.spring.io/spring-security/reference/6.5/whats-new.html)
- [W3C WebAuthn Level 3](https://www.w3.org/TR/webauthn-3/)