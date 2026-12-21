# 006 — Trends

## Objective

Make supported time-series exploration consistent, understandable and faithful to available local records.

## User stories

- As a user, I can view a supported metric over a chosen period and see units, dates and missing intervals.
- As a user, I can distinguish personal history from a target or population reference.

## Approved Trends design · 2026-12-17

[Trends screen](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-221). Place the metric selector and range controls above
a large chart with a selected reading, date, unit, source and gaps. Use the approved dark
palette and restrained chart illumination, accessible previous/next reading controls, text
coverage summary and shared information affordance. Retain all supported selectors,
periods, Week in Review and existing chart/detail workflows. AC-05: verify visual hierarchy,
chart gaps, source labels, axis labels, selected reading and accessible examination in both
themes and at enlarged text; compare with the stored series.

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
[Details → metric detail with top-right ⓘ]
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

## Android source audit and implementation plan · 2026-12-11

This plan implements product FR-003 and FR-005. The first selector covers Charge, Effort, Rest,
HRV and resting heart rate. Each has a daily projection, an existing explanation ID and support
for 7, 30 and 90 calendar days. Support means the query can answer for the interval. Any of these
periods can legitimately contain zero readings, and should remain selectable in that case.

### Series and owners

| Selector | Existing value and unit | Date, aggregation and attribution |
|---|---|---|
| Charge | `DailyMetric.recovery`, score out of 100, using the merged active-strap daily cache | One stored daily score anchored to its recovery cycle or local wake-day row. WHOOP CSV supplies the exported recovery score. NOOP derives its on-device score from overnight inputs when eligible. Plot stored scores without carrying a prior score forward. |
| Effort | `DailyMetric.strain`, internal score out of 100. Use the existing `UnitFormatter` and saved Effort scale for /100 or /21 display. | One stored daily load on its assigned day. WHOOP CSV day strain is normalized at import. On-device load comes from the daily Effort pipeline. Session scores and daily scores have separate meanings. A stored zero is a reading. |
| Rest | `resolvedSeries("sleep_performance", …).points`, score out of 100 | One composite on its stored sleep day, generally the local wake day. Imported sleep performance takes precedence over NOOP's computed composite. Preserve the resolved point source. The current Trends summary intersects these points with daily rows, a behavior to compare against the existing Today Rest projection when testing standalone series days. |
| HRV | `DailyMetric.avgHrv`, ms | One stored overnight/daily value. WHOOP cycles supply exported HRV, and the NOOP overnight pipeline derives HRV from R–R data. Provider methods can differ. The Apple Health importer, for example, supplies SDNN in its own daily projection. Label RMSSD only when the contributing source establishes it. |
| Resting heart rate | `DailyMetric.restingHr`, bpm | One stored overnight/daily resting estimate or imported resting-HR statistic. Show its stored day and attribute the actual field where supported. This series has daily cadence and does not expose a within-day pulse trace. |

The WHOOP CSV importer keys cycle fields to wake when supplied, then falls back to cycle end or
start using the export's offset. `AnalyticsEngine` uses the longest eligible physiology session
for daily resting HR, preferring provided resting HR for that session. Its HRV projection uses
the configured deep-stage RMSSD window or the in-bed-weighted session mean. These are upstream
daily calculations. The chart uses their stored outputs.

All five expect at most one point per stored ISO day. `WhoopRepository.daysMerged` and
`recentDaysMergedFlow` preserve the active registry strap and canonical import union, imported
precedence, computed fill and edited-night handling. Recent history is capped at 800 rows per source,
which covers these daily windows. Reuse that reactive projection for 7/30/90 and the existing full
history read for long history. Keep field values from their current owners. A merged day can contain
a field from another provider, so its row identity alone cannot establish that field's provenance.
Use confirmed per-field evidence where available, recognize Demo explicitly, and say “Source unavailable”
where attribution cannot be established. Retain the source carried by resolved Rest points.

