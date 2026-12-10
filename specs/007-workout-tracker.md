# 007 — Workout tracker

## Objective

Present existing workout history and recording capabilities through a clear history-first experience, with a prominent Start Workout action and parity gaps explicitly bounded.

## User stories

- As a user, I can browse existing workouts and open their summaries.
- As a user, I can start, observe and finish a workout using supported existing recording behavior.
- As a user, I can distinguish sensor and optional GPS availability.

## Functional requirements

- FR-01: Workout opens history with a prominent Start Workout action.
- FR-02: Preserve existing manual add/edit, detected and recorded session types, active-session persistence, HR/zone and summary fields as currently supported.
- FR-03: During a session show verified recording state, elapsed duration and available live metrics; handle sensor loss explicitly.
- FR-04: Confirm destructive discard/end actions according to current session behavior; save and display only recorded fields.
- FR-05: Treat GPS, pause/resume, background operation and other iOS parity items as not guaranteed unless code audit verifies them; do not claim parity.
- FR-06: Do not alter BLE commands, workouts storage or effort calculations in this UI scope.

## Non-functional requirements

- NFR-01: Active session lifecycle must not be lost on route switch/recreation within existing persistence contract.
- NFR-02: BLE validation on a physical supported strap is required for changed live-session flows.
- NFR-03: No new dependencies or formula changes.

## Scope and out of scope

In scope: history-first UI and supported tracker affordances. Out of scope: unsupported feature parity, new destructive strap commands, formula or schema changes without separate approval and cross-platform plan.

## UI wireframe

```text
Workout history                 [Start Workout]
[Recent] [filters/source]
Date · activity · duration · source → summary/detail
Start → activity choice → recording
Recording: elapsed | HR/zone if available | sensor state
Finish/discard confirmation → saved summary
```

## Existing reusable components

WorkoutsScreen.kt, WorkoutStart.kt, LiveWorkoutScreen.kt, current workout models/storage, HR zone visualization and source-aware history rows.

## Affected source files

android/app/src/main/java/com/noop/ui/WorkoutsScreen.kt; WorkoutStart.kt; LiveWorkoutScreen.kt; AppRoot.kt; workout model/repository/service and tests (verify exact paths); docs/WORKOUT_PARITY.md

## Dependencies on other features

001, 002, 003 for metric explanations. Requires parity audit evidence in WORKOUT_PARITY.md before promising capabilities.

## Measurable acceptance criteria

- AC-01: Workout tab lands on history and Start Workout is visually prominent and accessible.
- AC-02: Existing manual/history/active-session workflows remain reachable.
- AC-03: Unavailable GPS/sensor/live values have explicit states and are not represented as zero.
- AC-04: End/discard actions follow existing persistence behavior and summary reflects stored session data.
- AC-05: Any changed recording path is validated on a real strap and documented.

## Automated testing requirements

Unit tests for existing state-to-UI mapping and summary fields; Compose navigation/confirmation/empty/history tests; lifecycle tests where existing test harness supports them. Do not change metric calculation assertions.

## Manual validation requirements

Exercise history, manual record, start/end/discard, rotation/background as supported, strap disconnect/reconnect, sensor permissions and GPS availability on representative devices; record unverified parity gaps.

## Definition of Done

History-first flow is implemented without changing collection/storage/math, current functionality is preserved, parity claims are evidence-backed and all automated/hardware checks pass.

