# 004 — Today dashboard

## Objective

Make Today the useful, source-aware daily landing page for current health summaries, relevant activity and available guidance.

## User stories

- As a user, I can quickly understand today’s available recovery, sleep, strain and relevant vital context.
- As a user, I can move from a summary to its details, Coach or Insights without losing context.
- As a user, I can see freshness and missing data clearly.

## Functional requirements

- FR-01: Today is the default landing route.
- FR-02: Present existing daily values and trends only when available, with unit, date/context, provenance and stale/calibration state as relevant.
- FR-03: Provide links to Health and metric explanations; integrate Coach and Insights entry points into Today without duplicating their existing detailed features.
- FR-04: Show recommendation content only when the deterministic recommendation feature has a valid item; otherwise omit the region or show a transparent insufficient-data state.
- FR-05: Preserve existing sync/connection status and quick actions without claiming success before the underlying operation confirms it.
- FR-06: Retain existing dashboard customization where compatible.

## Non-functional requirements

- NFR-01: Offline local data remains visible; refresh/sync behavior and BLE ownership do not change.
- NFR-02: Scrolling remains responsive with live data updates.
- NFR-03: No fabricated or zero-filled metrics.

## Scope and out of scope

In scope: dashboard composition and routes. Out of scope: new metric formulas, BLE/sync changes, recommendation rules (009), or replacing Coach/Insights.

## UI wireframe

```text
Today · date                         Profile
Connection/sync state
Recovery summary + explanation
Sleep | Strain cards
Relevant vitals / trend
Daily recommendation (when valid)
Coach · Insights shortcuts
[Today] [Health] [Workout] [Trends] [Goals later]
```

## Existing reusable components

TodayScreen.kt, AppViewModel.kt, Components.kt (RecoveryRing, InsightCard), existing connection/sync status and chart components.

## Affected source files

android/app/src/main/java/com/noop/ui/TodayScreen.kt; AppRoot.kt; AppViewModel.kt; Components.kt; related analytics/data read models (verify by metric catalog); UI tests

## Dependencies on other features

001, 002, 003. 009 supplies optional recommendation card content.

## Measurable acceptance criteria

- AC-01: Cold start shows Today.
- AC-02: Each displayed value includes its actual unit and relevant source/freshness state.
- AC-03: Unavailable values are not rendered as zero.
- AC-04: Coach and Insights have visible Today entry points and retain their detailed routes.
- AC-05: Dashboard renders with no network and with partial/no imported or synced data.

## Automated testing requirements

Compose tests for default route, value/empty/stale states, route actions and recommendation absent/present states; view-model tests for mapping existing values without changing calculations.

## Manual validation requirements

Review after fresh install, populated data, partial/stale data, offline state, active connection and font scaling; verify source text against records.

## Definition of Done

Today uses existing data paths, exposes Coach/Insights, handles all data states, preserves operations and passes automated/manual review.