The primary bounds are both inclusive, from the device's local calendar date minus N−1 days through
that same local date. Capture one anchor and refresh it when the screen resumes or the day changes.
Use stored date keys, without reinterpreting provider dates as UTC instants or applying Today's
04:00 display rollover. The weekly digest has its own Monday–Sunday week and logical-day anchor.
The repository series resolver may read an extra day on its daily-column fallback. Clip the returned
points to the display bounds. These windows change presentation only. Existing per-window statistics
operate over actual readings, and no new day-level aggregation is needed.

### Existing surfaces and range exceptions

| Surface | Audit and first-pass treatment |
|---|---|
| Main daily charts | Currently offer 7, 30, 90, 180, 365 and All. A lower-bound filter uses today's local date and each metric widens separately if empty. Its line and bar plots compact nulls and position surviving points by index. The new selector should respect the explicit interval, with the longer supported periods still reachable under More periods. |
| Recovery history | A second view of Charge with one bar per surviving value and no original dates. It reads at least 365 trailing rows even when the shared control says 7/30/90. Retain a Recovery history entry with its own explicitly labelled dates and calendar-positioned bars, backed by the same Charge readings. |
| Weekly digest and Charge/Effort/Rest summary | The digest has independent Monday–Sunday browsing, aggregation and sharing. Keep that route. The separate pip summary currently averages each metric's effective trend range despite its weekly heading. If retained, label the actual range and compute each mean from the same selected window, or consolidate duplicate averages into the selected chart summary. |
| Training Load | Independent full-history card with daily CTL and ATL in internal Effort/load points and TSB (CTL minus ATL) as a readout. `TrainingLoadEngine` owns the 42-day and 7-day smoothing and requires at least 14 contiguous days before displaying the result. A 7-, 30- or 90-day query alone cannot replace its warm-up. Keep the existing engine inputs and make the display domain explicit. Show actual output dates, break at calendar gaps if present, label both lines independently of color, and route the three outputs to their existing explanation IDs. |
| Explore and Deep Timeline | Separate `AppRoot` destination. Explore offers 7/30/90/180/365/All, but `windowFor` takes the last N recorded rows, so a sparse “week” can span months. Built-ins are Charge, Effort, HRV (ms), RHR (bpm), sleep duration (hours from stored minutes), sleep efficiency (%), SpO₂ (%) and respiratory rate (breaths/min). They are stored daily aggregates with imported and computed provenance depending on the field. Sleep duration, efficiency and respiratory rate can come from an imported night or NOOP's overnight projection. Explore's SpO₂ column does not establish access to Health's separate candidate estimate. Known dynamic keys include imported daily average/max HR (bpm), nutrition calories (kcal) and macro totals (g), and user-entered mood (/5). The latter sources have their own date keys and provide at most one entry per day per series, with no guaranteed cadence. Other dynamic keys are discovered at runtime and may lack verified units or methods. These queries can supply date-bounded daily rows, but Explore's current selector has not implemented those calendar windows. Preserve both routes and keep this catalog outside the first selector. Deep Timeline has its own timestamped intraday queries and zoom. |
| PDF export | The existing offline report owns its separate date-range workflow. Retain its entry point. |

Today can post a new-history banner that selects the Trends tab through `AppRoot`. It can also host
the HRV, resting-HR and Effort cards through `TrendHostCard`, with a nominal 30-day range. Preserve
both and verify the host caller when adapting shared axes. Health has metric-specific history/detail
charts and passive navigation to Sleep, Stress and enabled Hydration. Preserve these routes and the
distinct Health Monitor entry. The audited baseline has no metric-specific Health link into the
primary Trends selector.

### Layout and interaction

1. Use the existing Trends destination and lazy scaffold. Place a labelled single-metric picker
   and 7/30/90-day controls above one chart. Keep the supported longer windows accessible via a
   secondary control. Preserve the existing default 90 days and use saveable metric and period.
   Keep independent history, digest, training load and report actions below the chart.
2. Resolve one presentation window with ordered finite points, their source and stored day,
   formatted values and calendar-domain ticks. Use epoch-day offsets with the selected start and
   end for positions. Reuse `LineChart` segmentation and selection, adapting its optional domain
   and singleton drawing because timestamps currently normalize to the first and last observations.
   Segment whenever adjacent dates differ by more than one day. Draw isolated samples as markers,
   including a sole point, and derive highlight position from that same geometry.
