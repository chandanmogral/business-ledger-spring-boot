# Notifications plan

Decisions are in [ADR-0005](decisions/ADR-0005-notifications.md). This page is the build plan and its status.

## How it fits together

```
Something happens (entry submitted, member joined…)
  └─ in the same DB transaction:
       NotificationService.publish(org, type, recipients, content)
         ├─ stop if notifications are off for the organization, or this type is off
         ├─ drop the actor and anyone who is no longer an active member
         ├─ one row per person in app.notification            ← web bell and app list read this
         └─ (phase 3) one PUSH job in app.notification_outbox ← sent to Firebase after commit
```

## Phases

| Phase | Scope | Status |
|-------|-------|--------|
| 1 | Migration V32, `NotificationService`, organization settings API, inbox API, approval and member events, retention job | Done |
| 2 | Web: bell with unread badge and panel in the header, Notifications card in Settings → Configuration | Done |
| 3 | Push: V34 (`device_push_token`, `notification_push_delivery`), device registration API, push gateways (FCM / recording / unavailable), push worker with retries, device removal on sign-out and on invalid tokens | Done |
| 4 | Flutter push service, bell with badge, Inbox and Cleared list (businessLedger repository, `lib/notifications/`) | Done (Android built; iOS needs Xcode setup) |
| 5 | More types: report export ready, security alerts (passkey added, password changed), member removed or role changed | Planned |

## API (phase 1)

| Method | Path | Who |
|--------|------|-----|
| `GET` | `/api/v1/organizations/{org}/notifications?view=active\|cleared\|all&limit=20&before=<ISO instant>` | Any active member (own notifications) |
| `POST` | `/api/v1/organizations/{org}/notifications/{id}/read` | Owner of the notification |
| `POST` | `/api/v1/organizations/{org}/notifications/read-all` | Any active member |
| `POST` | `/api/v1/organizations/{org}/notifications/{id}/clear` | Owner of the notification |
| `POST` | `/api/v1/organizations/{org}/notifications/clear-all` | Any active member |
| `GET` | `/api/v1/organizations/{org}/settings/notifications` | Organization admins |
| `PATCH` | `/api/v1/organizations/{org}/settings/notifications` | Organization admins; body `{ "enabled": true, "types": { "ENTRY_APPROVED": false } }`, every field optional |

`GET /notifications` returns `{ "items": [...], "unreadCount": 3, "hasMore": false }`. Each item has `id`, `type`,
`title`, `body`, `link`, `businessId`, `subjectId`, `createdAt`, `readAt` and `clearedAt`. `view` defaults to `active`
(not cleared, what the bell shows). Clearing marks the notification read and keeps it until the retention purge
(V33 adds `cleared_at`).

## Web (phase 2)

- `NotificationBell` sits in the header beside the account menu. It loads the latest notifications through
  `/api/bff/notifications` when the page loads and again whenever the panel opens. No polling, no streaming.
- Clicking a notification marks it read and opens its link with the current scope. "Mark all read" clears the badge.
- Each notification has a clear (×) button, and the panel has "Clear all". Cleared notifications leave the bell.
- The panel footer opens `/notifications`: every notification still kept (All) or only cleared ones (Cleared), newest
  first, 25 at a time with "Load older notifications". Notifications not yet cleared can be cleared there too.
- The Flutter app should offer the same clear action and list, using the same API.
- Settings → Configuration has a Notifications card: the master switch and one switch per type.

## Push (phase 3)

Server configuration (env). Push stays off until it is enabled and a service account is set; the inbox works either way.

| Variable | Purpose |
|----------|---------|
| `NOTIFICATIONS_PUSH_ENABLED` | Send pushes through Firebase Cloud Messaging (default `false`) |
| `FIREBASE_CREDENTIALS_FILE` | Path to the Firebase service account JSON key, mounted as a secret, never committed |
| `FIREBASE_PROJECT_ID` | Optional: the Firebase project; empty uses the key's `project_id` |
| `NOTIFICATIONS_PUSH_POLL_INTERVAL_MS` | How often the worker picks up retries (default `5000`) |

