# 009 — Daily recommendations

## Objective

Offer deterministic, personalized, explainable and offline daily guidance from verified local inputs, without changing health calculations.

## User stories

- As a user, I receive an action relevant to my own available context and can see why it was suggested.
- As a user, I can tell when evidence is insufficient or stale and receive no misleading recommendation.

## Approved guidance styling

The [approved Today screen](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-8) uses a compact guidance card after daily
health summaries with a subtle accent edge, approved action, attributed evidence, limitation
and a detail link. Use the existing eligibility, omission/insufficient-data and historical-date
rules. Preserve the recommendation evaluator, evidence ownership and existing route semantics.
Verify the approved card states alongside Feature 004.

## Functional requirements

- FR-01: Define a versioned deterministic rule set and eligible inputs before implementation; recommendations execute entirely on device.
- FR-02: Personalization must use verified user-specific records or established baseline context; rule rationale names the evidence used and its period.
- FR-03: Show an item only when required inputs are available and fresh according to documented policy; otherwise omit or disclose insufficient/stale evidence.
- FR-04: Recommendations are non-diagnostic, do not claim certainty, do not invent universal thresholds and do not modify metrics.
- FR-05: Use existing Coach/Insights entry points without duplicating their detail experiences; record dismissal locally only if behavior is defined.
- FR-06: Evaluate rules consistently for a given input set and rule version; no network or new AI dependency.

## Non-functional requirements

- NFR-01: Same inputs, rule version and time context produce the same result.
- NFR-02: Offline operation; minimal local state; no telemetry or remote export.
- NFR-03: Rule evaluation must not delay dashboard rendering.

## Scope and out of scope

In scope: deterministic rule evaluation, rationale and Today card. Out of scope: generative/cloud AI, new analytics formulas, diagnosis or automatic device actions.

## UI wireframe

```text
Today · Daily guidance
Action (plain language)
Why: relevant personal evidence + time period
Data quality/freshness · limitation
[Learn more] [Dismiss if supported]
```

## Existing reusable components

Existing Coach, Intelligence and Insights routes/cards as links; local analytics outputs, baseline/provenance models, Today InsightCard. Existing coach/AI functionality is distinct; do not label it deterministic without verification.

## Affected source files

Candidate android/app/src/main/java/com/noop/analytics/recommendation/Recommendation*.kt; TodayScreen.kt; AppViewModel.kt; Components.kt; existing analytics/baseline repositories (verify); tests

## Dependencies on other features

001, 003, 004, and available metric data from 005/006. Optional goal input depends on 008, and must not be required for initial recommendations.

## Measurable acceptance criteria

- AC-01: Rule set, version, required inputs, rationale and freshness policy are documented before coding.
- AC-02: For identical fixture inputs/version, output is identical.
- AC-03: Every shown recommendation names its relevant evidence and limitations; no recommendation appears when required evidence is absent/stale.
- AC-04: Evaluation uses no network, new dependency or changed metric calculation.
- AC-05: No-health-data and offline states are safe and explicit.

## Automated testing requirements

Pure rule tests with multiple input sets, boundary/missing/stale cases, determinism and rationale coverage; Today Compose tests for present/absent states; verify no I/O/network dependency.

## Manual validation requirements

Compare rule output with documented cases, inspect sparse/stale records and personalization across distinct synthetic profiles, verify airplane-mode behavior and non-diagnostic wording.

## Definition of Done

Rules and evidence policy are reviewed, implementation is deterministic/local, output is explainable and safe under missing data, and automated/manual checks pass.

## 2026-12-11 Android source audit and implementation plan

