# 009 — Daily recommendations

## Objective

Offer deterministic, personalized, explainable and offline daily guidance from verified local inputs, without changing health calculations.

## User stories

- As a user, I receive an action relevant to my own available context and can see why it was suggested.
- As a user, I can tell when evidence is insufficient or stale and receive no misleading recommendation.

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

