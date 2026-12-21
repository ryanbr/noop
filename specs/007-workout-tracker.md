# 007 — Workout tracker

## Objective

Preserve the history-first Workout experience and supported live recording. Let users moving from
Alpha Progression bring their completed strength workouts into NOOP and continue training with
their own reusable workout plans.

Parent requirements: [FR-004, FR-003 and FR-009](../docs/REQUIREMENTS.md#3-functional-requirements).
Strength history import and manual planning are product requirements for Feature 007. The
[Swift/Android parity audit](../docs/WORKOUT_PARITY.md) remains the evidence for existing behavior.

## User stories

- As a user, I can browse existing workouts and open their summaries.
- As a user, I can start, observe and finish a workout using supported existing recording behavior.
- As a user, I can distinguish sensor and optional GPS availability.
- As a user moving from Alpha Progression, I can import a local workout-history CSV and review my completed workouts, exercises and sets.
- As a strength trainee, I can create a named plan with multiple reusable workouts, start one and log the sets I actually complete.

## Approved Workout design · 2026-12-17

The [revised strength-oriented workflow](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-2) replaces the initial visual
proposal. The existing Workout tab exposes a prominent plan/start/resume entry alongside
recent source-aware history, activity recording, manual add, filters and import. The approved
screen references are [Workout hub](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-8), [plans](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-65),
[plan overview](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-112), [template editor](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-183),
[active strength log](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-232), [live activity recorder](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-294),
and [saved strength workout](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-341).

- Plans list user-defined names and ordered templates; expose creation, rename, delete,
  reorder, workout editing and start through existing owners.
- Template editing shows ordered exercises and explicit set count, rep target/range, optional
  weight and rest duration. Preserve custom exercise names and actual-versus-target separation.
- Active strength logging displays recorded versus planned sets, current exercise, exercise
  switching, actual weight/reps, pending/logged status and explicit finish/discard controls.
  Reopen an existing draft rather than replacing it. Planned rest duration is contextual.
- Live activity recording presents the existing elapsed time, verified HR/zone, current
  effort, average/peak HR and conditional GPS/sensor fields; preserve existing eligibility,
  pause/resume and end/discard behavior. The ring is visual and must use meaningful bounds
  or a neutral decorative treatment, not imply a goal or zone progress where none exists.
- Completed strength history shows performed exercise/set details and existing edit options,
  provenance and supported stats. Preserve import preview/cancel/duplicate handling and
  standalone activity history. Plan and history controls remain accessible.

AC-10: compare the full approved UI flow to the existing plan/store/recorder behavior,
including offline plan logging, empty/active/resume states, editable completed sets,
history filters, import and unavailable sensors. Verify dark/light, expanded text and
accessible controls. Retain all AC-01–AC-09 contracts. Timer automation, third-party exercise
assets, automated progression, RIR and plan generation are outside the approved UI scope.

## Functional requirements

- FR-01: Workout opens history with a prominent Start Workout action.
- FR-02: Preserve existing manual add/edit, detected and recorded session types, active-session persistence, HR/zone and summary fields as currently supported.
- FR-03: During a session show verified recording state, elapsed duration and available live metrics; handle sensor loss explicitly.
- FR-04: Confirm destructive discard/end actions according to current session behavior; save and display only recorded fields.
- FR-05: Treat GPS, pause/resume, background operation and other iOS parity items as not guaranteed unless code audit verifies them; do not claim parity.
- FR-06: Keep BLE commands and workout effort calculations unchanged. Preserve existing activity records and source-specific editing rules. Any required persistence changes follow the approval, migration and parity rules below.
- FR-07: Import completed workouts from a user-selected Alpha Progression workout-history CSV entirely on device. Verify the supported layout against a representative export before committing to field mappings. Preserve session and exercise order, dates/times, exercise names (including custom names), and recorded set values such as repetitions and weight with units where the file supplies them. Preserve other supported fields when the mapping is unambiguous. Identify unsupported fields, invalid records, and ambiguous dates or units in the preview. Keep absent values unset.
- FR-08: Preview the sessions and sets to add, duplicates to skip and any warnings before writing. Cancel leaves history intact. Confirmed imports save atomically, label the source as Alpha Progression and can be repeated without duplicating prior imports. Keep distinct sessions distinct and preserve existing NOOP records.
- FR-09: Create, rename, edit and delete named plans. Each plan contains an ordered list of named workout templates (for example Upper A, Lower A and Upper B). Users can add, remove and reorder workouts and their exercises, reuse existing exercise names or add custom ones, and set a set count, rep target or range, and optional weight and rest targets. Plans persist across app restarts.
- FR-10: Start a strength session from a template and log actual sets, reps and weights through the existing Lift Log where supported. Finishing creates one completed session. Abandoning a session creates no completed history entry. Template edits affect future sessions and preserve completed records. Actual performance and plan targets remain independently editable through their respective workflows.
- FR-11: Make imported and newly logged strength sessions discoverable from Workout through the existing history or Lift Log routes. Show supported recorded details and use the shared metric explanation pattern for displayed statistics.

## Non-functional requirements

- NFR-01: Active session lifecycle must not be lost on route switch/recreation within existing persistence contract.
- NFR-02: BLE validation on a physical supported strap is required for changed live-session flows.
- NFR-03: No new dependencies or formula changes.
- NFR-04: Import, plan editing and strength logging work offline without a third-party account or network access. Use synthetic or sanitized fixtures in the repository.

## Scope and out of scope

In scope: history-first UI, supported tracker affordances, import of completed Alpha Progression
workouts, and manual multi-workout strength plans with a plan-to-logging flow. Alpha Progression's
[product guide](https://alphaprogression.com/en/blog/alpha-progression-guide) confirms that workout
history is available as a CSV export. A representative export is required to verify the actual
columns, formats and available fields.

Out of scope: importing Alpha Progression plans or body measurements, automatic plan generation,
progression recommendations, calendar scheduling, copying third-party visuals or exercise assets,
formula changes and new strap commands.

Prefer the existing Lift Log session, exercise and program owners after verifying their current
Android and Swift implementations. Audit the existing
[Lift Log program import](../docs/LIFT_LOG_PROGRAM_IMPORT.md) for reusable file selection, preview
and unit handling. The documented program format describes templates, so verify workout-history
mapping separately. Resolve any needed storage additions and their Room/GRDB and backup contracts
before persistence work. Schema changes require separate approval and additive migrations with tests.

## UI wireframe

```text
Workout history                 [Start Workout]
[Plans] [Import workout history]
[Recent] [filters/source]
Date · activity · duration · source → summary/detail
Start → activity choice → recording
Recording: elapsed | HR/zone if available | sensor state
Finish/discard confirmation → saved summary

Import → choose Alpha Progression CSV → review sessions/warnings → confirm
Plans → Upper/Lower → Upper A / Lower A / Upper B
Edit workout → exercises in order → sets, reps, optional weight/rest
Start Upper A → log actual sets → save to history
```

## Existing reusable components

WorkoutsScreen.kt, WorkoutStart.kt, LiveWorkoutScreen.kt, current workout models/storage,
HR zone visualization and source-aware history rows. Verify reusable Lift Log screens, storage,
exercise selection, program editor, session logging and file preview before proposing new owners.

## Affected source files

WorkoutsScreen.kt, WorkoutStart.kt, LiveWorkoutScreen.kt and AppRoot.kt. Identify the existing Lift
Log UI, workout import, repository and test owners during the audit. Update WORKOUT_PARITY.md
with verified reuse and gaps.

## Dependencies on other features

001, 002 and 003 for design, navigation and metric explanations. Verify current workout and Lift
Log capabilities in the parity audit before implementation. The import needs a representative
Alpha Progression workout-history export or a faithful sanitized fixture. Feature 006 is
independent. Deliver the retained tracker, import and plan-to-logging flow in separate reviewable
slices within Feature 007.

## Measurable acceptance criteria

- AC-01: Workout tab lands on history and Start Workout is visually prominent and accessible.
- AC-02: Existing manual/history/active-session workflows remain reachable.
- AC-03: Unavailable GPS/sensor/live values have explicit states and are not represented as zero.
- AC-04: End/discard actions follow existing persistence behavior and summary reflects stored session data.
- AC-05: Any changed recording path is validated on a real strap and documented.
- AC-06: Offline import of a verified Alpha Progression fixture with multiple workouts, a custom exercise and multiple sets produces matching history and set details after app restart, with source, dates and supplied units preserved.
- AC-07: Preview reports malformed records, unsupported fields and duplicates. Cancel and failed saves leave no partial changes. Reimport of the same file adds no copies, and two distinct sessions remain separate.
- AC-08: A user can create a plan with at least two workouts, add and reorder exercises, edit the set and rep targets, and reopen the saved plan after restart. Renaming or deleting a plan preserves completed history.
- AC-09: A user can start a planned workout offline, log actual reps and weight different from the targets, and see one accurate completed history entry after restart. The template retains its targets and subsequent edits leave completed history intact. Discarding an in-progress plan session adds no completed entry.

## Automated testing requirements

Cover existing state-to-UI mapping, summary fields, history, navigation, confirmations and supported
lifecycle behavior. Test the verified CSV dialect and field mapping, unit/date ambiguity, missing
values, duplicate detection and transactional persistence with representative fixtures. Test
plan persistence and template-to-session behavior, including target/actual separation. Add
Room and GRDB migration/parity coverage as applicable for approved schema changes. Keep existing
metric calculation assertions intact.

## Manual validation requirements

Exercise existing history, manual record, start/end/discard, rotation/background as supported,
strap disconnect/reconnect, sensor permissions and GPS availability on representative devices.
Record unverified parity gaps. In offline Demo, preview, cancel, import and reimport a sample
history. Create a multi-workout plan, start a workout and review its saved set details. Check
empty and error states, both themes, larger text and accessible labels.

## Definition of Done

History and live recording preserve existing functionality. The verified Alpha Progression
workout export imports offline and can be retried safely. Users can create a multi-workout plan,
start a template and review the sets they logged. Parity claims have evidence, any storage and
backup decisions are recorded, and all applicable automated, manual and hardware checks pass.

