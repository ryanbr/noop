# 005 — Health overview

## Objective

Provide a unified Health entry point for sleep, stress, hydration and available vital metrics while keeping source and interpretation explicit.

## User stories

- As a user, I can find sleep, stress, hydration and vitals in one health area.
- As a user, I can open a metric detail and understand its provenance and limitations.

## Approved Health design · 2026-12-17

[Health screen](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-92). Use a prominent Sleep card with the existing Rest
score ring, asleep duration, relevant date, provenance and details. Present HRV, resting HR,
respiratory rate and blood oxygen as compact vital cards when available, with explicit missing
states and units. Stress shows its recorded daily score on the existing 0–3 scale and applicable
interpretation. Hydration shows the actual logged total and its existing applicable target
when enabled. Disabled tracking displays the Settings route; no data stays explicit.
The Health Monitor row opens its existing route and does not invent an aggregate score.
All metric cards retain detail and explanation access. Health landing remains passive and
does not initiate live HR. AC-05: verify the approved visual hierarchy and at-a-glance values
against current source projections, including disabled, stale and missing states, both themes,
large text and all original routes.

## Functional requirements

- FR-01: Group Sleep, Stress and Hydration under Health navigation while retaining existing feature routes and behavior.
- FR-02: Show only metrics/features implemented and available for the user; organize by category and date/range where supported.
- FR-03: Each metric value exposes unit, timestamp/period, source/freshness and explanation link where applicable.
- FR-04: Keep detailed sleep, stress and hydration workflows reachable from Health.
- FR-05: Do not create a hydration estimate, clinical grouping, or unsupported status from absent data.

## Non-functional requirements

- NFR-01: No changes to analytics, sensor collection, database records or sync.
- NFR-02: Health summary remains usable offline and with partial data.
- NFR-03: Layout supports long lists and larger text.

## Scope and out of scope

In scope: Health overview and organization. Out of scope: changing metric computation, adding sensors, or making unsupported health claims.

## UI wireframe

```text
Health · date/range
Sleep: existing summary → detail/explanation
Stress: available summary → detail/explanation
Hydration: available feature/value → detail
Vitals: HRV · RHR · respiration · SpO₂ when present
Sources · stale/missing/estimated states
```

## Existing reusable components

HealthScreen.kt, existing SleepScreen/StressScreen/HydrationScreen routes, vital signs screens, Components.kt cards/rings and provenance/status components.

## Affected source files

`HealthOverview.kt`, `HealthOverviewLogic.kt` and the `HealthHome` binding in `AppRoot.kt` are
the primary Android UI files. Existing feature screens and explainability
components supply the projections and interactions described below. Touch
those files only for the smallest necessary presentation reuse. Add focused
projection and connected tests.

## Dependencies on other features

001, 002, 003. Today (004) may link into Health.

## Measurable acceptance criteria

- AC-01: Health navigation exposes Sleep, Stress and Hydration entry points.
- AC-02: No existing detail route is removed or rendered twice as a competing source of truth.
- AC-03: Each displayed metric has unit, applicable provenance/freshness and explanation access.
- AC-04: Partial and empty data render without invented values.
- AC-05: The approved at-a-glance hierarchy, existing detail links and source-aware values are usable in both themes and at 180% text.

## Automated testing requirements

Compose tests for group navigation, route reachability, empty/partial data and metric explanation links; mapping tests for provenance state.

## Manual validation requirements

Trace each grouped entry to its existing screen; inspect full, partial and empty datasets; confirm no values were added or recalculated.

## Definition of Done

Health grouping is live, existing workflows remain accessible, data presentation is source-aware and tests/review pass.

## Android source audit and implementation plan · 2026-12-11

This plan implements [FR-002, FR-003, FR-005 and FR-009](../docs/REQUIREMENTS.md)
within the Health landing screen. [PD-04 and NAV-01](../docs/DECISIONS.md) govern
grouping and passive navigation. [Feature 003’s audit](../docs/METRIC_EXPLANATIONS_AUDIT.md)
and the [metric catalog](../docs/METRIC_CATALOG.md) govern explanation content.
The [design system](../docs/DESIGN_SYSTEM.md) governs layout and state presentation.

### Route inventory

