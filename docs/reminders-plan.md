# Reminders plan

Organization admins set up reminders for things they need to do: a yearly vehicle emission test, a daily payment
review, a quarterly filing. When a reminder is due, every active organization admin gets a notification in the web bell
and in the Flutter app (inbox and push), using the notification pipeline from [ADR-0005](decisions/ADR-0005-notifications.md).

## Decisions

- **Admins only, for now.** Every API call requires `ORG_ADMIN` in the organization. Reminders belong to the
  organization, not to one admin: any admin can see, pause, resume or delete any reminder, and every active admin is
  notified when one is due (including the admin who created it).
- **Fields.** Title (required, ≤ 120), notes (optional, ≤ 1000, shown as the notification body), how often
  (`ONCE`, `DAILY`, `WEEKLY`, `MONTHLY`, `YEARLY`), every N (1–365, ignored for once), start date, time of day, and an
  optional end date (recurring only).
- **Timezone.** Reminders are scheduled in the organization's timezone (`app.organization.timezone`), copied onto the
  reminder when it is created, so later timezone changes do not move existing reminders.
- **Occurrences.** Occurrence *k* is `startDate + k × interval` units at the time of day, counted from the start date,
  so a monthly reminder started on 31 January lands on 28/29 February and goes back to 31 March. A daylight-saving gap
  moves the time forward by the gap.
- **Missed occurrences are not replayed.** If the server was down or the reminder paused, it is sent once and moves to
  the next occurrence after now. Resuming starts from the next occurrence after now.
- **Not a switchable notification type.** `REMINDER_DUE` is delivered even when the organization's notification master
  switch is off and does not appear in Settings → Notifications: the admin asked for it, and pausing or deleting the
  reminder is how it stops.
- **One-time reminders** must be in the future; a recurring reminder may start in the past but must have an occurrence
  left. When no occurrence is left the reminder is **Completed** and stays listed until deleted.

## How it works

```
ReminderDispatcher (every REMINDERS_POLL_INTERVAL_MS, default 60 s)
  └─ in one transaction per batch of 50:
       SELECT due reminders FOR UPDATE SKIP LOCKED     ← several instances are safe
       NotificationService.publishUnswitchableToOrganizationAdmins(REMINDER_DUE, link "/reminders")
         ├─ one app.notification row per active org admin   ← web bell, app inbox
         └─ PushQueue → FCM after commit (when push is on)
       next_run_at = next occurrence after now (NULL → completed)
```

Reminders fire within one poll interval of their time.

## Data (V35)

`app.reminder`: `id`, `organization_id`, `title`, `notes`, `frequency`, `interval_count`, `start_date`, `remind_time`,
`time_zone`, `end_date`, `active`, `next_run_at`, `last_sent_at`, `sent_count`, `created_by_user_id`, `created_at`,
`updated_at`. Status is derived: `next_run_at IS NULL` → Completed, `active = false` → Paused, otherwise Scheduled.

## API

| Method | Path | Notes |
|--------|------|-------|
| `GET` | `/api/v1/organizations/{org}/reminders` | `{ timeZone, items: [...] }`, scheduled first (soonest due), then paused, then completed |
| `POST` | `/api/v1/organizations/{org}/reminders` | `{ title, notes?, frequency, interval?, startDate: "yyyy-MM-dd", time: "HH:mm", endDate? }` → 201 with the reminder |
| `POST` | `/api/v1/organizations/{org}/reminders/{id}/pause` | No-op when already paused or completed |
| `POST` | `/api/v1/organizations/{org}/reminders/{id}/resume` | 409 `REMINDER_COMPLETED` when no occurrence is left |
| `DELETE` | `/api/v1/organizations/{org}/reminders/{id}` | 204 |

Each item: `id`, `title`, `notes`, `frequency`, `interval`, `startDate`, `time`, `endDate`, `timeZone`, `status`
(`SCHEDULED` / `PAUSED` / `COMPLETED`), `nextRunAt`, `lastSentAt`, `sentCount`, `createdByName`, `createdAt`. Errors use
codes `VALIDATION_FAILED` (400, with a message for the form), `NOT_FOUND` (404) and `REMINDER_COMPLETED` (409). Create,
pause, resume and delete are audited (`REMINDER_*`).

Organization admins get the `nav.reminders` capability in the access context.

## Web

- **Reminders** in the secondary navigation (`/reminders`): each reminder with its status, how often, next and last
  reminder, start and end dates, and Pause / Resume / Delete. An **Add reminder** button opens the add page.
- **Add reminder** (`/reminders/new`): the fields above, a live summary ("Every year at 09:00, starting …"), Save and
  Cancel. On save it returns to the list with a confirmation showing the first reminder time.
- BFF routes under `/api/bff/admin/reminders` (org admins only, CSRF on writes, strict body check).
- Clicking a reminder notification in the bell opens `/reminders`.

## Flutter (businessLedger repository)

- More → **Reminders** (org admins only): the same list with Pause / Resume / Delete and an **Add reminder** button
  that opens the add screen (date and time pickers).
- A reminder push or inbox item opens the Reminders screen (`link: /reminders`).

## Not in this phase

- Editing a reminder (pause and delete, then add a new one).
- Reminders for members other than admins, or choosing recipients.
- Lead time ("remind me 7 days before") and email delivery.