To get the key: Firebase console → Project settings → Service accounts → Generate new private key. With push enabled,
the server refuses to start when the key is missing or is not a service account key.

How it works:

- `NotificationService.publish` writes the inbox rows and, in the same transaction, `PushQueue` adds one
  `PUSH_NOTIFICATION` row to `app.notification_outbox` with the new notification ids. Nothing is queued while push is
  off, or when no recipient has a registered device.
- After commit, `PushWorker` runs `PushOutboxProcessor` on a background thread (the request does not wait for
  Firebase), and a poll every few seconds picks up retries and anything missed. Claiming uses `SKIP LOCKED`, so several
  instances can run.
- At send time each recipient must still have an active account, be signed in somewhere (an active refresh session),
  and not have read or cleared the notification yet. Each device gets one FCM message: the title and body as a visible
  notification, plus `data` with `notificationId`, `organizationId`, `type` and `link`. Android uses high priority and
  the `ledger_notifications` channel.
- `app.notification_push_delivery` records which device got which notification, so a retry never pushes twice.
- FCM `UNREGISTERED`, `SENDER_ID_MISMATCH` or a 400 revokes the device. Rate limits and 5xx are retried after 30s, 60s,
  120s… (up to 10 minutes); a push is given up after 5 attempts or once it is an hour old. The notification is still
  in the inbox.
- Gateways: `FcmPushDeliveryGateway` (FCM HTTP v1, signs in with the service account; no Firebase SDK),
  `RecordingPushDeliveryGateway` in the local and test profiles when push is off, and
  `UnavailablePushDeliveryGateway` otherwise.
- The invitation email worker now claims only `INVITATION_CREATED` rows, so it never picks up a push. Invitation emails
  still have no scheduled retry; that is separate work.

Device API (any signed-in person, for their own devices; tokens are never returned):

| Method | Path | Body |
|--------|------|------|
| `PUT` | `/api/v1/me/devices` | `{ "token": "<FCM token>", "platform": "ANDROID\|IOS\|WEB", "appVersion": "1.4.0", "label": "Pixel 8" }` |
| `GET` | `/api/v1/me/devices` | |
| `DELETE` | `/api/v1/me/devices/{id}` | |

`PUT` returns `{ id, platform, appVersion, label, createdAt, lastSeenAt }`; the app keeps `id`. Registering the same
token again refreshes it; a token registered by someone else moves to them (the phone changed hands). On sign-out the
app sends `deviceId` with `POST /api/v1/auth/logout` (`{ "refreshToken": "…", "deviceId": "…" }`), which stops pushes to
that phone. Sessions that end any other way (password change, removal, expiry) stop pushes too, because sending needs
an active session.

## Flutter client (phase 4)

Packages: `firebase_core`, `firebase_messaging`, `flutter_local_notifications`. A `NotificationService`:

1. `init()` at start: initialise Firebase, create the Android channel, register the background handler.
2. After sign-in: ask for permission (iOS, Android 13+), get the token, `PUT /me/devices`.
3. `onTokenRefresh`: register again.
4. `onMessage` (app in front): FCM shows nothing, so show a local notification and refresh the list and badge.
5. Background or closed: the OS shows it; `onMessageOpenedApp` / `getInitialMessage` open the deep link.
6. Sign-out: send `deviceId` with `POST /auth/logout` (or `DELETE /me/devices/{id}`), then `deleteToken()`.
7. Create the Android channel `ledger_notifications`; tapping a push opens `data.link` in `data.organizationId`.

The app's notification screen reads the same `GET /notifications` API, so phone and web show the same history.
Platform setup: APNs key uploaded to Firebase; `google-services.json` and `GoogleService-Info.plist` per flavour.
