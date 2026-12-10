# Proactive NOOP — Product Requirements

**Version:** 0.1 — proposed product baseline  
**Platform:** Android  
**Audience:** Personal use, non-commercial  
**Foundation:** Existing NOOP repository; see `docs/ARCHITECTURE.md`.

## 1. Product vision

Proactive NOOP is a premium, minimalistic, privacy-focused companion for WHOOP 5.0. It combines a modernized NOOP experience, WHOOP-inspired information design and proactive personal health guidance. It helps the user understand health and fitness measurements, track workouts, pursue personal goals and identify useful actions without requiring a subscription, account or cloud service.

## 2. Scope and priorities

- **P0:** Essential MVP and preservation of existing functionality.
- **P1:** High-priority proactive features, delivered after the MVP foundation.
- **P2:** Future enhancements, subject to approval.

Retain the existing BLE synchronization, Room database, backup/restore, analytics, provenance and supported integrations. Extend presentation components incrementally. Do not remove existing user-facing capabilities without explicit approval. Preserve upstream license and clean-room interoperability constraints.

## 3. Functional requirements

### FR-001 — Daily dashboard (P0)

**User story:** As a user, I want to understand my current health and readiness at a glance.

- Present recovery, strain, sleep and relevant vital measurements using existing NOOP outputs.
- Show device connection, battery and last successful synchronization where available.
- Provide navigation from each metric to its detail view and explanation.
- Distinguish current, stale, estimated, missing and demo values.

**Acceptance criteria:** Values match existing NOOP outputs for identical inputs; missing values are not represented as zero; the dashboard works offline and with seeded demo data.

### FR-002 — Navigation and visual design (P0)

- Provide a consistent, minimalistic, premium interface with clear visual hierarchy and predictable navigation.
- Make daily overview, health/sleep details, workouts, trends and settings readily accessible. Exact navigation structure belongs in `docs/DESIGN_SYSTEM.md`.
- Preserve access to existing device controls, diagnostics and secondary features.

**Acceptance criteria:** Every retained destination is reachable; back navigation and state restoration behave consistently; dark/light themes, larger text and accessibility labels are supported.

### FR-003 — Universal metric explanations (P0)

**User story:** As a user, I want to understand every displayed health statistic, how it is produced and whether its value is favorable for me.

Every user-facing health, fitness or workout statistic must have an accessible, discoverable explanation (for example an information icon opening a tooltip or bottom sheet). Reuse one explanation model and UI pattern across the dashboard, detail screens, charts, workout summaries and goals.

Each explanation contains:

1. Metric name and plain-language definition.
2. Unit and scale, if applicable.
3. How NOOP obtains the value: sensor measurement, imported data, derived statistic or algorithmic estimate.
4. How the value is calculated or interpreted, including relevant aggregation windows and limitations where known.
5. Directionality: higher is generally favorable, lower is generally favorable, a target range is preferable, or interpretation is context-dependent.
6. Personal baseline or reference context when available, clearly distinguished from population reference values.
7. A short practical interpretation and relevant caveats.

**Acceptance criteria:** All displayed metrics have an explanation accessible with a consistent interaction; measured values and estimates are explicitly distinguished; explanations reflect the actual NOOP implementation; metrics with context-dependent interpretation do not receive misleading universal good/bad labels; unknown methodology is labeled as such. New metrics cannot be accepted without corresponding explanatory content and tests. Do not invent clinical thresholds or proprietary WHOOP formulas.

### FR-004 — Workout tracker / Swift feature parity (P0)

**User story:** As a user, I want the Android app to offer the workout tracking experience already available in the Swift implementation of NOOP.

- Analyze the existing Swift workout tracker, relevant models, screens, state transitions and tests, then compare them with Android's existing Workouts functionality.
- Produce a feature-parity matrix before implementation, identifying reusable Android functionality, gaps and platform-specific constraints.
- Support starting, monitoring, finishing and reviewing tracked workouts to the extent supported by the reference implementation. Activity selection, pause/resume, live metrics, elapsed time, session editing, background behavior, and exercise/set/rep/weight logging must be evaluated against the reference; these individual capabilities are not assumed to exist.
- Reuse existing data sources and persistence contracts. Avoid duplicate workout records or implicit BLE commands.
- Provide workout history, details and explanations for displayed workout statistics, consistent with FR-003.

**Acceptance criteria:** The approved Swift parity matrix is implemented or deviations are explicitly documented; supported workout lifecycle actions work in the appropriate state; completed sessions persist and remain accessible after app restart; demo workflows can be exercised without a real strap; live sensor and background behavior are validated separately on physical hardware when applicable. Any persistence or analytics changes require separate approval and migration/parity tests.

### FR-005 — Health visualizations and trends (P0)

- Present sleep, recovery, strain, HRV, resting heart rate and other available metrics using readable charts and summaries.
- Offer appropriate historical periods (proposed: 7, 30 and 90 days where data permits).
- Show units, dates, source context and missing data clearly; provide accessible alternatives to color-only indications.

**Acceptance criteria:** Charts agree with underlying data, do not imply continuous measurements across missing periods, and support metric explanations. Demo and sparse-data scenarios are testable.

### FR-006 — Daily personalized recommendations (P1)

