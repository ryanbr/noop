# 006 — Trends

## Objective

Make supported time-series exploration consistent, understandable and faithful to available local records.

## User stories

- As a user, I can view a supported metric over a chosen period and see units, dates and missing intervals.
- As a user, I can distinguish personal history from a target or population reference.

## Functional requirements

- FR-01: Provide a metric selector and only time ranges supported by current data (proposed 7/30/90 days after source verification).
- FR-02: Show units, date/time basis, missing-data gaps and provenance/estimate distinctions.
- FR-03: Provide an accessible text summary and data inspection independent of color.
- FR-04: Open the shared explanation for each metric; expose a baseline or goal band only if verified and clearly identified.
- FR-05: Reuse existing chart calculations and data queries; do not modify analytics formulas.

## Non-functional requirements

- NFR-01: Charts work in both themes and remain legible at large font/display size.
- NFR-02: Rendering handles sparse series without interpolating misleading continuity.
- NFR-03: No new chart dependencies.

## Scope and out of scope

In scope: trend selection, presentation and accessible interaction. Out of scope: adding calculations, historical backfills, targets or population thresholds.

## UI wireframe

```text
Trends · Metric [selector] · Period [range]
[Chart: labeled time axis, unit axis, real gaps]
Accessible summary · selected point date/value/source
[Explanation] [Details]
```

## Existing reusable components

TrendsScreen.kt Canvas charts, TodayScreen OverviewHRChart, existing range/filter controls and palette semantic metric colors.

## Affected source files

android/app/src/main/java/com/noop/ui/TrendsScreen.kt; TodayScreen.kt; Components.kt; analytics/data query owners found in METRIC_CATALOG.md; UI/unit tests

## Dependencies on other features

001, 003; navigation from 002. Goal overlays, if later accepted, depend on 008.

## Measurable acceptance criteria

- AC-01: Every chart displays metric name, unit and time range.
- AC-02: Missing samples remain visibly missing; sparse data does not become a continuous line.
- AC-03: Accessible summary conveys the same dates/values and source distinctions as the chart.
- AC-04: Only available periods/series can be selected; no unsupported reference bands appear.

## Automated testing requirements

Tests for range selection, sparse/empty series, unit labels, no interpolation across gaps, accessibility summary and metric explanation routing; existing analytics oracle tests remain unchanged.

## Manual validation requirements

Inspect representative dense, sparse and missing datasets in both themes; use TalkBack and large fonts; compare plotted values with stored records.

## Definition of Done

Trend charts preserve data semantics, expose accessible summaries and explanations, and pass automated and manual review.