3. Retain the user's line/bar preference. Adapt the existing bar drawing to leave empty date slots
   between actual readings and center bars at their day positions. Preserve real zero values with an
   inspectable baseline marker. Use real readings for selectable bars. For dense long history, keep
   point inspection in the text controls if necessary and avoid the existing pixel mean-binning
   behavior for inspectable values. Use `DesignStateMessage` for a successful empty result with
   bounds and unit visible. Keep loading and read failure distinct from empty.
4. Put a readable summary below the chart with displayed bounds, count of observed days, missing
   days, and latest in-range point where available. Use a single formatted point record for scrub,
   highlight, summary and a labelled date/value/source readout. Supply Previous/Next reading
   controls with 48 dp targets and disabled end states. Step only through recorded points. Preserve
   the selected date if it survives refresh and clear or reset it when the series or range invalidates
   it. Keep focus stable and avoid announcements for every drag frame.
5. Add one labelled “About this metric” action using Feature 003's registry, sheet and opener
   focus restoration. Bind Recovery, Effort, RestScore, Hrv and RestingHr. Provide the selected
   point's evidence where available and open the generic metric explanation in an empty range.
   Use `Palette`, `Metrics`, `NoopType` and localized strings. This pass draws no reference bands.
   A personal baseline needs verified matching units, input and window. Goal overlays depend on 008.

### Implementation slices

1. Wire the five descriptors to existing owners. Build and unit-test the calendar window, validity,
   display formatting and source-aware point projection. Check refresh and strap switches against the
   current snapshot path before connecting the chart.
2. Adapt the existing Canvas paths and controls, including history, and verify shared-chart callers.
   Preserve existing analytics, oracle fixtures, persistence, dependencies and BLE behavior.
3. Add accessible point controls, explanation routing and retention checks. Run the verification
   below and record an independent review of the diff before acceptance.

### Acceptance and verification

| Criterion | Automated and manual evidence to collect |
|---|---|
| AC-01 | Verify every descriptor, selectable range and explicit date label. Test first/last inclusive, future exclusion, month/year rollover, DST and device date change. Exercise both Effort scales and compare plotted points and units with the corresponding stored daily rows and resolved Rest points. Verify that Training Load and Recovery history label their own range. |
| AC-02 | Pure geometry tests with consecutive days, an interior gap, leading/trailing empty days, separated singleton segments, one observation, real zero and no observations. Assert epoch-day placement and no line or bar marks on missing days in both styles. Inspect sparse and dense screenshots and check empty, loading and error states independently. |
| AC-03 | Compose tests compare the text readout, selection and sheet context to the same chart point using mixed imported/local, unknown and Demo attribution. Test Previous/Next, focus restoration on Close and Back, explanation ID for all five, and the empty-range explanation. Walk both themes at normal and 180% text plus increased display size. With TalkBack, verify reading order, selected controls, meaningful date/value/unit/source announcements, endpoint states and restored focus. |
| AC-04 | Exercise all five metrics at 7/30/90 and verify the longer entry, chart-style setting, existing Today/Health routes, Exploration, digest, report and tab/process restoration. Assert an empty period stays selected, Training Load retains its own history requirement, and the first selector has no unverified series or reference overlays. |

Use fresh seeded Demo on an emulator. `DemoSeeder` seeds 120 daily rows with fixed random seed
`0xC0FFEE` and a runtime date anchor. Record the seed anchor and query the stored/projected values
for first, interior and last in-range days. Compare all five charts and both Effort display scales
against those readings. Use a disposable fixture with explicit known values and missing dates for
sparse, single and empty coverage. Run targeted JVM chart/axis, resolver and explanation tests first
via `Tools/android/Test.ps1`, then connected Demo tests, full JVM and both debug builds before merge.
Use `-AfterBranchSwitch` on the first affected verification run after switching. Record emulator/API,
theme and font scale with captures under `android/captures/006/`.


### Confirmed implementation decisions

Keep empty periods selected. Use one labelled **About this metric** action when Feature 003's
shared sheet is integrated. The chart slice can run independently. Recovery history uses its own
visible trailing year and follows the All-history choice when selected. The optional Today host
cards retain their existing chart and navigation behavior.
