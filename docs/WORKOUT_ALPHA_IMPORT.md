# Feature 007 Alpha Progression import contract

Verified locally on 2026-12-12 against a user-supplied German workout-history
export. The original stays outside the repository. The test resource
`alpha_progression_de.csv` uses invented values and mirrors the verified syntax.

## Verified dialect

| Record | Mapping |
|---|---|
| UTF-8 BOM, semicolon separator | Decode strictly, honor CSV quoting and escaped quotes, and parse workout blocks in source order. |
| Three-field workout header | Preserve the complete title. Parse the local start as `yyyy-MM-dd H:mm Uhr` with minute precision. Accept duration in `s`, `Min.`, `Std.` or hours and minutes followed by `Std.`. Derive the end only from a valid start and supplied duration. |
| Numbered exercise heading with optional second field | Preserve the heading text after the ordinal and the exercise occurrence in each block. Copy an optional note to the source exercise metadata. Preserve heading suffixes as exported because the file supplies no separate exercise-name field or custom-exercise flag. |
| `#;KG;WDH` | Preserve exported set index, kilograms and integer repetitions. Accept decimal commas. Keep signed loads in their original representation, including `+0` and positive added-weight values. Ordinary unsigned loads populate canonical `weightKg`. Signed loads retain their source value separately so existing Lift Log volume logic does not interpret them as ordinary external weight. |
| `#;WDH` | Preserve set index and repetitions, with weight unset. |
| Dash-only performed fields | Exclude the skipped set from performance history. Report skipped sets in the preview and keep the original set indices of the performed sets. Mixed dash and numeric values require a row warning. |
| Missing timezone, exercise identifiers, HR and GPS | Require an explicit import timezone and preserve the original wall time. Report non-existent or ambiguous local times for resolution. Fields absent from the source remain unset. |

The representative export included multiple workouts recorded in the same
local minute. Start, sport and date cannot identify an import uniquely.
This first dialect covers the German kilogram export. Additional delimiters,
locale formats and pound exports need representative fixtures before support.

## Android import workflow

Open **Workout → Import workout history**, choose the German Alpha Progression
workout CSV, and confirm the time zone used for the recorded workouts.
**Preview import** shows sessions and sets to add, previously imported
workouts, skipped unperformed sets and any record warnings. Cancel leaves
history intact. **Import** saves the reviewed eligible sessions in a single
transaction. **Workout → Strength history** shows the Alpha Progression
source, original start time, duration and recorded exercise and set details.

The verified format has no source record IDs. An unchanged session block keeps
its identity across file renames, repeated imports and timezone selections.
A changed block receives a new identity. A merge of edited exports is outside
this format contract. Imported rows use a stable local source owner so strap
selection and reassignment do not change their identity or visibility.

Android owns the file picker, parser, preview and save flow in this slice.
Apple retains the matching database schema and native Lift Log behavior.
Current Apple screens do not expose this import flow.

## Approved Room and GRDB import schema

Use the existing `liftSession` and `liftSet` owners and keep imported sessions
in Strength history. They do not generate general workout rows or change
effort or activity analytics.

- Add `liftSession.importKey TEXT NOT NULL DEFAULT ''`. Replace
  `idx_liftSession_natural` with a unique index over
  `(deviceId, startTs, sport, importKey)`. The empty key preserves native
  conflicts and native session matching. Update the Swift upsert conflict
  target and explicitly restrict native workout matching to the empty key.
- Add a `liftImportSession` companion keyed by `sessionId`, with
  `source TEXT`, `title TEXT`, `localStart TEXT`, `zoneId TEXT`,
  `offsetSeconds INTEGER` and `sourceOrdinal INTEGER` as required fields.
  The existing session stores resolved start and end. Use the existing
  registry identity and deletion/restore contracts.
- Add `liftImportExercise` keyed by `(sessionId, ord)`, with
  `heading TEXT` and optional `note TEXT`. Add nullable
  `liftSet.importExerciseOrd INTEGER` and a set companion
  `liftImportLoad(setId, valueText, unit)` for loads supplied in the file.
  A set with no weight column has no load row. Existing native rows need no
  backfill.
- Use source ID if a future verified dialect provides it. For this dialect,
  compute a versioned digest of the parsed source block and its occurrence
  among identical blocks. Make the imported session ID deterministic and
  independent of filename, device adoption, selected timezone and later
  edits. Reserve the ID in the database across all registry device IDs, so
  re-keying or an active device change cannot produce a duplicate. Preserve
  the digest on edit. Distinct content in the same minute
  gets its own ID. Indistinguishable overlap between separate exports needs
  a preview conflict instead of a guessed merge.
- Preview without writes. On confirmation, insert new session, exercise,
  set and load rows in one database transaction. Recheck IDs inside the
  transaction. Preserve existing rows on duplicate, conflict or rollback.
  Exercise headings may repeat within a session and retain their own ordinals.

Pin Room and GRDB column order, index and constraint parity. Test existing
native upsert, registry reassignment, session deletion, duplicate timestamps,
reimport with a different timezone, failed transaction rollback and old and
new same-platform backup restore. The database snapshot carries the new rows.
Keep existing foreign-backup rejection and settings codec unchanged. Compare
Swift and Kotlin canonical parser output and import IDs against the same
synthetic fixture.

## Approved strength-plan storage

Keep existing Lift Log programs as workout templates and program items as
ordered exercise targets. Add a `liftPlan` table with stable ID, registry
owner, name and creation/update timestamps. Add `liftPlanWorkout` with
`(planId, ord)` as the key and a program ID. Enforce unique template
membership within a plan. Remove membership when a plan is deleted and
preserve existing template and session snapshots. The active draft copies
ordered targets and display names on start and retains its own stable ID.
The completion transaction writes performed sets and a completed session.
Android keeps the active snapshot in private preferences and writes completed
sessions and actual sets together in Room. The stable local strength owner is
independent of the active strap. Same-platform database backups carry plans and
completed history. Active drafts are local to the current installation.

## Android strength plans

From **Workout → Strength plans**, create a named plan and add one or more
workout templates. Use the up and down controls to order templates and
exercises. A single rep target uses the minimum field. Fill the optional
maximum for a range, and add weight in kilograms and rest in seconds if useful.
The exercise field offers matches from saved local exercise names.

Start a template, choose **Log set** and enter the reps and optional weight
actually performed. Logged sets persist when you leave and reopen the app.
**Resume strength workout** reopens the existing draft. **Finish workout**
confirms the saved session and opens its completed sets. **Discard workout**
removes the draft. Completed strength workouts can be opened from the plan
hub, and their sets can be edited independently of the plan targets.

Removing a workout from a plan unlinks its template. Deleting a plan removes
its memberships and preserves completed history. Renaming or editing a plan
or template affects future workouts. An already started draft uses its saved
template snapshot.