- Provide a small set of actionable daily suggestions informed by available recovery, sleep, strain, recent trends and personal goals.
- Initially use transparent, deterministic on-device rules rather than a cloud AI service; a local model or other AI approach is a future decision.
- Show why each recommendation was generated, the relevant inputs and limitations.
- Suppress or qualify recommendations when data is insufficient, stale or unreliable; avoid diagnoses, treatment instructions and false certainty.

**Acceptance criteria:** Identical inputs and rule configuration produce consistent recommendations; users can see the rationale; incomplete data produces an explicit insufficient-data state rather than invented advice; recommendation logic has unit tests and does not change underlying health scores.

### FR-007 — Personal goal tracking (P1)

- Allow users to create, edit, pause and remove personal goals with appropriate units, time windows and targets.
- Initial proposed goal types: sleep duration, workout frequency, and steps when reliable step data is available. Additional goals require an appropriate interpretation model.
- Display current progress, completion status and historical progress using available NOOP data.

**Acceptance criteria:** Goals persist across app restarts; progress uses the correct period and units; missing data is differentiated from missed targets; users can change goals without modifying the underlying measurements.

### FR-008 — Intelligent notifications (P1)

- Offer optional local notifications tied to meaningful events: morning recommendations, goal reminders, recovery/sleep insights and synchronization issues.
- Let users control notification categories, quiet hours and frequency; avoid repeated, low-value alerts.
- Respect Android notification permissions and background execution limits.
- Link notifications to the relevant screen and explain their trigger where applicable.

**Acceptance criteria:** Disabled categories and denied permissions do not produce unwanted notifications; duplicate events are suppressed; quiet hours are respected for these non-emergency reminders; notifications do not claim medical urgency based on unvalidated measurements. Scheduling and delivery limitations are documented and tested.

### FR-009 — Existing functionality and data preservation (P0)

- Retain existing BLE, synchronization, analytics, source attribution, database, backup/restore and existing user-facing features unless a change is approved.
- Keep real and demo data isolated, and ensure the redesign is compatible with the supported production migration path.
- Plan a separate application identity for the fork before testing alongside the original app on a real phone; do not overwrite or migrate the user's original NOOP installation without explicit approval and a backup.

**Acceptance criteria:** Existing regression tests pass, except documented pre-existing skips; Full and Demo debug builds succeed; backup and migration contracts remain intact; any hardware-facing changes receive physical-device validation.

## 4. Non-functional requirements

| ID | Requirement | Acceptance criterion |
|---|---|---|
| NFR-001 | Privacy and offline-first operation | Core features work without internet, accounts, telemetry or mandatory servers; no real health records are committed or sent to development tools. |
| NFR-002 | Maintainability | Kotlin and Compose; reuse current repositories and calculations; keep new screen state and business logic outside composables. |
| NFR-003 | Accessibility | Accessible labels, readable contrast, scalable text, consistent focus and explanations; information is not conveyed by color alone. |
| NFR-004 | Performance | Avoid unnecessary recalculations, blocking UI operations and additional BLE activity; measure performance on the demo emulator and a real device before setting numeric budgets. |
| NFR-005 | Reliability | Define loading, empty, partial, stale, error and permission-denied states where relevant; preserve data integrity. |
| NFR-006 | Compatibility | Keep the current Gradle wrapper, dependencies and Android support baseline unless an approved feature requires changes. |
| NFR-007 | Testability | Deterministic demo fixtures, focused unit tests, Compose/UI or end-to-end coverage for critical journeys, regression tests in CI and real-device checks for BLE. |
| NFR-008 | Transparency | Explicitly distinguish measurements, estimates and recommendations; the application is a wellness tool, not a medical diagnostic device. |

## 5. MVP and delivery sequence (proposed)

1. Foundation: design system, navigation and metric explanation framework.
2. Daily overview and redesigned metric details/trends.
3. Workout tracker: Swift/Android gap analysis, implementation and validation.
4. P1: daily recommendations and personal goal tracking.
5. P1: intelligent notifications and end-to-end quality assurance.

The order within P0 can be adjusted once the workout parity analysis is available. Preserve existing behavior throughout the rollout.

## 6. Out of scope for the initial release

- iOS redesign or feature development.
- Cloud backend, mandatory subscriptions/accounts, telemetry and cloud AI.
- Firmware modifications or reverse-engineering beyond upstream clean-room rules.
- Replacing established health metric algorithms or undertaking a full architecture rewrite.
- Medical diagnosis, treatment decisions and clinical alerting.
- Commercial distribution under the current license.

## 7. Definition of done

A feature is complete when its acceptance criteria are met, existing behavior is preserved, relevant automated tests pass, applicable demo screenshots and UI states have been inspected, documentation is updated, and required real-device checks are performed or explicitly recorded as outstanding. Full unit regression tests and both Full/Demo builds are required before merging. Existing intentional skips must be recorded, not silently disabled. A reviewer must verify the Git diff against the specification.

## 8. Open decisions

- Exact Swift workout capabilities and Android gaps; investigate the checked-in source before defining detailed feature parity.
- Final screen hierarchy, visual tokens and interaction design.
- Exact goal types, recommendation rules and notification categories/default cadence.
- Metric definitions, data sources and interpretation content, verified against existing code and appropriate references.
- Fork app identifier and name, backup/restore strategy for any eventual real-device migration.
- Numeric performance budgets after baseline measurements.
