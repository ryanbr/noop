# Proactive NOOP design system

## Purpose and constraints

This specification defines a visual and interaction system for the Proactive NOOP Android redesign. It builds on the checked-in Compose design tokens and components in the Android UI package. It does not change calculation methods, acquisition, dependencies, or strap behavior.

The visual direction is premium, calm, minimal and WHOOP-inspired, with an independent NOOP identity. Dark is proposed for first launch (U-09 in the [decision log](DECISIONS.md)). Light remains fully supported. Do not copy WHOOP logos or proprietary assets. Existing privacy, provenance and clean-room constraints in [AGENTS.md](../AGENTS.md) remain product requirements.

## Approved visual direction · 2026-12-17

The approved Android redesign is **Data-Focused Modern / Electric Precision**, with a
balanced, darker palette and restrained luminous accents. See the [approved palette](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=5-2),
[primary destinations](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-2), [updated Health details](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-92)
and [strength-focused Workout flow](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-2). These are editable visual specifications
with illustrative Demo data. Existing calculations, source semantics and availability determine the
actual values and actions.

| Proposed shared visual role | Dark design reference | Usage |
|---|---|---|
| Canvas | #0F151D | Matte app background |
| Raised card | #19232F | Compact, clearly bounded cards |
| Hairline | #304252 | Card borders, dividers and chart grid |
| Primary text | #F4F6F8 | Main values and headings |
| Secondary text | #A8B9C9 | Units, dates and supporting labels |
| Brand accent | #27B09A | Selected navigation, primary actions, links |
| Charge reference | #43B957 | Recovery gauge and related accents, subject to existing score bands |
| Rest reference | #8170D4 | Sleep identity |
| Effort reference | #2985D6 | Activity identity |
| Stress reference | #D6A150 | Stress identity, retaining existing score interpretation |

Introduce or revise these roles only through the shared Palette/PaletteTokens and Metrics owners.
Use the existing recovery and stress band logic, supported scales and state labels. The Figma colors
describe a visual treatment and do not redefine physiology. Apply semantic light equivalents with
sufficient contrast on the existing warm-paper/white theme. Verify text and control contrast,
including foreground on accent, and adjust shared token variants where necessary.

Use 16 dp horizontal page gutters, 8–12 dp component gaps, 12 dp card rounding, thin borders,
and restrained elevation. Apply NoopType / Android sans with tabular numeric roles. Prefer large
readable metric values, clear units, short labels and explicit date/source context. Allow cards
and rows to wrap or stack at larger font scales. Preserve the 48 dp minimum interactive target.
Use a fixed bottom navigation presentation with five existing labeled destinations once Goals is
eligible. The selected icon and label receive a dark teal background and moderate emphasis.
Reserve bottom inset space so scrollable content remains unobscured. Retain the user's saved
navigation, appearance, chart, card and background choices where supported; the approved style
defines the default design reference for the redesign.

Circular gauges have a neutral track and a colored arc on a known scale. Display the numeric
value and unit inside or alongside the ring. Show an empty track with an explicit unavailable
state for missing readings; preserve carried/stale dates and calibration explanations.
For the default dark style, use an approximately 6 dp soft halo at approximately 19% opacity
on colored gauge arcs, chart lines/points and selected navigation or meaningful accent details.
Surfaces and text remain crisp and matte. Glow is decorative, secondary to the value, and must
respect reduced-motion and light-theme contrast. Do not animate it continuously or depend on
it for status. Apply the same subtle treatment to chart gaps, never bridging absent observations.

Use compact, source-aware cards, a consistent explanation affordance on metric details and
a single shared explanation sheet. Guidance shows its approved action, inputs, limitation and
detail link. Health summary rows show actual values with their units and state whenever available,
including Stress and logged Hydration. Retain Health Monitor as an explicitly opened route.
Workout uses a history-accessible training hub, reusable plan and template editors, set logging,
and the existing live activity recorder. Goals show a user-defined weekly target, actual
progress and active/paused state. Details and edit paths stay accessible.

## Existing Compose foundation

Feature 001 uses `Metrics.minTouchTarget` for the shared action target and
`Palette.textOnAccent` for foreground text on the selected accent fill. Android
continues to use System on a fresh install while the first-launch default is open
in [DECISIONS.md](DECISIONS.md). The existing appearance preference remains authoritative.

Use `DesignStateMessage` for inline content feedback. Provide a localized title that
identifies the state, optional context and one optional action. Decorative color
supports the title. Reading order is title, detail, then action. The component
uses a polite live region for changes in data availability. Use it for discrete
state changes. Shared buttons keep enabled label and fill colours opaque during
a press and use an outline for feedback, including with Reduce Motion enabled.
Keep ring and chart summaries textual and localized, with the displayed value, unit, time
context and data state where applicable. Keep motion decorative and reuse the
existing reduced-motion policy.

