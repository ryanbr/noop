# Implementation roadmap

This roadmap orders the feature specifications so shared contracts land before dependent screens. It is a proposal for implementation sequencing, not evidence that any listed feature is complete. Preserve the existing BLE, analytics and database behavior throughout. Keep changes scoped to one feature at a time; introduce no dependency without a separately approved need.

## Dependency order

| Order | Feature | Depends on | Exit milestone |
|---|---|---|---|
| 0 | Existing behavior and route inventory | Current app and architecture/gap docs | Route, preference, metric source, workout and notification baselines audited |
| 1 | [Design foundation](../specs/001-design-foundation.md) | 0 | Tokens/components cover dark and light redesign surfaces; saved appearance remains intact |
| 2 | [Navigation](../specs/002-navigation.md) | 1 | Today default; Health/Workout/Trends routes; legacy destinations audited; Goals tab gated |
| 3 | [Metric explanations](../specs/003-metric-explanations.md) | 1; metric catalog | Shared explanation sheet and completeness checks; no invented method details |
| 4A | [Today dashboard](../specs/004-today-dashboard.md) | 1–3 | Today uses existing records and exposes Coach/Insights |
| 4B | [Health overview](../specs/005-health-overview.md) | 1–3 | Sleep, Stress and Hydration grouped with existing details preserved |
| 4C | [Trends](../specs/006-trends.md) | 1–3; supported metric series | Existing supported series are charted accessibly without formula changes |
| 4D | [Workout tracker](../specs/007-workout-tracker.md) | 1–3; parity audit | History-first entry and supported recording behavior verified |
| 5 | [Goal tracking](../specs/008-goal-tracking.md) | 1–3, Health/Trends context; goal semantics decision | End-to-end local goal flow and persistence pass; only then expose Goals tab |
| 6 | [Daily recommendations](../specs/009-daily-recommendations.md) | 1, 3, 4A; verified local data | Deterministic, explainable, offline recommendations pass fixture and missing-data tests |
| 7 | [Intelligent notifications](../specs/010-intelligent-notifications.md) | 1–2; 5 and/or 6, depending on category; notification policy decision | Optional local notifications are deduplicated and existing alarms remain unchanged |

Features 4A–4D can be implemented independently after their shared foundations. Goal tracking does not block the initial four primary destinations. Recommendations can begin without goals; goal inputs can be added later only through an explicit rule decision. Notifications may cover goal events, recommendations or both, after each source feature is ready.

## Milestones

### M0 — Verified baseline
Audit the actual Android route enum and contextual links, appearance preferences, data/provenance owners, current workout recording behavior, and notification schedulers. Resolve documentation discrepancies before moving routes. Record unsupported parity items as open.

### M1 — Shared UI and route shell
Complete the token/component contracts and navigation shell. Verify existing destinations remain reachable and user customization persists. No health calculations or BLE behavior changes.

### M2 — Trust and understanding
Implement the shared metric explanation surface and coverage validation. Confirm each explanation against source code/catalog evidence; unresolved methods remain explicitly undocumented.

### M3 — Core daily product
Deliver Today, Health and Trends as separate reviewable features. Each consumes existing data and handles empty, partial, stale and estimated values. Coach and Insights are surfaced from Today while their existing detailed routes stay accessible.

### M4 — Workout experience
Deliver the history-first Workout entry and supported tracker UI after reconciling claims with WORKOUT_PARITY.md and implementation. Physical strap validation is required for any changed live-recording path.

### M5 — Goals
Decide supported goal measures, periods, directionality, progress aggregation, lifecycle and backup policy. If persistence is required, use additive Room migration and review the GRDB/backup contract. Enable the Goals tab only after full workflow and migration acceptance.

### M6 — Recommendations
Document rule IDs, input requirements, freshness policy, rationale, and behavior under missing data. Test determinism with multiple distinct fixtures. Do not change metric calculations or call a generative/cloud service.

### M7 — Notifications
Decide categories, opt-in, quiet hours, privacy, deduplication and freshness gates. Integrate with existing notification infrastructure only after regression tests and device validation.

## Change and verification gates

- Keep each feature independently reviewable; avoid combining unrelated schema, UI and BLE changes.
- Follow AGENTS.md parity and migration rules. Analytics and stored data must remain unchanged in UI-only milestones.
- Automated checks are the feature-specific requirements in each specification; run affected tests first, then the applicable complete Android suite when implementation is undertaken.
- UI changes use Palette/Metrics tokens and receive both-theme/accessibility review.
- BLE changes require the documented safety contract and physical strap validation; this roadmap does not authorize BLE changes.
- Do not treat proposals, acceptance criteria or wireframes in these documents as verified shipped functionality.

