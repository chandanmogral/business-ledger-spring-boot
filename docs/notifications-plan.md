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
| 3 | Push: `device_push_token` table, device registration API, `PushGateway` (FCM / unavailable / recording), outbox handler per message type, scheduled outbox retry worker, token cleanup on sign-out and on FCM `UNREGISTERED` | Planned |
| 4 | Flutter `NotificationService` and in-app list (separate repository) | Planned |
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

Server configuration (env):

| Variable | Purpose |
|----------|---------|
| `NOTIFICATIONS_PUSH_ENABLED` | Send pushes at all (default `false`) |
| `FIREBASE_PROJECT_ID` | Firebase project |
| `FIREBASE_CREDENTIALS_FILE` | Path to the service-account JSON, mounted as a secret, never committed |

- `UnavailablePushGateway` is used when push is off, like `UnavailableEmailDeliveryGateway`.
  `ProductionSecurityValidator` checks the credentials exist when push is on.
- `NotificationOutboxProcessor` becomes a dispatcher with one handler per `message_type` (`INVITATION_CREATED`,
  `PUSH_NOTIFICATION`).
- Today nothing retries failed outbox rows: only the after-commit listener dispatches. Phase 3 adds a `@Scheduled`
  worker that retries `FAILED` rows and recovers stale `PROCESSING` ones, which invitation emails also need.
- At send time the worker checks again that each recipient is still an active member, sends with
  `sendEachForMulticast`, and revokes tokens FCM reports as `UNREGISTERED` or `INVALID_ARGUMENT`.

Device API:

| Method | Path | Body |
|--------|------|------|
| `PUT` | `/api/v1/me/devices` | `{ token, platform: ANDROID\|IOS\|WEB, appVersion }` |
| `DELETE` | `/api/v1/me/devices/{id}` | |

Signing out or revoking the session removes that device's token.

## Flutter client (phase 4)

Packages: `firebase_core`, `firebase_messaging`, `flutter_local_notifications`. A `NotificationService`:

1. `init()` at start: initialise Firebase, create the Android channel, register the background handler.
2. After sign-in: ask for permission (iOS, Android 13+), get the token, `PUT /me/devices`.
3. `onTokenRefresh`: register again.
4. `onMessage` (app in front): FCM shows nothing, so show a local notification and refresh the list and badge.
5. Background or closed: the OS shows it; `onMessageOpenedApp` / `getInitialMessage` open the deep link.
6. Sign-out: `DELETE /me/devices/{id}`, then `deleteToken()`.

The app's notification screen reads the same `GET /notifications` API, so phone and web show the same history.
Platform setup: APNs key uploaded to Firebase; `google-services.json` and `GoogleService-Info.plist` per flavour.
