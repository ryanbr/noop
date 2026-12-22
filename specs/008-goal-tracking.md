# 008 — Goal tracking

## Objective

Add explicit user-defined goal setup and progress using existing measurements, and make the Goals tab visible only after the complete workflow is functional.

## User stories

- As a user, I can define a measurable target and period that I understand.
- As a user, I can inspect progress based on available records and identify missing data.
- As a user, I can pause, edit or remove a goal without rewriting health records.

## Approved Goals design · 2026-12-17

[Goals screen](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-294). Present an accessible Create goal action, grouped
active and paused user-defined goals, and a circular indicator for a known weekly minimum
and saved workout count. Include the current period, saved timezone/source, actual progress
and eligible remaining amount and status. Preserve target changes effective next week,
partial-period and paused semantics, no-data states, history, explanation and existing
create/edit/pause/resume/delete flows. AC-06: verify progress and all original actions in the
approved visual hierarchy, including active, paused, incomplete and empty data in both
themes and at enlarged text. Keep the existing counting and backup contract unchanged.

## Functional requirements

- FR-01: Before implementation, resolve goal types, units, periods, directionality, progress aggregation, edit/history and backup behavior.
- FR-02: Allow create/view/edit/pause/resume/delete flows only for supported goal types and validate target/period inputs.
- FR-03: Progress is computed from existing recorded measurements using an explicitly reviewed rule; do not derive new health metric calculations.
- FR-04: Distinguish no data, incomplete period, paused goal and achieved/not achieved states; never fabricate progress or generic thresholds.
- FR-05: Persist goals via additive versioned schema only after Room/GRDB parity and backup whitelist review; no existing migration mutation.
- FR-06: Provide the Goals workflow through More during verification. Expose a primary tab only when create-to-progress-to-manage functionality and persistence tests pass.

## Non-functional requirements

- NFR-01: Goals remain local/offline and user-controlled.
- NFR-02: Goal operations must not modify source health records.
- NFR-03: Data migration must preserve existing records and pass cross-platform schema review if shared contract applies.

## Scope and out of scope

In scope: user-defined goals and their progress UX. Out of scope: goal suggestions, default targets, coaching, changes to analytics, social or cloud sharing, and notifications (010).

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

Palette/Components metric cards and progress indicators only when a verified denominator exists; existing metric selectors, date and source model patterns. The accepted initial workflow below provides the goal model and source contract. The redesign reuses it.

## Affected source files

Candidate new android/app/src/main/java/com/noop/data/Goal*.kt and ui/GoalsScreen.kt; AppRoot.kt; Room database/entity/DAO/migrations; BackupSettings.kt equivalent codec; Swift GRDB twin if shared storage contract applies; tests

## Dependencies on other features

Features 001–003 provide design tokens, navigation and metric explanations. Features 005 and 006 provide surrounding health and trend context. The first goal uses existing Workout history independently of Feature 007. Feature 010 may consume goal events in future work.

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


## Approved initial contract

This contract implements [FR-007](../docs/REQUIREMENTS.md#fr-007--personal-goal-tracking-p1) following the approval recorded in [DECISIONS.md](../docs/DECISIONS.md).

- The measure is a user-entered positive whole number of saved workouts per week. The direction is
  at least the target. Reuse the Workout history source and its canonical duplicate selection.
  Count completed positive-duration rows by the retained row's start timestamp. The history
  pipeline includes recorded and manual sessions, Apple Health, Health Connect, Hevy/Liftosaur,
  FIT/GPX/TCX imports, and the grandfathered saved detections retained by Workout history. The WHOOP union collapses identical start and sport keys, and history
  collapses matching rows with the same normalized sport and more than half of the shorter
  session in common, including overlaps from the same source. Distinct sessions remain separate. Dismissed
  records, unsaved candidates, templates and active sessions contribute nothing.
- The period runs from Monday local midnight inclusive to the next Monday exclusive. Capture the goal's
  time zone at creation so travel does not reassign past records. Resolve each boundary as a
  calendar date in that zone to handle daylight saving transitions. A workout spanning a boundary
  counts in the week it began, once it finishes.
- Track from creation or resume. Skip starts during paused intervals and mark
  midweek creation or any paused interval as partial coverage. A paused goal displays its paused
  state. Apply target edits at the next week boundary and retain historical target versions.
  Delete the goal and its own history together. Recompute progress from current source records,
  allowing late imports and source edits to correct prior counts.
- Show the recorded count and its provenance. Distinguish an open week, partial
  tracking, and a week without eligible records. A closed, fully tracked week with records
  can show met or missed based on the saved count. A closed partial week can establish that
  a minimum was met, but a shortfall remains partial. Saved history cannot establish whether
  an unrecorded workout took place.
- Feature 007 structured Lift Log history and Alpha Progression imports require
  a verified completed-session projection and identity rules across Workout history and Lift Log.
  Sleep staging and imported sleep duration need a decision on sleep window, naps, and missing
  nights. Step entries include device counters and estimated or imported series; their daily
  totals and coverage need a separate goal contract.
- Use an additive Room migration for goal definitions, target versions and
  tracking intervals. Android .noopbak contains the Room database snapshot and has a platform
  restore gate, so goal records round-trip through Android SQLite. The paired settings.json
  whitelist and Apple GRDB schema retain their existing contract for this Android-only feature.

## Verification map

| Criterion | Planned evidence |
| --- | --- |
| AC-01 | Compose create, inspect, validation, edit, pause, resume and delete; seeded Demo restart; confirm source workouts remain unchanged. |
| AC-02 | Compose assertions for workout count unit, user target, displayed week and accessible explanation; inspect both themes and large text. |
| AC-03 | JVM cases for imports, duplicate history, exact start/end boundaries, DST, empty or partial periods, and met/missed outcomes; seeded Demo and empty-record walkthrough. |
| AC-04 | Room migration from the preceding schema, DAO transactions and restart, Android backup round-trip, and review of the Apple and settings whitelist contracts. |
| AC-05 | Initial four-tab gate evidence and final five-tab navigation tests; verify Goals and notification-target routing on the redesigned screen. |
| AC-06 | Seeded Demo Compose flow verifies grouped active and paused goals, known-target progress ring and text, saved count and remaining amount, source and saved zone, empty and partial states, previous-week navigation and all management actions. Inspect dark, light and 150% font captures; obtain visual approval. |

Before merge, run the full Android JVM suite, assemble both debug flavors and record independent
review of the implemented diff. Keep Demo screenshots in the ignored android/captures directory.

