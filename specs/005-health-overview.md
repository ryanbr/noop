# 005 — Health overview

## Objective

Provide a unified Health entry point for sleep, stress, hydration and available vital metrics while keeping source and interpretation explicit.

## User stories

- As a user, I can find sleep, stress, hydration and vitals in one health area.
- As a user, I can open a metric detail and understand its provenance and limitations.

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

android/app/src/main/java/com/noop/ui/HealthScreen.kt; AppRoot.kt; existing sleep/stress/hydration/vital screens; Components.kt; data/analytics read models (verify exact owners); UI tests

## Dependencies on other features

001, 002, 003. Today (004) may link into Health.

## Measurable acceptance criteria

- AC-01: Health navigation exposes Sleep, Stress and Hydration entry points.
- AC-02: No existing detail route is removed or rendered twice as a competing source of truth.
- AC-03: Each displayed metric has unit, applicable provenance/freshness and explanation access.
- AC-04: Partial and empty data render without invented values.

## Automated testing requirements

Compose tests for group navigation, route reachability, empty/partial data and metric explanation links; mapping tests for provenance state.

## Manual validation requirements

Trace each grouped entry to its existing screen; inspect full, partial and empty datasets; confirm no values were added or recalculated.

## Definition of Done

Health grouping is live, existing workflows remain accessible, data presentation is source-aware and tests/review pass.

