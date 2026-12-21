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
| PD-09 | Feature 009 launches with a verified WHOOP import-backed sleep opportunity and personal-baseline activity check-in. | Accepted 2026-12-11 | Use the approved actions and limitation copy with sleep-first ranking. A private evidence snapshot is allowed. Existing records qualify after re-import when the source join is verified. See [Feature 009](../specs/009-daily-recommendations.md). |
| PD-10 | Follow sleep schedule uses the enabled wind-down plan on all wake days with the phone overrides. When only the phone alarm is enabled, use its selected weekdays. | Accepted 2026-12-13 | Without a plan for the relevant night, use the saved fixed hours or pause guidance notifications and explain why in Settings. |
| PD-11 | Use the approved Data-Focused Modern / Electric Precision visual direction, with darker green/violet/blue/teal accents and subtle glow. | Accepted 2026-12-17 | Apply shared tokens and components across Today, Health, Workout, Trends and Goals. [Palette](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=5-2). |
| PD-12 | Health includes at-a-glance Stress and Hydration values where available; Workout emphasizes plans and quick strength logging alongside accessible history and existing activity recording. | Accepted 2026-12-17 | [Health](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-92), [Workout flow](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-2). Preserve existing supported workflows and data semantics. |

## Proposed architecture decisions

| ID | Proposal | Status | Rationale / guardrail |
|---|---|---|---|
| PA-01 | Treat the existing Android app as the implementation target and keep UI/data responsibilities in current Compose/Room layers. | Proposed | Matches verified project structure; confirm package ownership during implementation. |
| PA-02 | Extend Palette/PaletteTokens, Metrics, Theme and shared Components rather than creating screen-local design tokens. | Proposed | Required by AGENTS.md design-system rules. |
| PA-03 | Keep recommendation rules in a pure local component with explicit versioned inputs and outputs. | Proposed | Enables deterministic tests without network, UI or BLE. |
| PA-04 | Persist goals with an additive Room migration and keep the shared storage and backup contracts under review. | Resolved in U-02 | The accepted Feature 008 decision below defines Android and Apple behavior. |
| PA-05 | Integrate local notification policy with existing notification infrastructure, keeping smart alarm, wind-down and connection notifications separate. | Proposed | Limits regressions in established scheduling behavior. |

## Unresolved decisions

| ID | Question | Blocks | Required evidence or decision owner |
|---|---|---|---|
| U-01 | Which metric types can be goal targets, and which units, periods, directionality and aggregation rules apply? | Goal model, progress and Goals tab | Product decision based on existing metric records and unambiguous user-defined semantics; do not infer clinical thresholds. |
| U-02 | Should goals persist in Room only, appear in backups, or have a cross-platform GRDB representation? | Goal schema and migration | Inspect backup contract and establish cross-platform requirements before schema work. |
| U-05 | Which remaining category, opt-in, deduplication and lock-screen privacy policies should apply? See PD-10 for the accepted sleep-schedule policy. | Intelligent notifications | Product/privacy decision and Android OS behavior validation. |
| U-06 | Which workout capabilities are fully verified on Android versus iOS, especially GPS, pause/resume, background operation and summary fields? | Workout scope and parity claims | Source audit plus device/strap validation recorded in WORKOUT_PARITY.md. |
| U-07 | Which trend ranges are supported for each metric, and what is each series’ timestamp basis? | Trend controls and chart labels | Verify stored data/query semantics metric by metric. |
| U-08 | For each metric, what measurement/calculation description, aggregation period, directionality and baseline are actually supported by source? | Metric explanation copy | Code/data audit using METRIC_CATALOG.md; say undocumented where proof is absent. |
| U-09 | What dark-mode default applies to a first install, given existing saved preference behavior and current app default? | Design foundation rollout | Inspect current preference initialization; retain saved values and choose a first-install policy explicitly. |
| U-10 | Which accessibility contrast targets and device/font-scale matrix are release gates in this project? | Design foundation QA | Agree validation matrix using existing tooling; no new dependencies required. |

## Accepted Feature 002 navigation decisions

| ID | Accepted decision | Product consequence |
|---|---|---|
| NAV-01 | Use a passive Health landing page and keep Health Monitor as an explicitly opened screen. | Selecting Health does not request realtime HR. The existing monitor still starts its live readout when opened. |
| NAV-02 | Show an unavailable Start Workout action with a Devices path or explanation when unbonded. Keep manual Add. | Start remains discoverable offline while recording eligibility stays with the existing flow. |
| NAV-03 | Use a fixed Today More action and direct profile access. Reselect Today to return to its root. | Four primary slots with predictable access to grouped destinations. A persistent More action on every screen would require additional shell chrome. |

Accepted on 2026-12-10. Implementation is authorized once Feature 001 is accepted and
integrated. NAV-02 specifies the unbonded interpretation of AC-02. NAV-03 defines what
always-reachable More means for the initial four-tab shell.

## Accepted Feature 008 decisions

| ID | Decision |
| --- | --- |
| U-01 | Weekly saved-workout minimum with a user-entered target. Use deduplicated Workout history, the workout start timestamp and a Monday-based week in the goal's saved time zone. Target edits begin the next week. |
| U-02 | Additive Android Room storage and Android .noopbak SQLite restore. The Apple GRDB schema and shared settings.json keys retain their existing contract. |

Approved on 2026-12-11. The [goal spec](../specs/008-goal-tracking.md#approved-initial-contract) records the counting, coverage and history rules.

## Change control

Update this file when a decision changes. Include status, evidence, consequences, and affected specifications. Proposed or unresolved decisions must not be described in user-facing implementation as shipped or verified behavior. Product decisions do not authorize changes that violate the BLE safety, offline/privacy, parity, migration or dependency constraints in AGENTS.md.

