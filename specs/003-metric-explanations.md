# 003 — Metric explanations

## Objective

Provide one consistent, source-aware explanation surface for user-facing health and workout metrics without inventing methods, formulas or thresholds.

## User stories

- As a user, I can understand what a displayed metric means, where it came from and what limitations apply.
- As a user, I can tell whether a value is measured, imported, calculated, estimated, stale or unavailable.

## Approved explanation presentation

Use the approved [Electric Precision visual direction](../docs/DESIGN_SYSTEM.md#approved-visual-direction--2026-12-17).
The redesigned metric cards and charts open their existing metric details, with a consistent,
labeled information affordance at the existing explanation entry point. Keep the shared sheet,
metric definitions, provenance and method requirements, accessibility and existing route semantics.

## Functional requirements

- FR-01: Every supported metric detail screen has a top-right information icon that opens the shared explanation bottom sheet with meaning, unit/scale, method/provenance, aggregation or calculation only when verified, directionality only when supported, personal baseline only when available, interpretation context and limitations.
- FR-02: Content is sourced from METRIC_CATALOG.md and implementation; unknown method details are stated as undocumented rather than inferred.
- FR-03: Show actual record source and freshness where they vary; separate personal baseline from population guidance.
- FR-04: Support missing, stale, estimated, calibration and permission states; do not imply diagnosis or universal thresholds.
- FR-05: Use stable metric identifiers and localization-ready content; validate explanation coverage for metrics exposed by redesigned screens.
- FR-06: Dismissal restores focus and preserves underlying scroll/navigation state.
- FR-07: On Today and other overview surfaces, tapping a metric opens its existing detail route. Overview cards, rings, rows and charts have no separate information icon. On the detail screen, the icon is a trailing header action (top-right in left-to-right layouts) with an accessible label, “About {metric}”.

## Non-functional requirements

- NFR-01: No new dependencies; bottom sheet supports long, scalable content and accessibility semantics.
- NFR-02: Explanation content must not change stored values or calculations.
- NFR-03: Copy is offline and available without account/network.

## Scope and out of scope

In scope: explanation metadata, shared sheet and entry affordances. Out of scope: new calculations, clinical interpretation, recalibration or altering metric provenance.

## UI wireframe

```text
Today or Health [HRV · value/unit · source]
  → HRV detail                         [ⓘ]
    → Explanation sheet
     Meaning | Measurement/method | Personal baseline
     Direction/context | Limitations | Source and freshness
```

## Existing reusable components

Components.kt card/sheet patterns, Palette/Theme, source badges and stale/calibrating labels already used across Today/Health/Trends; catalog docs.

## Affected source files

android/app/src/main/java/com/noop/ui/Components.kt; TodayScreen.kt; HealthScreen.kt; TrendsScreen.kt; WorkoutsScreen.kt; metric/source model locations identified by METRIC_CATALOG.md; android/app/src/test/java/com/noop/ui

## Dependencies on other features

Features 001 and 002 are integrated. The audit uses Android `main` at `22cdbea7` (PR #5,
implementation `e02bea52`). Today, Health, Workout and Trends are primary destinations.
Use the [coverage inventory](../docs/METRIC_EXPLANATIONS_AUDIT.md) for binding
and copy review. Features 004–009 consume the shared pattern as applicable. Feature 008 owns
the Goals destination and its progress semantics.

## Implementation slices

1. **Registry and sheet.** Add a UI-owned registry keyed by explicit stable metric IDs, independent
   of localized labels, enum ordinals and navigation routes. Each entry supplies Android string
   resource IDs for name, meaning, method or documentation gap, unit/scale, interpretation and
   limitations. Model direction with explicit higher/lower/target/context-dependent choices.
   Keep display variants and the original formatters for units and scales. Require evidence for
   a method, a directional claim or a reference period. A translation can reorder complete
   sentences and formatted quantities. Use existing resource and i18n conventions.
2. **Today and Health.** Start with the existing HRV detail route and its shared header.
   Add the icon in the trailing header slot. Bind it to the detail's selected reading or
   range. Preserve the existing card navigation, score breakdowns and settings actions.
   Cover the remaining supported detail routes using the same pattern.
3. **Trends and reuse.** Reuse the detail-header action for supported chart metrics, workout
   statistics and goal progress. Bind the sheet to the selected metric, effective interval
   and available evidence. Keep overview and summary layouts free of new info icons.
   The Feature 008 Goals card opens a workout-count detail for the displayed
   week. That detail owns the explanation action.

Keep a small runtime context beside the static registry. Pass the selected day/instant or
effective range, displayed value/unit, winning source where retained, method and independent
availability/freshness qualifiers. A record can be imported and stale, or estimated and current.
Use existing source labels and the owner’s state, including existing carry/staleness rules.
Distinguish local computation from the providers of its inputs. Show mixed provenance for a
window only when the included inputs establish it. Where a projection keeps only values or
dates, use the known granularity and say more precise attribution is unavailable. Use existing
personal baseline data and show its window wherever the owner exposes it. Omit a personal number
when the baseline is absent and identify its unavailability where interpretation depends on it.
Do not treat a selected historic day, a sparse chart, or a recent sync as evidence of freshness.

Use one tokenized, scrollable Material 3 `ModalBottomSheet` implementation, with a single active
selection in the current screen host and a shared 48 dp information action labeled “About
{metric}.” Reuse Palette, Metrics, NoopType and the existing state presentation where useful.
Provide a heading, explicit Close, system Back and accessibility dismissal. Focus the heading
or Close on opening. Restore keyboard focus to the actual opening control
after dismissal, including duplicate instances of the same metric. Keep the screen in composition,
preserve scroll and tab state, and fall back to the owning section if the opener disappears.
TalkBack verification is outside Feature 003 acceptance. Use text for missing, carried/stale,
estimated, calibrating and known permission-denied states. Continue to show the explanation when
there is no value. Reuse an existing remediation action only when the owner establishes the cause.

All work stays in presentation, resources and verification. The plan requires no new
dependencies, analytics or storage changes, new permissions, or BLE commands.

## Measurable acceptance criteria

- AC-01: Every supported metric shown on Today, Health and Trends can reach its explanation through a metric detail. The detail header has one trailing information icon and overview surfaces have none.
- AC-02: All required fields are populated from verified implementation or explicitly identify undocumented/ unavailable information.
- AC-03: No universal cutoff, formula, or baseline is introduced without evidence.
- AC-04: The bottom sheet is reachable and dismissible by touch, Back and accessibility action. Keyboard focus returns to the opener.

## Automated testing requirements

| Criterion | Automated and review evidence | Demo or connected evidence |
|---|---|---|
| AC-01 | Compare registry keys with independently enumerated production card, tile, detail and chart definitions, including hidden/hosted variants and selected metrics. Fail on missing keys, duplicates or silent generic fallbacks. Compose tests verify the overview has no information icon, opening HRV reaches its detail, and the trailing action opens the correct sheet. At narrow width and 180% font scale, the icon remains visible, unclipped and separate from the title and other actions. | Walk Today default and customized cards, Health contributors and vital detail, Trends weekly/daily cards and metric selectors. Include a workout summary. |
| AC-02 | Validate required resources and explicit unknown modes. Test alternate winners for the same ID, calculated score versus its input provider, calibrated versus candidate SpO₂, imported versus estimated steps, carried day and timestamp retention, mixed versus unattributed chart intervals, and baseline present/absent. Model missing, calibration and denied permissions independently. | Inspect populated data offline with stock Demo seed. Use deterministic test fixtures for unavailable states and alternate providers the stock seed does not contain. Compare sheet text to the actual row/day and selected chart range. |
| AC-03 | Review each method/window and directional or reference claim against the catalog and cited producer. Test context-dependent direction, unsupported method fallback, and unchanged unit conversions. Review the diff for unchanged values, calculations and source selection. | Verify Effort scale changes explain the displayed scale, and verify an age estimate, a sparse trend and an unverified estimate lack unsupported judgments. |
| AC-04 | Connected tests exercise accessible names, 48 dp hit targets, opening, Close, Back, semantics dismissal, keyboard focus return to a specific opener, and retained navigation and scroll. Test long translated text at narrow width and 180% scale. | Walk Dark and Light on seeded Demo, keyboard navigation, long content through the last paragraph, and dismissal from scrolled/selected detail and chart contexts. Capture evidence under ignored `android/captures/003/`. |

Run targeted tests with `Tools/android/Test.ps1` on JDK 17, then connected Demo checks on
the working API 34 emulator configuration used by Feature 002. Include the i18n audit,
full JVM regression suite, both debug builds and independent review of the implementation
diff before acceptance. Record results by criterion in [PROGRESS.md](../docs/PROGRESS.md).

## Manual validation requirements

Use the existing `DemoSeeder` with its deterministic 120-day history relative to
the emulator date. The seeded provider IDs demonstrate display and source switching.
Label seeded values as Demo even when they exercise a named provider or calculation path.

| Scenario | Expected evidence |
|---|---|
| Today with stock Demo data, a selected earlier day, and customized tiles/hosted cards | Charge and Rest bind to the visible day. Effort follows the chosen scale. Tap a metric card to reach its existing detail. The overview keeps its layout and the top-right detail action opens the explanation. |
| Health Monitor, Sleep and vital history | Selected latest/history rows use their own date and provider. Skin temperature states whether the shown value is absolute or a deviation. Verify visually and with keyboard navigation. |
| Trends week selection and Explore range selection | Sheet describes the shown week, effective chart range, and what the count/mean summarizes. Explore uses calendar windows ending on the current local day. If a requested window is empty, the smallest larger window with historical readings is displayed. Missing dates occupy calendar space and break line segments. Dismissal restores focus to the same detail header and keeps window and scroll. Use deterministic sparse history to verify widening. |
| Deterministic Demo test variants for states the stock seed does not guarantee | Swap same-day provider winners, show candidate SpO₂, remove usable calibration nights, pin a carry to its original date, leave an empty metric and simulate an existing permission denial. Verify attribution, actionable state where supported, and access to explanation without a reading. |

## Definition of Done

Shared sheet and coverage checks are implemented, explanations reviewed against verified source evidence, no metric calculation changed, and automated/manual checks pass.

