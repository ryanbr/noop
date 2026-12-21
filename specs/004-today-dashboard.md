# 004 — Today dashboard

## Objective

Make Today the useful, source-aware daily landing page for current health summaries, relevant activity and available guidance.

## User stories

- As a user, I can quickly understand today’s available recovery, sleep, strain and relevant vital context.
- As a user, I can move from a summary to its details, Coach or Insights without losing context.
- As a user, I can see freshness and missing data clearly.

## Approved Today design · 2026-12-17

[Today screen](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-8) and [balanced palette](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=5-2).
Use a compact heading with date, More/profile, accessible device connection/sync/battery and
existing quick actions. Place Charge, Rest and Effort in one daily score surface with circular
gauges, existing scales, clear labels and date/source/state. Preserve Charge breakdown and
other metric routes and existing customizable cards. Follow with the HRV history chart with
real gaps and visible units/dates, then relevant vital summaries. Use existing data ownership
and projections; display stale or missing values with their real context. Insert the existing
daily guidance when the Feature 009 contract allows and expose Coach, Insights and customization.
Retain existing dashboard cards, profile/connection actions, historical navigation, status
messages and contextual routes under their existing availability gates; use compact or
progressively disclosed presentations where appropriate. Ensure the fixed bottom bar and
scroll insets keep content accessible.

Additional visual acceptance criteria:
- AC-06: The seeded populated Today view matches the approved visual hierarchy, compact circular
  gauges, semantic colors, restrained decorative glow and fixed navigation treatment.
- AC-07: All baseline Today actions are accessible and existing chart/card/background and scale
  preferences remain effective. Profile, More, sync, history navigation, quick actions and
  customized metrics preserve behavior. Build the route/control inventory before modifying it.
- AC-08: Inspect populated, partial, missing, stale and calibration states in dark and light
  modes and at enlarged font scale. Charts retain gaps, score units and provenance. Guidance
  honors its current eligibility. Screen controls and content remain scrollable and accessible.

## Android presentation decisions

- The default section order places Recovery Vitals immediately after the daily scores. The
  seven-day HRV chart is part of Recovery Vitals and follows the selected dashboard date,
  preserving real calendar gaps and source-resolved observations. Existing saved section
  orders and hidden sections continue to determine the layout.
- Show compact equal scores in one row at normal text scale and stack them at enlarged text
  scale or narrow widths. Each score's existing detail and guide actions remain available.
- The new default background is matte and the navigation bar uses its reserved slot with
  auto-hide disabled. Explicit saved background, overlay and auto-hide preferences retain
  precedence. More is in the header and Coach/Insights follow the summary and eligible guidance.
- Feature 003's accepted explanation routes and recovery provenance must be reconciled in
  integration before final acceptance; the existing detail routes remain accessible in this checkout.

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