| Existing entry | Destination and behavior to retain |
|---|---|
| Health tab | `Destination.HealthHome` → `HealthOverview`. AppRoot pushes the selected destination on the active stack. Keep the 002 tab restoration and Android Back behavior. |
| Sleep | `Destination.Sleep` → `SleepScreen`. Preserve historical nights, split sleep and naps, night detail, marks and correction flows, Alarms and the journal link into Insights. Sleep and its historical navigation remain available with sparse or absent data. |
| Stress | `Destination.Stress` → `StressScreen`. Preserve the daily model, historical trend, intraday timeline and Breathe callback where offered. The detail owns its loading and empty states. |
| Hydration | `Destination.Hydration` → `HydrationScreen`. The hub shows a Settings action when tracking is off, Today respects the same preference, and AppRoot pops an attempted disabled destination. Preserve the Settings action, route guard, quick and custom log, undo, clear and history. |
| Vital Signs | `Destination.VitalSigns` → `VitalSignsScreen` → `vital_detail/{key}` → `VitalDetailScreen`. The existing hub links directly to the Health Monitor. Add a Vital Signs launcher using the existing route and keep its key mapping, history, range controls and per-reading provenance. |
| Health Monitor | `Destination.Health` → `HealthScreen` → the same vital detail route, Lab Book, Fused Record and Settings where offered. The monitor owns realtime HR acquisition/release, the existing manual sync gate, fitness and vitality readouts, cycle opt-in and its operational states. |
| Today and other callers | Current AppRoot bindings let Today push Health Monitor, Sleep, Stress, gated Hydration and focused vital details. Coupled also opens Sleep. Preserve these pushes, their caller-specific Back behavior and existing More entries. These callbacks are present in the integration baseline. |

### Data inventory

| Area | Current owner, time and units | Presentation contract for the landing page |
|---|---|---|
| Sleep | `SleepScreen` uses `recentDays`, imported and computed session unions for the active strap, and stored sleep series. Its per-block view prefers imported sessions for covered days and fills from computed sessions. The selected night exposes wake day and session start/end; asleep/in-bed, stages, need and debt are durations; Rest is 0–100; efficiency and stage shares are percentages. | Show one asleep duration and its wake day only when the existing night projection can supply the matched duration and source. Use the actual provider or local calculation context. A daily row or the active device alone cannot identify the selected session's source. Keep stages and scores in Sleep; preserve that screen's freshness handling for sync, calculation, expected missing night and earlier nights. Bind `SleepDuration` to the same displayed night. |
| Stress | `StressModel.build(recentDays, stored)` owns the daily 0–3 proxy. The detail reads the `my-whoop/stress` day-keyed series and falls back to the existing personal RHR/HRV baseline model. `DaytimeStress` uses banked HR/R–R and existing motion masking for scored local waking hours. Optional advanced readouts stay in detail. | Show the daily headline only if its day and method branch travel with the value through one shared presentation projection. Identify older days and known provenance, and describe modeled stress as a proxy. A series namespace alone cannot establish field-level origin. Use `Stress`; keep hourly gaps, last scored hour, time in band and calibration copy in detail. Scores of zero are valid; absent model or incomplete inputs stay unavailable. |
| Hydration | `HydrationStore` owns logged totals and imported Health Connect water, already included in the total. `HydrationScreen` uses today's local date and seven-day history. Storage and quick/custom amounts use mL; existing formatters can render L. `HydrationGoal` uses profile and optional daily Effort for the detail target. | Show today's logged volume after a successful read. A successful empty log may be described as “No intake logged today”; retain a genuine zero where the projection establishes it. Loading/read failure must remain distinguishable from a successful zero. Use matching local-log / Health Connect context when known and `Hydration` explanation. Keep goals, progress and write controls in detail. |
| Nightly vitals | `latestVitals` in `HealthVitalsLogic.kt` resolves values from existing daily history and marks reading dates. HRV is ms, resting HR bpm, respiration breaths/min, SpO₂ percent and skin temperature °C/°F or baseline deviation. `buildVitalDetail` and `buildSeriesVitalDetail` own per-key readings and history, with `VitalReading` attribution and source labels. | Start with a Vital Signs launcher. Promote individual values only where the existing projection can establish the same field, date, method and source, using `Hrv`, `RestingHr`, `RespiratoryRate`, `Spo2` and matching temperature context. Preserve the existing freshness eligibility and date per field. Never label a merged day owner as the field provider without evidence. Preserve the SpO₂ candidate toggle and unverified-estimate qualifier wherever that candidate is shown. |
| Live and extended vitals | Health Monitor/Vital Signs own live HR (bpm), zones and % of configured max HR. Existing series own Fitness Age (years), VO₂ max (mL/kg/min) and Vitality (0–100), with existing period, estimator and readiness context in their screens. | Leave these in their current destinations. Overview entry does not subscribe to live HR or trigger analytics work. Existing profile, experimental and provider gates remain in force. |

