# Product and architecture decisions

This log distinguishes explicit product direction from proposals that still need evidence or approval. A status of Accepted records user-provided direction; it does not claim implementation exists. Proposed decisions guide specification and can be revised before implementation. Unresolved items must be answered where listed before dependent behavior is built.

## Accepted product decisions

| ID | Decision | Status | Consequence |
|---|---|---|---|
| PD-01 | Today is the default landing screen. | Accepted | Cold start selects Today; preserve other route state where feasible. |
| PD-02 | Primary destinations are Today, Health, Workout and Trends; add Goals when goal tracking is functional. | Accepted | Goals is gated on end-to-end create/view/progress/manage behavior and persistence if applicable. |
| PD-03 | Integrate Coach and Insights into Today. | Accepted | Today provides entry points; existing detailed functionality remains accessible. |
| PD-04 | Group Sleep, Stress and Hydration under Health. | Accepted | Health is the navigation home; existing feature detail routes stay intact. |
| PD-05 | Workout opens history with a prominent Start Workout action. | Accepted | History-first landing with an obvious start route. |
| PD-06 | Retain mint accent and existing appearance customization. | Accepted | Reuse palette and saved appearance/chart/card/background preferences. |
| PD-07 | Use consistent metric explanation bottom sheets. | Accepted | A shared explanation surface covers metrics where shown. |
| PD-08 | Recommendations are deterministic, personalized and offline. | Accepted | Rules execute locally, are reproducible and explain their evidence. |

## Proposed architecture decisions

| ID | Proposal | Status | Rationale / guardrail |
|---|---|---|---|
| PA-01 | Treat the existing Android app as the implementation target and keep UI/data responsibilities in current Compose/Room layers. | Proposed | Matches verified project structure; confirm package ownership during implementation. |
| PA-02 | Extend Palette/PaletteTokens, Metrics, Theme and shared Components rather than creating screen-local design tokens. | Proposed | Required by AGENTS.md design-system rules. |
| PA-03 | Keep recommendation rules in a pure local component with explicit versioned inputs and outputs. | Proposed | Enables deterministic tests without network, UI or BLE. |
| PA-04 | Persist goals only through additive Room migration; review the GRDB twin and backup whitelist if goal records cross shared storage/backup contracts. | Proposed | Follows repository migration/parity constraints. |
| PA-05 | Integrate local notification policy with existing notification infrastructure, keeping smart alarm, wind-down and connection notifications separate. | Proposed | Limits regressions in established scheduling behavior. |

## Unresolved decisions

| ID | Question | Blocks | Required evidence or decision owner |
|---|---|---|---|
| U-01 | Which metric types can be goal targets, and which units, periods, directionality and aggregation rules apply? | Goal model, progress and Goals tab | Product decision based on existing metric records and unambiguous user-defined semantics; do not infer clinical thresholds. |
| U-02 | Should goals persist in Room only, appear in backups, or have a cross-platform GRDB representation? | Goal schema and migration | Inspect backup contract and establish cross-platform requirements before schema work. |
| U-03 | What does “personalized” mean for each recommendation rule: which individual baseline/records, time window, freshness and minimum evidence? | Recommendation rules | Rule-by-rule source audit and product review; no population cutoffs without provenance. |
| U-04 | Which exact actions may be recommended, and what rationale/limitations copy is approved? | Recommendation card and notification content | Product review grounded in existing app capabilities; recommendations must not trigger device actions automatically. |
| U-05 | Which notification categories, quiet hours, default opt-in, deduplication identity and lock-screen privacy policy should apply? | Intelligent notifications | Product/privacy decision and Android OS behavior validation. |
| U-06 | Which workout capabilities are fully verified on Android versus iOS, especially GPS, pause/resume, background operation and summary fields? | Workout scope and parity claims | Source audit plus device/strap validation recorded in WORKOUT_PARITY.md. |
| U-07 | Which trend ranges are supported for each metric, and what is each series’ timestamp basis? | Trend controls and chart labels | Verify stored data/query semantics metric by metric. |
| U-08 | For each metric, what measurement/calculation description, aggregation period, directionality and baseline are actually supported by source? | Metric explanation copy | Code/data audit using METRIC_CATALOG.md; say undocumented where proof is absent. |
| U-09 | What dark-mode default applies to a first install, given existing saved preference behavior and current app default? | Design foundation rollout | Inspect current preference initialization; retain saved values and choose a first-install policy explicitly. |
| U-10 | Which accessibility contrast targets and device/font-scale matrix are release gates in this project? | Design foundation QA | Agree validation matrix using existing tooling; no new dependencies required. |

## Change control

Update this file when a decision changes. Include status, evidence, consequences, and affected specifications. Proposed or unresolved decisions must not be described in user-facing implementation as shipped or verified behavior. Product decisions do not authorize changes that violate the BLE safety, offline/privacy, parity, migration or dependency constraints in AGENTS.md.