[Product FR-006](../docs/REQUIREMENTS.md#fr-006--daily-personalized-recommendations-p1) and PD-08 govern this proposal. The product owner resolved U-03 and U-04 in PD-09 in [DECISIONS.md](../docs/DECISIONS.md).

The source reference is cached `origin/main` at `5a9af080` (PR #8). Remote verification failed because GitHub DNS resolution was unavailable. Local `main` is at `22cdbea7`, seven commits behind. The working checkout is `codex/003-metric-explanations` at `246233b4` with pre-existing edits in the progress log, workout parity and planning docs, and specs 005–007. Features 001–003 and 005–006 are in the cached integration history. The 004 checkout is at `22cdbea7`; confirm the accepted Today placement and latest integration head before coding. Feature 007 and Feature 008 are outside the launch dependency chain. Feature 010 owns notifications. Any later rule referencing an existing user-set goal requires product review. Goal creation and target suggestions are outside 009.

### Input inventory

| Candidate | Source, window and availability | v1 treatment |
|---|---|---|
| Main sleep and imported sleep need | `WhoopRepository.sleepSessionsMerged` reconciles imported and computed sessions by richness. `SleepSession` has start/end timestamps and a source ID. Sleep uses wake date and separates nap credit from main sleep. `SleepModelLogic` reads `sleep_need_min` and gives imported need precedence in its hours-vs-need calculation. The UI can also fall back to a derived need with a 450-minute floor. | Use the underlying source-specific daily asleep minutes and explicit imported need for the same wake date, with an attributable, completed main session as the timestamp anchor. Confirm the importer joins these fields to the same cycle. The merged visual row alone cannot establish that join. |
| Debt, naps and consistency | `SleepModelLogic` builds nap credit and a separate local `SleepDebt.ledger` (last 14 usable nights, gaps skipped). The debt series can prefer imported debt. The local ledger uses a normative need and the sleep trend can prefer a separate imported need. `sleep_consistency` also exists as an imported series. | Keep these as context surfaces. There is no single interchangeable target or continuous 14-calendar-day evidence guarantee. Never add nap minutes to an imported main-sleep comparison. |
| Recovery/Charge | `TodayScoring` and `TodayScreen` distinguish scored, calibrating and carried readings. A scored row is date keyed and Today can carry a prior night's result. `WhoopRepository.recentDaysMergedFlow` can coalesce fields across providers. A refresh or BLE sync timestamp identifies retrieval, not observation. | Preserve Today scoring. Exclude carried scores, forecasts, display bands and ambiguous merged values as rule evidence. A current score by itself cannot establish a fresh personal trend. |
| HRV and resting HR | `ReadinessEngine` anchors on the explicit day when supplied, takes up to 30 preceding rows for baseline and requires at least seven samples before a signal can be produced. It applies the existing HRV log-domain and resting-HR baseline policies. Signal evidence carries current and reference values. The existing Today breakdown can instead anchor on the carried day. | Pass only traceable HRV and resting HR from a consistent source and bounded dates. Require both usable signals. Skip suspect, estimated-proxy or unattributable fields. A general readiness level can include other signals and is unsuitable as a trigger here. |
| Strain/Effort and load | Today resolves current live Effort with stored daily strain through `StrainScorer.effectiveEffort`; current day is partial. `ReadinessEngine` computes load from the last 7/28 available strain points with a 14-point minimum and may include the current row. These point counts need not represent consecutive calendar days. Feature 006 Trends uses calendar-based presentation. | Defer load-based actions until closed-day coverage and common scale/provenance are established. Chart points and forward-filled display values are unsuitable eligibility records. |
| Other vitals and Insights trends | Readiness's respiratory-rate field can represent imported RR or local RSA without a field-source flag. Insights presents correlations, workout cost and logged behavior comparisons with their own windows and sample gates. | Keep these as exploratory detail. Exclude experimental, unverified and proxy estimates and avoid translating associations into causal advice. |

Today already renders Synthesis with a Readiness pill and a folded Charge breakdown. Reuse shared `InsightCard` styling and the breakdown as the activity rule's detail destination. The card shows the scoped evidence itself because the breakdown can include additional signals. The existing `TodayNavigationActions` Coach and Insights callbacks stay available under their current gating. Coach prompt chips are local suggestions for questions, with fallback prompts, while chat uses a configured provider or custom endpoint through `CoachViewModel`. The recommendation evaluator has no Coach dependency. Opening Coach remains a separate user action with no prefilled evidence or automatic send. Insights stays the existing route for exploring associations. Sleep guidance opens the existing Sleep detail, with Insights available from Today.

### Proposed rule set v1

Capture one explicit evaluation instant and zone. Use the existing `logicalDay(ZonedDateTime)` helper for the guidance day and the existing sleep wake-date mapping for joining records. The helper subtracts four elapsed hours, which can differ from 04:00 wall time on DST transition dates. Use the same helper to determine expiry and retain the existing Today preference for a newly banked calendar-day score before rollover. A completed main sleep must resolve to the guidance day and end at or before evaluation, and it expires when the helper advances the day. Do not display guidance beside a different dated overnight summary during the rollover interval. Prior baseline rows use calendar dates relative to that same anchor. Missing or future timestamps never inherit freshness from sync. Pin source selection to the repository's active source context. Accept a duplicate required field only if it represents the same source observation and agrees. Competing plausible records with unresolved identity or values make that rule unavailable. Apply the same gate to direct imports and local outputs.

| Rule/version | Eligibility and required evidence | Suggested action, rationale and limits |
|---|---|---|
| `sleep-opportunity/1` | One completed, attributable main session ending on the current wake date, positive asleep minutes and explicit positive `sleep_need_min` from the same supported import cycle. Apply the strict existing hours-vs-need comparison, below 100%, with no added magnitude threshold. Equality is a valid no-match. Skip if rounding at the existing displayed precision would show equal durations. Missing need never uses the dashboard fallback. Ambiguous source/cycle, partial sleep or unverified local staging results make the rule unavailable. Imported duration and need are accepted estimates with disclosure. | “Consider allowing more time for sleep tonight.” Show last night's asleep duration and the same night’s imported sleep-need estimate. “Both are estimates. One night can vary.” Match existing Sleep units; give no number of minutes to add and set no alarm or goal. |
| `activity-check-in/1` | Current completed main-night anchor and attributable HRV and resting HR for that night. Use the same supported provider and metric method for current and prior observations. Supply only those two fields to the existing Readiness signal calculation with the explicit day and at most the preceding 30 calendar days. Require at least seven dated baseline observations for each field and require both existing signals to be emitted after existing baseline checks. Both must be WATCH or BAD. An opposing GOOD flag suppresses the item; a NEUTRAL flag is a valid no-match. Stale nightly evidence, sparse or incompatible baselines and ambiguous attribution make the rule unavailable. Use existing signal outputs and never publish a second readiness level. | “Check how you feel before choosing today’s workout intensity.” Show both current readings, personal reference values and the baseline period. “Wearable readings can vary. Consider how you feel and what you have planned.” Give no intensity prescription or clearance. |

Sleep ranks first when both rules match because its action addresses a directly explained sleep comparison with fewer inferred inputs. Activity shows when it alone matches. Return at most one item, with the versioned rule ID as the stable final tie-break for any later rules. Invalid data suppresses the affected rule and allows an independent eligible rule. No daily state, dismissal or persistence is needed for v1.

### Today interaction and implementation slices

- On the current day only, place one Daily guidance card below the score overview at the accepted 004 insertion point. Show action, evidence with dates, limitation and one clearly named existing detail link. Use shared tokens, localizable strings and the existing navigation callbacks. Keep the existing Synthesis, Coach and Insights meanings and entry points. Historical Today pages omit the region.
- While the source is loading, omit the guidance region and render the dashboard normally. After load, a current eligible item takes precedence over unavailable evidence for a different rule. With no item and any unresolved rule, show a compact “Not enough recent data for daily guidance” state. When every rule resolves with no recommendation, omit the region. A verified opposing signal is a resolved suppression. Apply the same states offline and avoid connectivity prompts.
- Slice 1 establishes source-specific evidence adapters in the existing repository/ViewModel path. Confirm importer cycle alignment, main sleep selection, baseline source/method and duplicate resolution with fixture traces before enabling either rule. If a join is unsupported, leave that provider ineligible. Reuse existing selectors and read-only APIs. Avoid storage changes. Pin one coherent input snapshot and discard results when the active registry source, instant boundary or input revision changes.
- Slice 2 implements a pure Kotlin evaluator in `com.noop.analytics.recommendation`. Input contains version, instant, zone, canonical day and typed evidence; output contains rule ID, stable evidence references and typed reasons for no item. Keep Android resources at the renderer. Re-evaluate on evidence change, day/zone rollover and foreground, outside the render path. Reuse existing baseline math and preserve metrics; test that the scoped HRV/RHR signals are identical to the existing engine's corresponding signals with equivalent verified inputs. Android-first here covers the product shell only. Any change to shared analytics or storage would require Swift parity and separate scope review.
- Slice 3 wires Today, adds seeded checks, and reviews the actual diff independently against the source, acceptance criteria and design contracts. Begin application work only when explicitly requested, from a separate feature checkout based on refreshed integration.

### Verification and evidence to collect

| Criterion | Planned proof |
|---|---|
| AC-01 | Review this inventory and both versioned rules. Record decisions on scope/copy and source fixture traces identifying source, wake date, observation timestamp, provenance and baseline coverage. |
| AC-02 | Pure JVM fixtures use fixed instant, zone, version and data. Assert complete typed-output equality across repeat evaluation, new evaluator instances and permuted input order. Include equal-priority handling, deterministic duplicate normalization, DST and rollover boundary tests. |
| AC-03 | Test sleep-only, activity-only and both-eligible ranking. Test old main-night data even after a fresh sync, future/incomplete sleep, missing personal need, six baseline nights, absent/mixed provider fields, duplicate disagreement, opposed HRV/RHR flags and equal displayed sleep durations. Assert evidence and limitation content and no misleading item. Compose tests assert card, resolved omission, historical omission and insufficient-state semantics, and detail navigation/back. |
| AC-04 | Review dependency and schema diffs and trace the call path for disk reads confined to existing owners and no evaluator network, SDK/client, BLE or writes. Compare existing score, sleep and readiness outputs on identical regression fixtures. Run focused JVM tests, then full Android JVM tests and both debug builds per DEVELOPMENT.md. |
| AC-05 | Seed separate Demo profiles for sleep-only, activity-only, both signals competing for one card, stale, empty or missing, conflicting source/flags and complete no-match. DemoSeeder already creates dated sleep and daily rows and imported-style need; add controlled scenario fixtures with fixed wake times instead of relying on the default seed's wall clock or random distribution. Prove the same eligible output after a cold launch in airplane mode, and an explicit insufficient-data state on empty offline launch. Verify transitions at rollover and after local data changes. Inspect both themes, large text, focus and TalkBack on the emulator. Save evidence under ignored `android/captures/009/`. |

**2026-12-22 acceptance scope:** The product owner waived the TalkBack walkthrough for Feature 009. Both themes, enlarged text, keyboard focus, controlled offline scenarios and the rollover and local-data transitions remain required.

### Product review before implementation

- U-03. Approve an import-backed start with a narrow, source-verified activity rule. Some users with strap-only data may initially receive the insufficient-data state. Expanding sleep eligibility to NOOP-computed durations or a locally estimated need requires an explicit evidence and wording decision.
- U-04. Approve the two action and limitation texts and which card wins when both match. Sleep-first is proposed. Dismissal is deferred because it would require defining how long dismissal survives and how it responds to new evidence.


### Approved v1 policy and integration verification

On 2026-12-11, the product owner approved the narrow launch coverage, both actions and their wording, and sleep-first priority. Remote verification and fetch confirmed origin/main at `c70b1adb` (PR #9). Implementation uses the separate `codex/009-daily-recommendations` checkout. Feature 004 is still Planned on that base. Its current spec places guidance after the health summaries and before Coach and Insights. Bind the region ahead of the existing Today navigation shortcuts on this base.

Source verification found a persistence gap. WHOOP's physiological cycle parser reads the wake timestamp, asleep duration, need, HRV and resting HR from the same raw cycle row. The importer splits them into date-keyed daily and series rows, merges sleep-derived fields into the daily record, and performs separate upserts. The same source and wake date cannot prove cycle identity across partial imports, competing same-date rows or re-imports. Existing score provenance records do not restore these associations. The v1 evaluator can accept a coherent cycle but the current Room projection does not establish one. A local snapshot from a uniquely matched raw cycle and main sleep is proposed for review. Existing imports would require re-import to obtain that evidence.

### Approved local evidence storage

The product owner approved a small local snapshot and re-import for existing records. Android writes at most 31 nights from the latest complete supported WHOOP import to a versioned atomic file under the app’s no-backup directory. Each night originates from exact cycle-start and wake timestamps shared by the two raw CSV tables and an explicit non-nap sleep with valid start and wake timestamps. Identical duplicates collapse. Multiple possible observations for a day or multiple different main sleeps for a cycle exclude the affected night. Disagreeing asleep durations suppress the sleep rule for that night. Imports containing either sleep or cycle data clear the prior snapshot before the existing import writes. A successful complete import can publish a replacement. Workout-only and journal-only imports leave evidence alone. A partial or interrupted health import consequently leaves those recommendations unavailable until the next complete import.

The snapshot is Android-local feature state with no Room schema, external backup key or health-score changes. Import, Demo seed, canonical WHOOP erasure and database restore serialize through one mutation lock. Erasure and restore invalidate the snapshot before changing the underlying recordings. Today reads it through the active source context and verifies the original sleep row still exists with unchanged bounds. Edits and deletions observed through Room suppress the affected observations. Current-day guidance follows the current Today date and uses the existing Sleep and Charge-breakdown actions. Demo fresh-seeding supplies a synthetic snapshot through the same local store. Existing seeded Demo installations keep their data and require fresh fixtures to exercise eligible seeded cards.
