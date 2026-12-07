# ADR-0002: Organization member invitations (Phase 3)

## Status

Accepted (Phase 3)

## API routes and state machine

| Method | Route | Auth | Purpose |
|--------|-------|------|---------|
| POST | `/api/v1/organizations/{organizationId}/invitations` | Bearer + org admin | Create invitation; returns one-time `invitationToken` |
| GET | `/api/v1/organizations/{organizationId}/invitations` | Bearer + org admin | List pending invitations (no secrets) |
| POST | `/api/v1/organizations/{organizationId}/invitations/{invitationId}/revoke` | Bearer + org admin | Revoke pending invitation |
| POST | `/api/v1/auth/invitation/onboard/register/options` | `X-Invitation-Token` + `Origin` | Start passkey onboarding |
| POST | `/api/v1/auth/invitation/onboard/register/verify` | `X-Invitation-Token` | Complete passkey + accept + session |

States: `PENDING` → `ACCEPTED` (CAS) | `REVOKED` (admin). Expiry enforced via `expires_at` on use.

Resend is not a separate endpoint: create a new invitation after revoking the old one, or revoke + create (documented). Re-inviting the same email revokes prior pending invite atomically on create.

## Authorization

Reuses `AuthorizationService.requireOrganizationAdmin`. Only `ORG_ADMIN` may invite. Assignable roles: `MEMBER` or `ORG_ADMIN` (inviter must already be org admin).

## Secret and WebAuthn binding

Opaque token (32 random bytes, URL-safe base64); stored as SHA-256 hash only. Challenge ceremony `INVITATION_REGISTRATION` binds `invitation_id`, origin, and RP ID. User, membership, passkey, and acceptance are committed in one transaction after attestation verification.

## Email and delivery secrets

- Outbox JSON payload: invitation id, invitee email, organization name only (no token).
- `app.invitation_delivery_ciphertext` stores **AES-256-GCM** ciphertext of the one-time token (`INVITATION_DELIVERY_ENCRYPTION_KEY`, `key_id` column for rotation).
- Ciphertext is deleted after successful delivery, accept, or revoke, or when the outbox message is cancelled for a terminal invitation.
- `app.invitation_idempotency_replay` stores a separate AES-256-GCM replay token for keyed creates. AAD is `invitation-replay-v1:{organizationId}:{invitationId}:{idempotencyKey}`. It uses the same key ring and `key_id`. It is deleted on accept, revoke, supersede, expiry, or terminal non-delivery, and is not part of list, status, log, or outbox payloads. A matching retry while the invitation is usable returns the original token after delivery ciphertext is gone.
- `EmailDeliveryGateway` returns `DELIVERED | UNAVAILABLE | TRANSIENT_FAILURE`; outbox is `SENT` only on `DELIVERED`.
- Production default gateway is **unavailable** (retryable `FAILED`), not silent success. Integrate a real provider behind the gateway boundary.
- Outbox states: `PENDING` / `FAILED` → `PROCESSING` (lease) → `SENT` | `FAILED` | `CANCELLED`.
- **Key ring:** `business-ledger.invitations.delivery.encryption-keys` (map id → base64 AES-256) plus `active-encryption-key-id` for new encryption. Legacy `INVITATION_DELIVERY_ENCRYPTION_KEY` + `INVITATION_DELIVERY_ENCRYPTION_KEY_ID` merge into the ring.
- **Rotation:** add retired key under its id, point active id at the new key; pending rows decrypt via stored `key_id`. Remove a retired key from config only after no `invitation_delivery_ciphertext` or `invitation_idempotency_replay` rows reference that id. Unknown id → retryable outbox `FAILED`, not `SENT`. Replay decryption failure on create retry is HTTP 409, not a second invitation.