### Layout and slices

1. Extend the existing passive `HealthNavigationScreen` at the `HealthHome`
   binding. Use the existing scrollable column, with Sleep, Stress and conditional
   Hydration rows followed by Vital Signs and Health Monitor. Keep other
   existing entries and callbacks in their current order where possible.
   Reuse the current scaffold, cards, text, spacing and 48 dp actions. Each
   row keeps its detail action even when its summary is empty or loading.
2. Add optional secondary readings to those existing rows. Start with Sleep
   duration and logged Hydration. Share the existing projection or extract the
   smallest UI-only read projection from its current owner where necessary.
   Keep date, unit, value and attribution together. Add Stress only after
   demonstrating agreement with the detail headline for stored, calculated and
   unavailable states. Keep vital rows link-only if exact matched provenance
   would require a second resolver or broad refactor. Use per-reading dates
   because local day, wake day and last valid night can differ. The existing
   detail controls own history and ranges.
3. Route each visible metric to its existing detail. Use Feature 003’s top-right
   detail header information icon to open the shared sheet. Attach the actual reading,
   period, applicable source and availability to the shared context. A missing
   field may retain the detail row with concise state copy. Reuse shared state
   messages for loading and gaps. Avoid recreating detail charts or actions.
4. Verify the integrated diff and record evidence below each criterion in
   [Progress](../docs/PROGRESS.md). Application changes are limited to Android
   UI/navigation bindings and focused tests. No new dependency is required.

### Verification by criterion

| Criterion | Automated and manual evidence to collect |
|---|---|
| AC-01 | Launch Demo on Today, select Health and open Sleep, Stress and enabled Hydration. Assert destinations through the real nav graph. Repeat with empty data and with Hydration disabled, including a direct attempted push. Verify system Back, tab switching and restoration with a detail open. |
| AC-02 | Exercise Vital Signs, a supported `vital_detail` key, Health Monitor and its existing exit paths. Regress Today, More and Coupled launchers plus Sleep → Alarms/Insights, Stress → Breathe and Hydration logging/history. Compare values and dates against their owning detail on the same fixtures. Review that opening Health does not enter the monitor, request realtime HR or sync. |
| AC-03 | Assert value/unit/date, source and freshness in the Compose semantics and sheet. Test source mapping for imported, local, unknown and gated candidate estimates as applicable to values shipped. Open each visible value's explanation, verify the registry ID and context, close with button and Back, and verify focus returns to its opener. Confirm navigation still opens the detail. |
| AC-04 | Exercise full, partial and genuinely empty fixture sets. Assert independent row state, retention of eligible launchers, dated older values, gaps and no fabricated zero. Cover a legitimate zero, and distinguish loading and read failure from a successfully read empty log. Repeat with Bluetooth unavailable and airplane mode. |

Use the seeded Demo build for full history. Opt into Hydration and add a known
log through its normal flow since the standard seed has no hydration entries.
For partial data, prepare an isolated Demo fixture with one usable night,
an older vital reading, missing fields, insufficient Stress inputs and an empty
hydration log. Add focused variants for a stored zero stress value, mixed
hydration sources and SpO₂ gating if displayed. For genuinely empty data, use
an isolated connected-test fixture that suppresses automatic Demo seeding;
clearing app data alone can reseed it. Keep fixture creation separate from
production seeding.

Use the Windows `Tools/android` scripts with JDK 17. Run targeted projection
tests and connected Demo checks on the API 34 validation emulator, then the
full JVM suite and both debug builds before merge. Inspect full, partial and
empty in light and dark, at default and 180% text scale on a narrow device.
Check wrapping, scroll reachability, contrast, TalkBack order, 48 dp actions,
and focus restoration. Record test conditions and screenshots under
`android/captures/005/`. Obtain independent diff review before acceptance.