| Existing element | Source | Design-system treatment |
|---|---|---|
| Dark and warm-paper light token sets | PaletteTokens.kt, Theme.kt | Reuse as theme foundations. |
| Semantic metric colors and status colors | PaletteTokens.kt | Reuse for data identity with text/icon/pattern cues. Color must not imply clinical judgment. |
| Typography tokens | PaletteTokens.kt, Theme.kt (NoopType) | Reuse and formalize type roles below. Keep rapidly changing numerals tabular. |
| Surface/card primitives | Components.kt (NoopCard, frostedCardSurface) | Extend with quieter surfaces and reliable contrast. Blur is decorative only. |
| Metric gauges | Components.kt (GlowRing, RecoveryRing) | Reuse geometry and semantics. Keep glow subordinate to the value. |
| Chart primitives | TrendsScreen.kt, TodayScreen.kt | Reuse Canvas charts and axes. Standardize gaps, units, range selection and accessible summaries. |
| Theme preferences | PaletteTokens.kt (AppearanceMode, Palette.active), Theme.kt | Preserve System/Light/Dark and saved preferences. Resolve the first-launch default through U-09. |
| Screen shell/navigation | AppRoot.kt | Preserve route coverage and More groups while adopting the primary destinations defined below. |
| Workout UI | WorkoutsScreen.kt, WorkoutStart.kt, LiveWorkoutScreen.kt | Reuse source-aware history and active-session components after the parity audit in [WORKOUT_PARITY.md](WORKOUT_PARITY.md). |

The app already supports configurable appearance, chart, background and card options. Map those settings into the redesign where possible. Do not silently drop saved choices.

## Color and semantic roles

The updated Android shared palette uses dark canvas #0F151D, dark raised surface #19232F, primary text #F4F6F8, dark mint accent #27B09A, light warm-paper canvas #EAE3D4, white surface #FFFFFF, light ink #1A2230, and light mint accent #149A78. Resolve colors through PaletteTokens/Palette.

| Role | Dark treatment | Light treatment | Usage |
|---|---|---|---|
| Canvas | Blue-charcoal base | Warm paper | Main screen background |
| Surface 1 | Raised charcoal | White | Primary card, sheet |
| Surface 2 | Overlay/inset charcoal | Warm inset | Nested grouping, inputs |
| Text hierarchy | Existing primary/secondary/tertiary | Existing ink hierarchy | Tertiary content remains readable |
| Brand accent | Mint | Deeper mint | Selected navigation, links, focus and primary action |
| Recovery data | Existing recovery ramp | Existing light ramp | Data encoding only |
| Effort/strain | Existing effort ramp | Existing light ramp | Metric identity |
| Rest/sleep | Existing rest and stage colors | Existing light equivalents | Metric identity and stage legends |
| Status | Existing positive/warning/critical tokens | Existing equivalents | Operational or explicitly defined rule state |
| Unknown/unavailable | Neutral text and outline | Neutral text and outline | Missing, stale, permission denied or unsupported |

Verify contrast in both schemes. Pair color with a label, shape, pattern or icon. Never use hue alone to convey state.

## Typography

Reuse NoopType and the existing Compose font choices. Formalize these roles rather than introducing a font dependency.

| Role | Use |
|---|---|
| Display metric | One primary dashboard value, large rounded style, tabular digits |
| Screen title | Screen heading, sentence case |
| Section title | Card and chart headings |
| Body | Explanatory and recommendation copy |
| Label | Units, dates, source labels and controls |
| Caption | Secondary provenance/time context, never the sole carrier of meaning |
| Numeric data | Tabular/monospaced digits for timers, changing HR and aligned comparisons |

Reserve uppercase overlines for short, nonessential labels. Support font scaling without clipping or shrinking text to fit.

## Spacing, layout, elevation and shape

Use existing Metrics spacing tokens and shared Compose modifiers. Avoid per-screen ad-hoc spacing.

| Token | Recommended base |
|---|---:|
| xsmall | 4 dp |
| small | 8 dp |
| medium | 12 dp |
| large | 16 dp |
| xlarge | 24 dp |
| section | 32 dp |

Use a single-column mobile information flow with consistent gutters, full-width charts and minimum 48 dp targets. Use modest corner rounding, subtle borders and sparse elevation. Distinguish layers mainly through surface tokens and hairlines. Avoid heavy shadows, constant glow, ornamental gradients and nested cards.

## Navigation

The initial bottom bar contains Today, Health, Workout and Trends. Add Goals after [Feature 008](../specs/008-goal-tracking.md) meets its acceptance criteria. Use text labels and a selected-state icon treatment. Switching tabs preserves each top-level stack. Detail pages and explanation sheets are nested, not extra tabs. Keep Settings/More reachable from Today and a dedicated More/Settings hub. Complete map and wireframes are in [NAVIGATION.md](NAVIGATION.md).

## Buttons and interactions

