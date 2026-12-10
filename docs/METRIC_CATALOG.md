# User-facing health and fitness metric catalog

## Method

This is a source inventory of metric families and explanation coverage, not a medical assessment. The app has many screens and dynamic fields; the catalog groups related values and names representative source areas rather than claiming every string/resource has been exhaustively audited. Formulas are intentionally omitted unless their implementation is directly established by source comments or a dedicated calculation module. A missing explanation is a product gap, not evidence that the underlying metric is invalid.

| Metric family / user-facing examples | Existing source and presentation | Explanation and interpretation coverage | Gap / redesign requirement |
|---|---|---|---|
| Recovery / Charge score | `RecoveryScorer.kt`, `TodayScoring.kt`, Today and Trends screens; source/provider projections. | Score state covers scored, calibrating, carried-last-night and needs-strap states. Captions describe freshness and calibration. | No single verified metric explanation model covering definition, exact input method, limits, user baseline and practical interpretation on every surface. Build a reusable evidence-backed explanation record. |
| Strain / Effort | `TrainingLoadEngine.kt`, workout scoring, Effort scale preferences, workout/Today views. | UI communicates a scale and some intensity states. | Explain unit/scale, aggregation window, missingness and whether value is session, day or trend. Verify exact calculation at source before documenting. |
| Sleep duration and sleep performance | `SleepStager.kt`, sleep models, sleep screen and metrics. | Sleep summaries and stage labels exist. | Provide a user-accessible definition, source distinction (stage estimates vs measured/imported), limitations and interpretation. Do not imply stages are directly measured where they are inferred. |
| Sleep stages and totals | Sleep stage totals, hypnogram and stage summaries. | Visual labels/totals are present. | Document algorithmic estimates and sparse-sensor limitations; no universal “good” stage target without evidence. |
| Sleep need, debt, consistency | Sleep analytics and stored series, sleep detail screens and demo seeder. | Some screens show the named value and time series. | Explain each stored/imported/derived field separately. Verify whether an imported value or on-device estimate wins. |
| HRV | HRV analytics, baselines, charts and imported/strap provenance. | Baseline and calibration context exists in parts of Today/explainability. | Explain units, source, aggregation window, baseline and uncertainty consistently. Do not infer clinical thresholds. |
| Resting heart rate | Recovery/sleep analytics and vital detail rows. | Values and source attribution are rendered. | Explain whether supplied by import or calculated locally, timeframe and personal-reference context. |
| Live heart rate and workout HR zones | BLE live state, `WorkoutZones.kt`, live and workout views. | Zones are named and displayed. | Provide source, configured/profile inputs and zone interpretation; expose unavailable/stale state distinctly. Verify zone calculation before explaining it. |
| Respiratory rate | Daily metrics, sleep/health presentations and source attribution. | Metric name/value and provenance available where rendered. | User-facing calculation and interpretation content was not verified. Audit actual device/import provenance before writing copy. |
| Blood oxygen / SpO2 | Health vital details; candidate strap estimate has explicit “estimate (unverified)” attribution. | Candidate-estimate caveat and per-reading provenance exist. | Extend same caveat to every surface. Explain imported measurements separately; avoid treating candidate estimate as calibrated measurement. |
| Skin temperature | Skin temperature display/projection and imported series. | Absolute display helper and source context exist. | Explain baseline-relative vs absolute meanings only where implementation verifies which value is shown. |
| Steps and activity | Step calibration, step estimates and activity history. | Calibration UI explains some device setup. | Explain estimated versus imported/device-counted steps and confidence/coverage. Keep calibration interaction distinct from metric definition. |
| Workout calories, distance, duration and HR | Workout summaries and imported/manual/detected sessions. | Rows include unit/source labels and session detail. | Explain data source and whether fields are absent, sensor-backed or estimated. Swift parity matrix governs active tracker specifics. |
| Stress | Stress engine and Stress screen/trends. | A dedicated view exists. | Full calculation description, source-quality caveats and context-dependent interpretation need a source-by-source review. |
| Vitality / health-span style indices | Metric series and dedicated health/trends screens where enabled. | Display names exist. | Document calculation availability, time window and limitations before offering personalized interpretation. Do not imply diagnosis or validated lifespan prediction. |
| VO2 max / fitness age | Workout/activity-derived series and dedicated surfaces where available. | Metric output may be displayed. | Verify exact source and implementation before specifying calculation or directionality. Interpretation content is not established by this inventory. |
| ECG / irregular rhythm / other advanced signals | Test Centre, capture/import and experimental paths. | Technical diagnostics and experimental gating exist. | Not a general-purpose clinical interpretation feature. Only expose explanations with explicit availability, experimental status and non-diagnostic framing. |
| Strap battery and synchronization status | BLE state, battery estimates, last-sync and status readouts. | Operational status labels and sync diagnostics exist. | These are device/transport metrics rather than health scores. Explain estimated battery life separately from measured charge. |

## Current explanation coverage

There are useful explanation building blocks: Today score-state copy, source attribution, stale-data labels, calibration states, candidate-estimate caveats, device calibration screens, sleep summaries, workout source badges and Test Centre diagnostics. They are distributed across presentation and domain helpers. This is not equivalent to FR-003's universal explanation for every displayed statistic.

For each visible health/workout statistic, record:

1. What the displayed field actually means and its unit/scale.
2. Whether it is measured, imported, computed or an estimate.
3. The implementation or upstream source that produces it.
4. The aggregation window, personal baseline and known limitations that the implementation supports.
5. Directionality and context, avoiding universal favorable/unfavorable judgments for context-dependent values.
6. A practical, wellness-oriented explanation and explicit insufficient-data behavior.

If implementation evidence is missing, label methodology as unknown pending source review. Do not add a formula or threshold based on product familiarity.

## Shared presentation recommendation

Create one stable metric identifier and explanation content model used by dashboard cards, detail screens, chart legends, workout summaries and goals. Bind each entry to verified calculation/source metadata and test coverage. Provide accessibility semantics and a consistent information action. Explanation content should distinguish a display-scale conversion from a changed stored/calculated value.
