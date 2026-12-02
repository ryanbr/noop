# NOOP - Oura Ring Views Specification (Android)

**Status:** Draft v0.1 (2026-12-01), written against `main` @ `2a1de76`.
**Scope:** Android (Kotlin, Jetpack Compose, Room). Oura-app-style views for an Oura ring (Gen 3 measured, Ring 5 reported working per #2075) built only from data NOOP can actually read over BLE. Swift/iOS/macOS twins are called out per task, not designed here.
**Not in scope:** any BLE write, any new protocol decoding, any server. Cloud backup is a separate concern (see section 9).
**Reading this document:** every table/field name below was read from the Android sources (`android/app/src/main/java/com/noop/data/Entities.kt`, `OuraStreamMapping.kt`, `analytics/*`). Anything not confirmed in source is tagged **VERIFY** with the file that settles it. Numeric constants in section 5 are proposals, to be pinned by tests.

---

## 1. Ground rules

1. **No fabrication.** A value the ring cannot supply is never computed from a proxy and shown as if measured. It renders an explicit availability state (below).
2. **Estimates are labelled.** Anything derived rather than measured carries an "est." suffix or caption in the UI, and is never named after an Oura score ("Readiness (est.)", not "Readiness"; never "Charge", which is the HRV-gated score).
3. **Offline.** No telemetry; no view in this document touches the network. The README's SpO2 candidate toggle and any export stay default-off.
4. **Design system is law.** `Palette` / `Metrics` tokens only (AGENTS.md). Reuse `Charts.kt`, `Components.kt`, `StrandComponents.kt` primitives.
5. **Parity contract.** Any new analytics formula or stored value needs a Swift twin in the same PR or an explicit "Android-only, because..." note (AGENTS.md "cross-platform parity contract"). New pure helpers are verified by oracle, not by eye.
6. **Reads use the registry's active device id** (`DeviceRegistry`), never a raw BLE address. The ring's measured rows live under its own id (prefix `oura`, see `OuraSerialIdentity.ID_PREFIX`); NOOP-computed rows live under the `-noop` computed sibling (`computedId` in `IntelligenceEngine`).
7. **Gaps are data.** The ring logs motion-gated (OURA_PROTOCOL.md section 6.13): the absence of a record means "no motion", not "missing". Never interpolate across a gap.
8. **Not a medical device.** Same notice as the rest of the app.

### 1.1 Availability states (shared vocabulary)

| State | Meaning | UI treatment |
|---|---|---|
| `AVAILABLE` | Measured or decoded from the ring | Normal |
| `ESTIMATE` | Derived on-device from ring data | Value plus "est." caption |
| `CANDIDATE` | Derived but not validated enough to score | Behind a default-off toggle, "candidate" caption |
| `BUILDING_BASELINE` | Needs N more nights | Progress text "n of N nights", no number |
| `NO_DATA_YET` | Ring paired, nothing banked for this day | "Sync your ring" style empty state |
| `NOT_FROM_RING` | Permanently unobtainable over BLE | Muted row, "Not available from ring", short reason, never hidden |

`NOT_FROM_RING` rows are shown (not omitted) in the places an Oura user expects them, so absence reads as a hardware limit and not a bug.

---

## 2. Naming map (Oura app term -> existing NOOP concept)

| Oura app | NOOP today | This spec |
|---|---|---|
| Sleep score | **Rest** (0-100, `metricSeries` key `sleep_performance`) | Sleep ring = Rest. Already scored on a ring-only day (README). |
| Readiness score | **Charge** (recovery) needs an HRV baseline; README: no Recovery on a ring-only day | New separate score **Readiness (est.)**, HRV-free, section 5. Charge stays absent on a ring-only day. Do not merge the two. |
| Activity score | **Effort** (HR strain, `dailyMetric.strain`, shown 0-100) | Activity ring = **Effort (HR-based)**, labelled est. No goal fill; Oura's activity score is not reproducible. |

An existing `ReadinessEngine` (levels Primed / Balanced / Strained / Run down) is HRV-based and unrelated. The new engine needs a distinct name, for example `RingReadinessEstimator`, and distinct copy.

---

## 3. Data inventory (what exists, what the ring can supply)

Room schema version is 42 (`WhoopDatabase.kt`). Time columns `ts` / `startTs` are unix seconds; `day` is a local-day string key.

| Signal | Table / field (Android) | Ring status | Notes |
|---|---|---|---|
| Heart rate | `hrSample(deviceId, ts, bpm)` | Overnight works (reconstructed from banked IBI). Daytime is sparse: live HR is quality-filtered and does not tile continuously. | Read buckets via `WhoopDao.hrBuckets`. |
| Inter-beat intervals | `rrInterval(deviceId, ts, rrMs, seq, ...)` | Stored but NOT usable for HRV/resp (banked records, not true beat-to-beat) | Never feed HRV, resp, stress. |
| Skin temperature | `skinTempSample(deviceId, ts, raw)`; `raw` = centi-degrees C (`degC = raw / 100`) | Works (Ring 5 confirmed) | `OuraStreamMapping` writes `round(celsius*100)`. |
| Nightly skin temp | `dailyMetric.skinTempC` (absolute), `dailyMetric.skinTempDevC` (deviation) | Derived on-device | `SkinTempDisplay` separates absolute vs deviation by magnitude. |
| SpO2 | `spo2Sample(deviceId, ts, red, ir)`; for Oura the ring's percentage goes in `red`, `ir = 0` | Decoded and stored; nightly "Blood Oxygen" is a candidate (4 of 4 nights matched, README) | `metricSeries` keys `spo2_candidate`, `spo2raw`, `spo2`. **VERIFY** the exact key written for the Oura candidate (grep `spo2_candidate`). |
| Sleep session | `sleepSession(deviceId, startTs, endTs, efficiency, restingHr, avgHrv, stagesJSON, motionJSON, sleepStateJSON, userEdited, startTsAdjusted, stagingSparse)` | Ring's own hypnogram, banked via `OuraSleepSessionMapping` | `stagesJSON` = `[{start,end,stage}]`, stage tokens `deep` / `light` / `rem` / `wake`. `efficiency` = asleep / (asleep + awake), 0-1. Use `effectiveStartTs`. |
| Sleep phases (raw) | `event(deviceId, ts, kind='OURA_SLEEP_PHASE', payloadJSON)` | Works | Source for the session above. |
| Motion windows | `event(..., kind='OURA_MOTION', payloadJSON)`; keys `orientation`, `motion_seconds`, `x`, `y`, `z`, optional `low_intensity`, `high_intensity` | Stored, instrumentation only, motion-gated | Optional keys must be read as optional. |
| Ring HRV tag | `event(..., kind='OURA_HRV')` (5-min avg HR + RMSSD) | Instrumentation only; **out of scope** for any score or view here (see section 10) | |
| Battery | `battery(deviceId, ts, soc, mv, charging)` | Works | |
| Daily aggregates | `dailyMetric(deviceId, day, totalSleepMin, efficiency, deepMin, remMin, lightMin, disturbances, restingHr, strain, skinTempC, skinTempDevC, spo2Pct, spo2Red, spo2Ir, sleepHrOnly, ...)` | `avgHrv`, `avgSdnn`, `respRateBpm`, `steps` are NOT obtainable for a ring-only day | `sleepHrOnly = true` means resting HR / HRV are intentionally null. |
| Series | `metricSeries(deviceId, day, key, value)`; keys seen: `sleep_performance`, `sleep_consistency`, `sleep_debt`, `hours_vs_needed`, `restorative`, `rhr`, `strain`, `acwr`, `monotony`, `skin`, `spo2`, `steps_est` | Per-key availability varies | Free-text `key`, so a new key needs no Room migration. **VERIFY** `.noopbak` whitelist (`BackupSettings.kt`) is unaffected (it covers settings, not series). |
| Steps | `stepSample`, `dailyMetric.steps`, `steps_est` | Ring step totals: **impossible** over BLE | `StepsEstimateEngine` is a research estimate and is not shown as a step count. Steps from Health Connect / Apple import may exist; show their source label (`TodayProvenance`). |

Existing relevant analytics to reuse, not rewrite: `Baselines`, `SleepDebt`, `SleepStageTotals`, `StagePercentages`, `SkinTempDisplay`, `TrainingLoadEngine`, `StrainScorer`, `HrZones`, `PrimarySessionRestingHR`, `SedentaryDetector`, `ScoreConfidence`, `HypnogramCoverage`, `LocalDayWindows`.

---

## 4. Views

Common to all views: day navigation via `TodayDayNav` / `LogicalDay`; ring status chip (connection, battery from `battery.soc`, wear state from `OuraWear`); a footer line naming the data source ("Oura ring, on-device"). Layouts are top to bottom.

### 4.1 Today

**Purpose.** One-glance state of the day with three rings and the contributors behind each.

**Layout.**
1. Header: date nav, sync/connection chip, ring battery.
2. Three rings in a row: **Sleep** (Rest), **Readiness (est.)**, **Activity** (Effort, HR-based). Tapping a ring opens its contributors sheet. The Readiness and Activity rings carry an "est." badge.
3. Contributors list for the selected ring (default Readiness): each row is name, value or state, one-line status, and a thin 0-100 bar when numeric.
4. Key tiles row: resting HR, lowest HR, skin temp deviation, SpO2 (candidate, only if toggle on). HRV, respiratory rate and steps render as `NOT_FROM_RING` tiles.
5. Footer: data-source line.

**Data inputs.**
- Sleep ring: `metricSeries(day, 'sleep_performance')`.
- Readiness ring: new `metricSeries` key (proposal: `readiness_est`) plus contributor payload, section 5.
- Activity ring: `dailyMetric.strain` for the day (display scale as `TodayScreen` Effort).
- Tiles: `dailyMetric.restingHr`, lowest HR (4.2), `dailyMetric.skinTempDevC`, `metricSeries('spo2_candidate')`.

**Derived metrics.** Ring fill = score / 100. Readiness (est.) per section 5.

**Empty / unavailable states.**
- No ring session for the day: rings show `NO_DATA_YET`.
- Fewer than the minimum Readiness contributors: ring shows `BUILDING_BASELINE` with "n of 4 inputs".
- Rest stale beyond the existing staleness rule (`SleepFreshnessStatus`, `SleepTileCarryStaleness`): fall through to needs-a-tracked-night, as `TodayScreen` already does.
- Charge ring: not shown for a ring-only day (existing behavior); do not substitute Readiness (est.) into the Charge slot.

**Ring limits.** HRV, respiratory rate and steps tiles are `NOT_FROM_RING`. Daytime HR coverage is partial, so Effort carries a coverage caption (4.4).

### 4.2 Sleep

**Purpose.** Oura-style night view built on the ring's own hypnogram. NOOP does not re-stage the night.

**Layout.**
1. Night selector (`SleepNightNavUi`), Rest score ring.
2. Summary row: total sleep, time in bed, efficiency, sleep latency (est.), lowest HR.
3. Hypnogram (reuse `StageTimelineIntervals` / `Hypnogram` logic and `HypnogramScrub`).
4. Stage breakdown: deep / REM / light / awake, minutes and percent (`SleepStageTotals`, `StagePercentages`).
5. Overnight HR curve with the hypnogram's time axis shared; marker at the lowest-HR bucket.
6. Temperature card: tonight's deviation and absolute value (4.6).
7. Contributors: hours vs needed, efficiency, restorative share, consistency, sleep debt (existing `SleepMetricDetailLogic` keys).
8. `NOT_FROM_RING` rows: nightly HRV, respiratory rate.

**Data inputs.**
- Session: `sleepSession` row for the night (`effectiveStartTs`, `endTs`, `stagesJSON`, `efficiency`).
- Totals: parsed from `stagesJSON` (`wake` / `light` / `deep` / `rem`).
- HR curve and lowest HR: `hrSample` where `ts` in `[effectiveStartTs, endTs]`, bucketed by `WhoopDao.hrBuckets`.
- Temperature: `skinTempSample` in the same window; `dailyMetric.skinTempC`.
- Consistency / debt: `metricSeries` keys `sleep_consistency`, `sleep_debt`, `hours_vs_needed`, `restorative`.

**Derived metrics.**
- Total sleep = sum of non-`wake` segments. Time in bed = `endTs - effectiveStartTs`.
- Efficiency: show `sleepSession.efficiency`, defined as asleep / (asleep + awake) within the ring's session. Caption the definition: it is not asleep / time-in-bed as Oura reports it, and can read differently.
- **Sleep latency (est.)**: minutes from session start to the first sustained non-`wake` stretch (proposal: at least 10 min). Only valid when the banked session starts before sleep onset. **VERIFY** in `HypnogramAssembler` / `OuraSleepSessionMapping`: `startTs` is the first code's timestamp; if the ring's first code is already sleep, latency is `NOT_AVAILABLE` for that night rather than 0.
- **Lowest HR**: minimum of the 5-minute median buckets inside the session (not the minimum raw sample), with its clock time. Resting HR: reuse `PrimarySessionRestingHR`; **VERIFY** it accepts an IBI-derived Oura HR series and does not gate on HRV (`sleepHrOnly` semantics).
- Restlessness proxy: count of `wake` segments in `stagesJSON` (maps to `dailyMetric.disturbances` where populated). Label "awakenings".

**Empty / unavailable states.** No session: `NO_DATA_YET`. `stagingSparse == true` or `sleepHrOnly == true`: show the existing honest captions (`SleepSparseNoteGate`, `HrOnlyNote`). HR curve with fewer than ~20 buckets: show the curve with gaps and a coverage caption; lowest HR becomes `AVAILABLE` only if coverage passes a minimum (proposal: at least 50% of session buckets).

**Ring limits.** Nightly HRV, respiratory rate and breathing-disturbance metrics: `NOT_FROM_RING`. Stages are Oura's (ring-provided), so the stage confidence text should say so.

### 4.3 Readiness

**Purpose.** An HRV-free daily readiness estimate with visible contributors. Full model in section 5.

**Layout.**
1. Readiness (est.) ring, band label (High / Moderate / Low), "estimate, not comparable to the Oura app".
2. Contributors list (7 rows, section 5), each with value, bar, one-line status, and its own availability state.
3. "What is missing" footer: HRV balance and recovery index rows shown as `NOT_FROM_RING` with one-line reasons.
4. 14-day sparkline of Readiness (est.).

**Data inputs.** As section 5. **Empty states:** `BUILDING_BASELINE` until the minimum contributor set exists.

**Ring limits.** HRV balance: impossible. The score is a different, simpler model by construction.

### 4.4 Activity

**Purpose.** Show what is honestly knowable about daytime activity without step totals.

**Layout.**
1. Activity ring = Effort (HR-based), "est." badge, coverage caption ("HR covers n% of waking hours").
2. Cards: **Motion time (est.)**, **Longest still stretch (est.)**, **HR zone minutes** (covered time only), **Active energy (est.)** if `dailyMetric.activeKcalEst` is populated.
3. Workouts list (existing `WorkoutDetector` output) if any.
4. `NOT_FROM_RING` rows: steps, walking distance, exercise HR (server-gated by Oura, README).
5. Per-hour strip: motion windows and HR coverage by hour, gaps left as gaps.

**Data inputs.**
- Effort: `dailyMetric.strain` (from `StrainScorer`, %HRR / TRIMP on `hrSample`).
- Motion time: `event` rows `kind='OURA_MOTION'` on the logical day, outside the sleep session; sum of payload `motion_seconds`. Optional `high_intensity` / `low_intensity` split only when present.
- Still stretch: gaps between consecutive `OURA_MOTION` windows longer than a threshold (proposal: 10 min) counted as "still while worn" only where `hrSample` shows coverage inside the gap; otherwise the gap is "unknown" (ring may be off the finger).
- Zone minutes: `hrSample` through `HrZones`, on covered seconds only.

**Derived metrics.** All estimates. The cadence of `OURA_MOTION` is about 30 s and stretches when still (OURA_PROTOCOL.md section 6.13), so "samples x cadence" is never used as a duration; use `motion_seconds`.

**Empty states.** No motion windows and no HR: `NO_DATA_YET`. HR coverage below a minimum: Effort still shown if scored, with a low-coverage caption (`ScoreConfidence`).

**Ring limits.** Steps and distance are `NOT_FROM_RING`. Do not show `StepsEstimateEngine` output as steps for a ring-only day. Inactivity alerts in the Oura sense are not offered; the still-stretch card is informational only. **VERIFY** whether the ring's `0x50` activity/MET stream is persisted anywhere; if it is not, it is not an input here.

### 4.5 Heart rate

**Purpose.** Day curve, resting HR trend, night HR.

**Layout.**
1. Header: current/last HR with age ("last reading 12 min ago"), min / avg / max for the day.
2. Day curve (`FullDayChartScreen` patterns): 5-minute buckets, sleep window shaded, **gaps drawn as gaps** (reuse the `HrGapSegments` logic), scrubber (`ChartScrubFormatter`).
3. Resting HR trend: 7 / 30 / 90 days, from `metricSeries('rhr')` / `dailyMetric.restingHr`.
4. Night HR: the overnight curve from 4.2, linked.
5. Live card (when connected): caption that the ring's live HR is intermittent and quality-filtered.

**Data inputs.** `hrSample`, `WhoopDao.hrBuckets`, `sleepSession` bounds, `dailyMetric.restingHr`.

**Empty states.** Daytime coverage is expected to be sparse: show the real points and a coverage caption; never smooth across a gap. No HR for the day: `NO_DATA_YET`.

**Ring limits.** Continuous daytime HR is not guaranteed. HRV and stress overlays: `NOT_FROM_RING`.

### 4.6 Temperature

**Purpose.** Nightly skin-temperature deviation against a personal 14-night baseline, plus trend.

**Layout.**
1. Tonight's deviation (degC or degF per settings, via `SkinTempDisplay`), with absolute value beneath.
2. Bar chart of nightly deviation, last 14 nights, zero line marked, bars beyond a threshold flagged neutrally (no health claims).
3. Trend: 30 / 90 days.
4. Caption: finger skin temperature from the ring; not comparable to wrist values from another device.

**Data inputs.** `dailyMetric.skinTempC`, `dailyMetric.skinTempDevC`; `skinTempSample` for the night's curve. Reuse `SkinTempCardsScreen` where it fits.

**Derived metrics.** Deviation = tonight's `skinTempC` minus the median of the previous 14 nights' `skinTempC` (current night excluded). Needs at least 5 prior nights (proposal), else `BUILDING_BASELINE` "n of 5 nights". **VERIFY** whether `Baselines.brandBucket` / `deviceEraEpoch` already separates Oura nights from other devices' nights in `skinTempDevC`; the baseline must not mix devices.

**Empty states.** No sleep window: `NO_DATA_YET`. Wear gaps: night mean uses the existing wear-gated value (`skinTempC` comment, #1636).

**Ring limits.** None beyond baseline length. Absolute temperature is comparable only across the same ring.

### 4.7 SpO2 (candidate), Trends, Insights

**SpO2 (candidate).** Shown only when the existing Settings toggle (default off) is on. Layout: nightly "Blood Oxygen (candidate)" value, a 14-night strip, caption stating it is a candidate and how it is computed (per-sample mean with the 100% ceiling applied, per README). Input: `metricSeries('spo2_candidate')` or `dailyMetric.spo2Pct` (**VERIFY** which one the Oura path writes). Evidence is 4 of 4 matched nights, so keep the candidate label and never feed it into Readiness (est.) or any gate. No breathing-disturbance index: `NOT_FROM_RING`.

**Trends (7 / 30 / 90 days).** Reuse `TrendsExploreScreen` and `TrendsReport`. For a ring-only device the metric picker offers only: Rest, Readiness (est.), Effort (HR-based), sleep duration, efficiency, consistency, resting HR, lowest HR, skin temp deviation, SpO2 candidate (if toggled). Unavailable metrics (HRV, respiratory rate, steps, Charge) are not offered as chart options and appear once in a footnote "Not available from this ring". Ranges with fewer than the requested days show what exists with "n of N days". Data: `metricSeries` and `dailyMetric` by `day`.

**Insights.** Only rules whose inputs exist for a ring-only device. v1 set, each with a suppression rule so it never fires on thin data:

| Insight | Inputs | Fires when | Suppressed when |
|---|---|---|---|
| Resting HR running high | `rhr` series | 3-night mean above the 28-night median by at least 4 bpm | fewer than 7 baseline nights |
| Temperature deviation streak | `skinTempDevC` | 3 consecutive nights beyond the threshold | baseline not built; copy never implies illness |
| Sleep debt building | `sleep_debt` | debt rising 3 nights | no sleep need set |
| Bedtime drift | `sleep_consistency`, session `startTs` | consistency below the personal 28-night median | fewer than 7 nights |
| Heavy load day before | `acwr`, `strain` | `acwr` above 1.5 (`ReadinessEngine` Gabbett threshold) | `acwr` unavailable |

Existing HRV-dependent insights (for example Activity Cost keyed to next-morning Charge, illness distance) are not shown for a ring-only device. **VERIFY** per rule in `IntelligenceEngine` / `IllnessSignalEngine` which inputs each needs before enabling.

---

## 5. Readiness (est.) model (HRV-free)

**Contributors, weights, and score mapping.** Each contributor produces `s_i` in [0, 100] or an availability state. Constants are initial proposals.

| # | Contributor | Weight | Input | Mapping to `s_i` |
|---|---|---|---|---|
| 1 | Previous night | 0.25 | Rest = `metricSeries(day,'sleep_performance')` | `s = Rest` |
| 2 | Sleep balance | 0.15 | `SleepDebt` ledger, debt in minutes | `s = 100 - 100 * clamp(debtMin / 300, 0, 1)` |
| 3 | Resting HR trend | 0.20 | mean of the last 3 nights' `restingHr` vs median of prior 28 nights | `delta = mean3 - median28`; `s = 100` at `delta <= -1`, linear to `0` at `delta >= +8` |
| 4 | Temperature deviation | 0.10 | `skinTempC` vs 14-night median (4.6) | `d = abs(dev)`; `s = 100` at `d <= 0.2`, linear to `0` at `d >= 1.0` (degC) |
| 5 | Activity balance | 0.15 | `acwr` from `TrainingLoadEngine` over `strain` | `s = 100` for 0.8-1.3, linear to `0` at `<= 0.4` or `>= 2.0` |
| 6 | Previous-day load | 0.05 | yesterday's `strain` / mean of prior 28 days | `ratio <= 1.25 -> 100`; linear to `40` at `ratio >= 2.5` (floor 40, so it never dominates) |
| 7 | Sleep regularity | 0.10 | `metricSeries(day,'sleep_consistency')` | `s = value` |

Weights sum to 1.00.

**Combination.** `Readiness = sum(w_i * s_i) / sum(w_i)` over the contributors that are `AVAILABLE`. Missing contributors drop out and weights renormalize.

**Gating.** Show a number only when at least 4 contributors are available and contributor 1 (previous night) is one of them; otherwise `BUILDING_BASELINE` "n of 4 inputs". Persist the per-contributor `s_i` and state alongside the score so the contributors list and the score can never disagree (AGENTS.md "two readouts of one fact"): resolve both from one function, one clock.

**Bands.** 80-100 High, 60-79 Moderate, below 60 Low. Neutral copy; no medical language; caption "estimate from a simpler model than the Oura app's; do not compare the two numbers".

**Explicitly absent (and shown as `NOT_FROM_RING`):** HRV balance, recovery index (needs beat-to-beat data), respiratory-rate drift (the ReadinessEngine signal) .

**Non-goals for v1.** No score caps or limiters, no personalised weights, no use of `OURA_HRV` events, no SpO2 input.

**Storage.** One `metricSeries` row (`key='readiness_est'`) per day on the computed id plus contributor detail (either additional series keys `readiness_est_c1..c7` or a compact JSON in an `event` row; decide in task T7). No Room migration is needed for series keys; if a typed table is preferred instead, it needs a versioned Room migration plus a GRDB twin and a pinned migration test.

---

## 6. Gap table

| Oura feature | Feasible | Approximated | Impossible |
|---|---|---|---|
| Sleep score | Rest (existing) | | |
| Total sleep, time in bed | x | | |
| Sleep stages, hypnogram | x (ring's own) | | |
| Sleep efficiency | | x (different definition, labelled) | |
| Sleep latency | | x (only when session starts pre-onset) | |
| Restfulness / awakenings | | x (wake segment count) | |
| Sleep timing, consistency, debt | x | | |
| Overnight HR curve | x | | |
| Lowest HR, resting HR | x | | |
| Recovery index | | x (position of lowest-HR bucket; not Oura's) | |
| Readiness score | | x (Readiness (est.)) | |
| HRV, HRV balance | | | x |
| Respiratory rate, breathing disturbance | | | x |
| Body temperature (nightly deviation) | x | | |
| Temperature trend | x | | |
| SpO2 nightly | | x (candidate, toggle) | |
| Daytime HR | | x (sparse, gaps shown) | |
| Daytime stress, resilience | | | x (needs HRV) |
| Activity score | | x (Effort, HR-based) | |
| Steps, distance | | | x |
| Active calories | | x (HR-only estimate) | |
| Inactivity alerts | | x (informational still-stretch only) | |
| Workout detection | | x (`WorkoutDetector` from HR) | |
| Exercise HR | | | x (server-gated) |
| Symptom radar, cardiovascular age | | | x |

Footnote: "Impossible" is about the BLE stream without an Oura account. README's optional Auth Key path may unlock server-gated streams (SpO2, exercise HR, real steps) for a paying member; it is unvalidated beyond one billing month and does not unlock HRV or respiratory rate. This document does not rely on it.

---

## 7. Build list

Tasks are small, one concern per PR (AGENTS.md), and independently mergeable in the order shown unless a dependency is named. Reference issues as `Refs #N`; never auto-closing keywords.

**Workstream tags (ASSUMED, please correct to your own definitions):** WS2 = pure analytics and data helpers (Kotlin plus Swift twin); WS3 = Compose UI; WS4 = Oura ingest/storage gaps (read-only verification, no BLE writes); WS5 = validation, docs, and opt-in export.

| # | Task | WS | Depends | Notes |
|---|---|---|---|---|
| T1 | `RingSignalState` availability model plus copy keys | WS2 | | Pure; JVM test; i18n strings added with the first UI task that renders them |
| T2 | Skin-temp 14-night baseline and deviation helper | WS2 | | **VERIFY** brand-bucket separation first; oracle test vs Swift twin |
| T3 | Overnight HR bucket median and lowest-HR helper | WS2 | | Includes coverage gate |
| T4 | Sleep latency and awakening-count helper from `stagesJSON` | WS2 | | Includes the "session starts pre-onset" validity check |
| T5 | `RingReadinessEstimator` (contributor funcs, weights, gating) | WS2 | T2 | Oracle-pinned constants; Swift twin or explicit Android-only note |
| T6 | Motion-time and still-stretch aggregator from `OURA_MOTION` plus HR coverage | WS2 | | Gaps are data; optional payload keys |
| T7 | Persist `readiness_est` series plus contributor detail in the daily scoring pass | WS2 | T5 | Decide series keys vs event JSON; migration only if a typed table is chosen |
| T8 | Verify ring resting-HR path and wear-history availability; document findings | WS4 | | Read-only: `PrimarySessionRestingHR`, `OuraWear`, `0x50` persistence |
| T9 | Today: three-ring layout for an active Oura ring, states from T1 | WS3 | T1, T7 | Gated on the existing ring-only device flag (`AppViewModel`) |
| T10 | Readiness contributors sheet | WS3 | T5, T7 | |
| T11 | Sleep screen additions: latency, lowest HR, overnight HR card, `NOT_FROM_RING` rows | WS3 | T3, T4 | |
| T12 | Activity screen | WS3 | T6 | |
| T13 | Heart-rate day screen with gap rendering | WS3 | | Reuse `HrGapSegments` |
| T14 | Temperature screen | WS3 | T2 | Reuse `SkinTempCardsScreen` |
| T15 | SpO2 candidate card under existing toggle | WS3 | | |
| T16 | Trends metric picker filtered by device capability | WS3 | T7 | |
| T17 | Insights v1 (section 4.7 table) | WS3 | T2, T5 | Each rule ships with its suppression test |
| T18 | Hardware validation log: what was run on a real Ring 5 | WS5 | T9-T14 | AGENTS.md requires saying what was tested on hardware |
| T19 | Update README Oura table and `docs/FEATURES.md` | WS5 | T9+ | |
| T20 | Optional cloud export (Neon) | WS5 | | **Issue-first.** See section 9 |

---

## 8. Test and CI expectations per task

- Pure helpers: JVM unit tests in `android/app/src/test/java/com/noop/...`, run with `cd android && ./gradlew testFullDebugUnitTest`; after a branch switch add `--no-build-cache --rerun-tasks`.
- Swift twins: `cd Packages/StrandAnalytics && swift test`; verify byte-identical output via the standalone `swiftc` oracle described in AGENTS.md and paste its stdout as the expected literal.
- UI tasks: tokens only; new strings must pass `Tools/i18n_audit.py --ci` (diff-scoped); doc comments must satisfy `Tools/doc_comment_lint.py`.
- Version bump: `versionName` in `android/app/build.gradle.kts` and `MARKETING_VERSION` in `project.yml` move together (SemVer counters), once per release, not per task.

---

## 9. Optional Neon Postgres backup (constraint note)

AGENTS.md permits exactly one off-device exception: a default-off Experimental client that exports data **one way** to an HTTP(S) endpoint the user owns, outside strap sync, with **no read-back** and **no receiver or hosted service in this repository** (#1314). A Neon backup is acceptable only inside that shape: opt-in, default off, push only, user-supplied endpoint/credentials stored in `SecurePrefs`. A restore-from-Neon path, any in-repo server component, or a direct database client that reads rows back is outside the current policy and needs an issue-first discussion with the maintainers before any code. Decide the shape in task T20 before writing anything.

---

## 10. Open items to verify before the first UI task

1. `PrimarySessionRestingHR`: does it work on the Oura IBI-derived HR series, and does it return null under `sleepHrOnly`? (T8)
2. `OuraWear`: is wear state persisted historically, or live only? Determines whether "still while worn" can use wear instead of HR coverage. (T8)
3. `0x50` activity/MET: persisted anywhere? (T8)
4. Which `metricSeries` key or `dailyMetric` field carries the Oura SpO2 candidate. (T15)
5. Whether `skinTempDevC` baselines already separate devices (`Baselines.brandBucket`). (T2)
6. `OURA_HRV` events (ring 5-min avg HR + RMSSD) exist but are instrumentation. The task brief treats HRV as not obtainable; this spec follows the brief and does not use them. If a later decision changes that, it is a separate, validated-first change (AGENTS.md "validate against the artifact, not one match").
7. Exact copy for each `NOT_FROM_RING` reason, reviewed against the README Oura table wording so the two never disagree.