| Pattern | Treatment |
|---|---|
| Primary action | Filled accent, one dominant action per context |
| Secondary action | Tonal or outlined |
| Tertiary action | Text button for non-destructive navigation |
| Destructive action | Explicit label and confirmation where data/session loss can occur |
| Icon button | Minimum 48 dp target and meaningful content description |
| Selection/filter | Shape/fill and accessible selected semantics, not color alone |
| Feedback | Inline state or snackbar tied to the action. Do not claim strap success before observing completion. |

Important actions must not depend on gestures alone. Confirm discarding or ending a workout according to existing session behavior.

## Metric cards and progress rings

A metric card contains the metric name, value with unit and time context, source/freshness qualifier when material, compact trend or baseline only when available, and explicit missing/stale/estimated/calibration state. Never show missing as zero. Distinguish imported value, on-device calculation, sensor measurement and estimate.

Reuse GlowRing/RecoveryRing as drawing primitives. Keep the ring secondary to the value. Accessible labels include name, value, unit, reference context and state. If there is no verified target or meaningful denominator, do not draw a completion ring.

## Charts and visualizations

Reuse existing chart implementations and standardize:

- Range controls appropriate to available data. The requirements propose 7, 30 and 90 days where data permits.
- Clear axes, units, dates and source context.
- Real gaps for missing samples. Never imply continuous measurement through a gap.
- Text summaries and accessible exploration independent of color.
- Consistent metric identity colors across cards, legends and details.
- Visible distinction between observed/imported series and calculated estimates.
- No invented reference bands, thresholds or target zones. Draw them only when implementation or a user goal supplies them.

## Recommendation and goal cards

Recommendation cards show the action, brief rationale, data context and freshness/limitations. If inputs are insufficient or stale, show that state rather than generic advice. Recommendations are wellness guidance, not diagnosis.

Goal cards show the user-defined target, unit, period, observed progress and remaining time only where computable. Identify progress source and period. Separate missing data from a missed target. Never mutate measurements to match a goal.

## Metric explanation bottom sheet

Use one scrollable modal sheet. Open it from the trailing header information icon on a metric detail screen. Overview cards and charts route to the detail. Provide a close action and restore focus on dismissal. Include:

1. Meaning: plain-language definition and metric name.
2. Value and unit: actual unit/scale, or “unitless score” only when established.
3. Method: measured, imported, calculated or estimated, using current record provenance if variable.
4. Calculation and aggregation: only the method/window confirmed by implementation. Otherwise state that the exact method is not documented in this app.
5. Directionality: supported favorable direction or context-dependent interpretation. No universal thresholds.
6. Personal baseline: only if available, with period, distinguished from population references.
7. Practical interpretation and limitations: concise and non-diagnostic.

Use [METRIC_CATALOG.md](METRIC_CATALOG.md) as the content audit source. Explanation records need stable IDs, localization keys, source/method metadata and a completeness test. New metrics require explanation coverage.

## Workout tracker components

Reuse source-aware session rows, filters, manual editing, active workout clock/persistence, live HR sampling, zone rail and current sensor projections. The experience should provide workout start/sport selection, verified recording/paused/stale states, elapsed time, live HR and zone when available, existing effort output without recalculation, optional GPS/sensor fields when available, confirmed end/discard controls and a saved summary.

Capabilities remain subject to the parity audit in [WORKOUT_PARITY.md](WORKOUT_PARITY.md). This specification does not assume unverified features.

## Loading, empty, stale and error states

| State | Presentation |
|---|---|
| Loading | Preserve page structure with restrained placeholders; no fabricated values |
| Empty | Explain absence and offer a relevant next action |
| Partial | Render available metrics and identify unavailable fields individually |
| Stale | Show relevant last date/time and freshness meaning |
| Estimated/unverified | Label the estimate and limitation near the value |
| Permission denied | Explain unavailable capability and user-initiated Settings action |
| Sync error | Show observed state and retry affordance. Attribute strap refusal only when known. |
| Offline | Keep local data and controls available; mention only when requested feature needs network |
| Calibration | Reuse existing calibration state and next step; do not fabricate scores |

## Accessibility

- Verify contrast in both themes for text, graph marks and focus indicators.
- Provide semantic names, roles, values and selected/disabled states.
- Expose ring/chart values and a text alternative to chart shape/color.
- Use 48 dp targets, logical focus order and predictable back behavior.
- Respect font scaling, display size and reduced motion.
- Do not communicate health state through color alone.
- Group rapidly changing live values sensibly; do not announce each heart-rate sample.
- Include units, source and freshness in accessible descriptions when they affect interpretation.

## Unresolved design decisions

1. Final brand mark.
2. Exact destination groups under Settings/More and placement of Coach/Insights on Today.
3. Which metrics have sufficient source documentation for full method and directionality explanations.
4. Whether recommendation dismissal and goal completion history persist.
5. Small-screen, tablet and landscape breakpoints and chart interactions.
6. Final contrast values after on-device review in both themes and high-contrast settings.

Feature 004 implements the approved shared Android palette, compact Today presentation and navigation defaults. See the [progress log](PROGRESS.md) for validation and integration status.
