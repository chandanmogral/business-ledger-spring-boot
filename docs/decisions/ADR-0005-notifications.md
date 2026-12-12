# ADR-0005: Notifications (in-app inbox and push)

## Status

Accepted. Phase 1 (inbox, organization settings, approval and member events), phase 2 (web bell and settings) and
phase 3 (Firebase push, V34) are built. Phase 4 (Flutter client) follows. See
[notifications-plan.md](../notifications-plan.md).

## Decision

### The database is the source of truth

Every notification is a row in `app.notification`, one per recipient. The web bell and the app's notification list
read that table. Firebase Cloud Messaging (FCM) only delivers a copy to devices; if a push fails, the notification is
still there on the next refresh.

Notifications are written **in the same transaction** as the action that caused them (an entry submitted, a member
joined). A rolled-back action leaves no notification behind. Push delivery (phase 3) goes through the existing
`notification_outbox`, after commit, with its own worker and retries. A push only goes to people who are signed in on
that device and have not read or cleared the notification yet.

### Two levels of configuration

| Level | Where | What |
|-------|-------|------|
| Server | `business-ledger.notifications.push.*` (env) | Whether push is sent at all, and the Firebase credentials. Off, the inbox still works. |
| Organization | Settings → Configuration (organization admins) | A master switch (`organization_configuration.notifications_enabled`, off by default) and one switch per type (`organization_notification_setting`; a missing row means the type's default). |

Nothing is written while the master switch is off, or while the type is off. Switching a type back on does not
backfill what was missed.

Per-person muting is out of scope for now.

### Who receives what

Notifications go to admins only: organization admins for organization-wide events, and the people who approve for
events in a business. The person who caused the event never receives it.

| Type | When | Recipients |
|------|------|------------|
| `ENTRY_APPROVAL_REQUESTED` | An entry is held for approval, or resent after changes were asked for | Everyone who may approve it now: its business-level approvers, plus organization admins when the rule lets them approve (org admin required, org admin override, or nobody at business level) |
| `ENTRY_APPROVED` | The last required approval posts the entry | Its approvers and organization admins, except whoever gave the final approval |
| `ENTRY_REJECTED` | An approver rejects the entry | Its approvers and organization admins, except the one who rejected |
| `ENTRY_CHANGES_REQUESTED` | An approver sends the entry back | Its approvers and organization admins, except the one who sent it back |
| `MEMBER_JOINED` | Someone accepts an invitation, or an admin adds a user | Organization admins, except the person who joined or the admin who added them |

All types are on by default once the master switch is on.

### What a notification says

The content depends on the use case. Approval notifications show the amount, entry type, ledger and business, because
the approver needs them to decide whether to act now: *"₹25,000.00 invoice waiting for approval · Shop main · Acme
Traders"*. Member notifications show the person's name. Push payloads (phase 3) carry the same title and body plus ids
and a deep link; they never carry descriptions, notes or references.

Each notification has a `link` to the page that deals with it (`/approvals` for waiting or sent-back entries,
`/approvals?tab=history` for decided ones, `/admin` for members), which the web and the app open on click with the
organization scope added. It also keeps `subjectId` (the submission or user) and `businessId` for clients that want to
open the exact item.

### Reading and clearing

`GET /api/v1/organizations/{org}/notifications?view=active|cleared|all&limit=20&before=…` returns the caller's
notifications in that organization, newest first, with an unread count and `hasMore` for the next page. `POST …/{id}/read`
and `POST …/read-all` mark them read. A person only ever sees and changes their own rows. The web loads them when the
page loads and when the bell is opened; there is no streaming. The phone gets them in real time through FCM (phase 3–4).

A person can **clear** a notification (`POST …/{id}/clear`, `POST …/clear-all`). Clearing takes it off the bell and
marks it read, but does not delete it: it stays listed under *cleared* until the retention purge. The bell shows
`view=active` (not cleared). The web's Notifications page (`/notifications`, opened from the bell's footer) shows
`all` or `cleared`, a page at a time, so older notifications past the bell's first page are reachable too. The unread
count only counts notifications that are not cleared.

### Retention

Notifications older than `business-ledger.notifications.retention-days` (default 90) are deleted by a scheduled job.

## Consequences

- Adding a type is an enum value with its default, a call to `NotificationService.publish` where it happens, and
  a label in the web settings card.
- The inbox works without Firebase, so local development and tests need no Firebase project.
- Recipients are resolved when the event happens. Someone who becomes an admin later does not see older
  notifications.
