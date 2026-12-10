# 003 — Metric explanations

## Objective

Provide one consistent, source-aware explanation surface for user-facing health and workout metrics without inventing methods, formulas or thresholds.

## User stories

- As a user, I can understand what a displayed metric means, where it came from and what limitations apply.
- As a user, I can tell whether a value is measured, imported, calculated, estimated, stale or unavailable.

## Functional requirements

- FR-01: Every supported metric entry point opens a shared explanation bottom sheet with meaning, unit/scale, method/provenance, aggregation or calculation only when verified, directionality only when supported, personal baseline only when available, interpretation context and limitations.
- FR-02: Content is sourced from METRIC_CATALOG.md and implementation; unknown method details are stated as undocumented rather than inferred.
- FR-03: Show actual record source and freshness where they vary; separate personal baseline from population guidance.
- FR-04: Support missing, stale, estimated, calibration and permission states; do not imply diagnosis or universal thresholds.
- FR-05: Use stable metric identifiers and localization-ready content; validate explanation coverage for metrics exposed by redesigned screens.
- FR-06: Dismissal restores focus and preserves underlying scroll/navigation state.

## Non-functional requirements

- NFR-01: No new dependencies; bottom sheet supports long, scalable content and accessibility semantics.
- NFR-02: Explanation content must not change stored values or calculations.
- NFR-03: Copy is offline and available without account/network.

## Scope and out of scope

In scope: explanation metadata, shared sheet and entry affordances. Out of scope: new calculations, clinical interpretation, recalibration or altering metric provenance.

## UI wireframe

```text
Metric card [HRV · value/unit · source · info]
  → Explanation sheet
     Meaning | Measurement/method | Personal baseline
     Direction/context | Limitations | Source and freshness
```

## Existing reusable components

Components.kt card/sheet patterns, Palette/Theme, source badges and stale/calibrating labels already used across Today/Health/Trends; catalog docs.

## Affected source files

android/app/src/main/java/com/noop/ui/Components.kt; TodayScreen.kt; HealthScreen.kt; TrendsScreen.kt; WorkoutsScreen.kt; metric/source model locations identified by METRIC_CATALOG.md; android/app/src/test/java/com/noop/ui

## Dependencies on other features

001 foundation; metric inventory in docs/METRIC_CATALOG.md. Consumed by 004–009 as applicable.

## Measurable acceptance criteria

- AC-01: Every metric shown on redesigned Today, Health and Trends screens has a working explanation affordance.
- AC-02: All required fields are populated from verified implementation or explicitly identify undocumented/ unavailable information.
- AC-03: No universal cutoff, formula, or baseline is introduced without evidence.
- AC-04: Bottom sheet is reachable and dismissible by touch, Back and accessibility action; focus returns to opener.

## Automated testing requirements

Unit tests for metric registry completeness and verified/unknown metadata; Compose tests for every explanation state, focus semantics and dismissal; representative tests for dynamic provenance/freshness.

## Manual validation requirements

Inspect explanations against source/catalog for representative calculated, imported, estimated, stale and missing values; verify large fonts and screen reader behavior.

## Definition of Done

Shared sheet and coverage checks are implemented, explanations reviewed against verified source evidence, no metric calculation changed, and automated/manual checks pass.

