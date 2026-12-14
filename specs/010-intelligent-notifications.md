# 010 — Intelligent notifications

## Objective

Provide optional, user-controlled notifications for actionable local goal or recommendation events while preserving existing alarm and device notification behavior.

## User stories

- As a user, I can choose whether eligible guidance notifications are enabled.
- As a user, I receive a useful notification at an appropriate time without repeated or stale alerts.
- As a user, I can set quiet hours manually or have them follow my planned bedtime and wake time.
- As a user, I can open the relevant local screen from a notification.

## Functional requirements

- FR-01: Inventory existing notification channels and schedulers before change; do not replace alarms, wind-down reminders, smart alarm, foreground service or connection notifications.
- FR-02: Define categories, user opt-in, quiet hours, freshness/eligibility, deduplication, delivery windows and tap destination before enabling new alerts.
- FR-03: Notifications are generated locally from deterministic recommendations or user-defined goal events; no remote push/server.
- FR-04: Respect Android notification permission and channel settings; explain disabled/denied state without blocking core app use.
- FR-05: Deduplicate stable events across process restarts and avoid notifications from stale, missing or superseded evidence.
- FR-06: Do not send health details on lock screen beyond user-configurable Android visibility.
- FR-07: Offer **Fixed hours** and **Follow sleep schedule** for goal and daily guidance notifications. In sleep-linked mode, use NOOP's existing planned bedtime and wake-time resolution, including applicable day overrides. Show the effective window and update it when the sleep schedule or local time zone changes. Resolve overnight windows as one bedtime-to-wake interval. This mode uses the planned sleep window and adds no sleep sensing or Bluetooth activity.
- FR-08: If the sleep window is unavailable, use the user's saved fixed quiet hours. If none are set, pause the affected notifications until a valid schedule or fixed window is available. Explain the fallback in Settings. Recheck quiet hours and event freshness at delivery time. Existing alarm, wind-down and connection notifications keep their current behavior.

## Non-functional requirements

- NFR-01: No telemetry/network dependency; low battery and scheduling overhead.
- NFR-02: Notification work is idempotent and safe across reboot, app update and permission changes.
- NFR-03: Existing alarms and BLE lifecycle remain unchanged.

## Scope and out of scope

In scope: optional notification policy and local scheduling for 008/009. Out of scope: cloud push, altering existing alarms, diagnosis or guaranteeing exact delivery time beyond OS scheduling.

## UI wireframe

```text
Settings → Notifications
[ ] Goal progress
[ ] Daily guidance
Quiet hours → ( ) Fixed hours  (●) Follow sleep schedule
Tonight · Planned bedtime 22:30 → Wake time 06:45
Privacy preview · permission state
Notification: title · concise action · tap → relevant detail
```

## Existing reusable components

Existing notif package, WindDownScheduler.kt, SmartAlarmScheduler.kt, notification settings/channel patterns and AppRoot deep/context routes. These are infrastructure only, not an existing unified policy.

## Affected source files

android/app/src/main/java/com/noop/alarm/WindDownScheduler.kt; SmartAlarmScheduler.kt; notif/; Settings screen and AppRoot.kt; candidate local scheduler/policy; tests

## Dependencies on other features

001/002 for surfaces and destinations; 008 goal events and/or 009 recommendations. Must audit existing notification behavior before integrating.

## Measurable acceptance criteria

- AC-01: User can independently enable/disable each approved category.
- AC-02: Quiet hours, permission denied, stale evidence and duplicate events follow documented policy.
- AC-03: Each delivered notification opens the intended local destination and does not expose more data than configured.
- AC-04: Existing smart alarm, wind-down and connection notification tests/behavior remain unchanged.
- AC-05: No network request is made to create or deliver notification.
- AC-06: Follow sleep schedule uses the effective bedtime-to-wake interval, including across midnight and on an override day. Schedule and time-zone changes apply before delivery. An unavailable schedule uses the saved fixed window or pauses goal and guidance notifications with an explanation. Fixed hours remains independently selectable.

## Automated testing requirements

Unit tests for eligibility, quiet hours, event identity/deduplication and stale/missing data. Cover both quiet-hours modes, bedtime and wake boundaries, overnight and override windows, schedule and time-zone changes, and missing-schedule fallback. Include scheduler tests for rescheduling/reboot where the harness exists, notification intent/channel tests, and regression coverage for existing schedulers.

## Manual validation requirements

Test permission granted/denied, channel changes, both quiet-hours modes, a changed or unavailable sleep schedule, repeat events, reboot/app restart, tapping routes and lock-screen visibility. Verify existing alarm flows.

## Definition of Done

Policy is documented and user controlled, local scheduling is idempotent, existing notification behavior passes regression checks and manual OS/device validation is recorded.

