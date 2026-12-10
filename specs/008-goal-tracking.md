# 008 — Goal tracking

## Objective

Add explicit user-defined goal setup and progress using existing measurements, and make the Goals tab visible only after the complete workflow is functional.

## User stories

- As a user, I can define a measurable target and period that I understand.
- As a user, I can inspect progress based on available records and identify missing data.
- As a user, I can pause, edit or remove a goal without rewriting health records.

## Functional requirements

- FR-01: Before implementation, resolve goal types, units, periods, directionality, progress aggregation, edit/history and backup behavior.
- FR-02: Allow create/view/edit/pause/resume/delete flows only for supported goal types and validate target/period inputs.
- FR-03: Progress is computed from existing recorded measurements using an explicitly reviewed rule; do not derive new health metric calculations.
- FR-04: Distinguish no data, incomplete period, paused goal and achieved/not achieved states; never fabricate progress or generic thresholds.
- FR-05: Persist goals via additive versioned schema only after Room/GRDB parity and backup whitelist review; no existing migration mutation.
- FR-06: Expose Goals in primary navigation only when create-to-progress-to-manage functionality and persistence tests pass.

## Non-functional requirements

- NFR-01: Goals remain local/offline and user-controlled.
- NFR-02: Goal operations must not modify source health records.
- NFR-03: Data migration must preserve existing records and pass cross-platform schema review if shared contract applies.

## Scope and out of scope

In scope: user-defined goals and their progress UX. Out of scope: prescriptive defaults, changing analytics, social/cloud sharing or notifications (010).

## UI wireframe

```text
Goals (tab appears when feature complete)
[Create goal]
Active goal · user target/unit · period
Progress from available records · provenance
[Edit] [Pause] [History]
Empty/no-data/paused states
```

## Existing reusable components

Palette/Components metric cards and progress indicators only when a verified denominator exists; existing metric selectors, date and source model patterns. No functioning goal model is verified.

## Affected source files

Candidate new android/app/src/main/java/com/noop/data/Goal*.kt and ui/GoalsScreen.kt; AppRoot.kt; Room database/entity/DAO/migrations; BackupSettings.kt equivalent codec; Swift GRDB twin if shared storage contract applies; tests

## Dependencies on other features

001–003 plus 005/006 for metric selection/context. Requires accepted goal semantics, schema and backup decisions before persistence. 010 may consume goal events.

## Measurable acceptance criteria

- AC-01: User can create, inspect, edit, pause/resume and delete each supported goal type.
- AC-02: Goal target and period are visible with unit and definition.
- AC-03: Progress is reproducible from identified existing records and handles missing/partial data explicitly.
- AC-04: Room migration is additive, tested and reviewed against GRDB/backup contracts.
- AC-05: Goals tab remains hidden until all preceding workflow criteria pass.

## Automated testing requirements

Unit tests for supported progress aggregation, period boundaries and missing records; Room migration and DAO tests; Compose flow/validation/state tests; backup codec parity tests if persisted goal data is included. Do not weaken existing metric tests.

## Manual validation requirements

Create and edit supported goals, test no-data/partial/completed periods, pause/resume/delete, app restart/backup restore and local-only operation.

## Definition of Done

Goal semantics are decided, persistence is additive and parity-reviewed, workflows and tests pass, and only then is the Goals tab enabled.

