# Proactive NOOP navigation

## Primary model

The initial bottom bar contains **Today**, **Health**, **Workout** and **Trends**. The selected destination owns a top-level back stack so switching tabs preserves context. Back returns within that stack, then follows standard Android behavior. Detail pages are nested destinations and explanation sheets are modal surfaces.

Add **Goals** after [Feature 008](../specs/008-goal-tracking.md) meets its acceptance criteria. The Goals wireframe shows the resulting navigation layout. See PD-02 in the [decision log](DECISIONS.md).

```mermaid
flowchart TD
    Tabs[Primary navigation] --> Today[Today]
    Tabs --> Health[Health]
    Tabs --> Workout[Workout]
    Tabs --> Trends[Trends]
    Tabs -.->|After Feature 008 acceptance| Goals[Goals]
    Today --> Metric[Metric detail]
    Health --> Metric
    Trends --> Metric
    Metric --> Explain[Metric explanation sheet]
    Workout --> Active[Active workout]
    Workout --> History[Workout detail]
    Active --> Summary[Workout summary]
    Goals --> GoalDetail[Goal detail and progress]
    Today --> Coach[Coach and insights]
    Today --> More[Settings and More]
    More --> Devices[Devices and connection]
    More --> Data[Imports, sources and backup]
    More --> System[Alarms, notifications and automations]
    More --> Settings[Settings and appearance]
    More --> Diagnostics[Test Centre and diagnostics]
```

## Approved screen reference · 2026-12-17

The approved [five-tab shell and primary screens](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-2) apply the Electric Precision
style defined in [DESIGN_SYSTEM.md](DESIGN_SYSTEM.md). Keep the existing route ownership and
back-stack behavior. Provide a fixed, labeled bottom bar with content inset clearance, a selected
teal treatment and existing appearance preferences. The [Workout redesign](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-2)
adds a plan-to-logging flow within Workout while keeping Workout history, manual add, activity
recording, source filters and import accessible. Health remains passive, with direct entry to
the existing Sleep, Stress, Hydration and Health Monitor routes.

## Destination hierarchy

| Primary destination | Initial screen hierarchy | Nested screens / actions |
|---|---|---|
| Today | Date/context; connection/sync; recovery, sleep, strain and selected vitals; recommendation when available; quick actions | Metric detail; explanation; Coach/Insights; connection/device details |
| Health | Health overview with Sleep, Stress and Hydration entry points; vital groups; provenance and freshness | Existing feature details, period selection, metric explanation |
| Workout | Workout history with a prominent Start Workout action; recent workouts, filters and summary totals | Sport selection, live workout, confirmed finish, session summary/detail, manual add/edit |
| Trends | Metric selector; time range; chart with gaps, units and sources; accessible summary | Metric detail/explanation; relevant health/workout detail |
| Goals (after Feature 008) | Active/paused goals; progress by period; create goal | Goal editor/detail/history; explanation for goal measure |

## Settings and retained features

Provide a profile/settings action in Today and an always-reachable More/Settings destination. Organize current capabilities into searchable groups:

| Group | Existing functionality to preserve |
|---|---|
| Devices and live | Device registry/pairing, connection controls, Live HR, sensor setup, capability/limitations |
| Health and data | Apple Health/Health Connect, imports, source attribution, data sources, backup/restore, fused record |
| Sleep and routines | Sleep, breathing, alarms/smart alarm, wind-down reminders, hydration where available |
| Insights | Coach, intelligence, insights hub, explore/compare and lab book |
| App behavior | Appearance, chart style, units, notifications, power saving, language, privacy/export settings |
| Diagnostics | Test Centre, ground-truth collection and supported diagnostics, preserving access restrictions |

This is a grouping proposal, not a feature-removal list. Before implementation, audit the live Destination enum and contextual routes in android/app/src/main/java/com/noop/ui/AppRoot.kt. Preserve contextual links such as step calibration and advanced experimental settings.

## Primary-screen wireframes

### Today

```text
┌─────────────────────────────────────┐
│ Today · date                 Profile│
│ Strap connected · Synced at time    │
├─────────────────────────────────────┤
│ Recovery                 [info]     │
│             score                   │
│ State / baseline context            │
├─────────────────────────────────────┤
│ Sleep                Strain         │
│ value + unit          value + scale  │
├─────────────────────────────────────┤
│ Relevant vitals / trend             │
├─────────────────────────────────────┤
│ Today’s guidance                    │
│ Action · why · inputs · limitations │
├─────────────────────────────────────┤
│ Today   Health   Workout   Trends   │
└─────────────────────────────────────┘
```

Only display recommendations after rules and evidence are defined. Otherwise use an existing insight or omit the space.

### Health

```text
┌─────────────────────────────────────┐
│ Health                    [date/range]│
├─────────────────────────────────────┤
│ Recovery and sleep                  │
│ Metric card · value · source · info │
│ Metric card · value · state · info  │
├─────────────────────────────────────┤
│ Vitals                              │
│ HRV · RHR · respiration · SpO₂      │
│ Each item shows unit and provenance │
├─────────────────────────────────────┤
│ Temperature / steps / other values  │
│ Only values available for this user │
├─────────────────────────────────────┤
│ Today   Health   Workout   Trends   │
└─────────────────────────────────────┘
```

### Workout

```text
┌─────────────────────────────────────┐
│ Workout                       [Add] │
├─────────────────────────────────────┤
│ Start a workout                     │
│ Select activity · optional GPS      │
│              [Start]                │
├─────────────────────────────────────┤
│ Recent sessions                     │
│ Date · activity · duration · source │
│ Summary values only when available  │
├─────────────────────────────────────┤
│ History   Sport filter   Source     │
│ Session rows · edit/detail actions  │
├─────────────────────────────────────┤
│ Today   Health   Workout   Trends   │
└─────────────────────────────────────┘
```

### Active workout

```text
┌─────────────────────────────────────┐
│ Recording · selected activity       │
│                                     │
│ Elapsed time                        │
│ Heart rate · bpm · source/state     │
│ Zone only when configured/available │
│ Existing effort output · [info]     │
│ GPS/sensor row only when available  │
│                                     │
│              [Finish]               │
│        Pause only if verified       │
└─────────────────────────────────────┘
```

This does not assert pause/resume is available; confirm the parity audit before including it.

### Trends

```text
┌─────────────────────────────────────┐
│ Trends                  [metric ▼]  │
│ 7D     30D     90D     All           │
├─────────────────────────────────────┤
│ Metric name · unit · source · [info]│
│                                     │
│      chart with honest data gaps    │
│  dates / range / accessible summary │
├─────────────────────────────────────┤
│ Baseline or reference, if available │
│ Recent values and source context    │
├─────────────────────────────────────┤
│ Today   Health   Workout   Trends   │
└─────────────────────────────────────┘
```

### Goals

```text
┌─────────────────────────────────────┐
│ Goals                         [Add] │
├─────────────────────────────────────┤
│ Active                              │
│ Goal name · target · period · [info]│
│ Progress / missing-data state       │
├─────────────────────────────────────┤
│ Paused                              │
│ Goal rows                           │
├─────────────────────────────────────┤
│ No goals yet                        │
│ Choose a supported measure and set  │
│ your own target                     │
├─────────────────────────────────────┤
│ Today Health Workout Trends Goals   │
└─────────────────────────────────────┘
```

### Metric explanation sheet

```text
┌─────────────────────────────────────┐
│ Metric name                    Close│
│ Plain-language meaning             │
│                                     │
│ Value, unit and scale               │
│ Measured / imported / calculated /  │
│ estimated, using this record's source│
│                                     │
│ Method and time window, if verified │
│ Personal baseline, if available     │
│ Direction and interpretation, with  │
│ context and known limitations       │
└─────────────────────────────────────┘
```

Unknown methodology remains unknown in the sheet. Do not substitute assumed formulas or universal thresholds.

## Android rollout

The [Feature 002 implementation plan](../specs/002-navigation.md#2026-12-10-android-implementation-plan)
records the audited route inventory and first-release behavior. The proposed Health tab
starts on a passive landing screen and links to the existing Health Monitor for live vitals.
Today provides fixed Coach, Insights and More actions alongside the existing profile
button. The first release retains the existing expandable More groups. The destination
hierarchy and wireframes above also show surfaces for later features.

## Implementation guardrails

- Map existing route IDs to new visual destinations where possible; avoid route churn and broken restored stacks.
- Keep all current destinations reachable, including diagnostics and experimental features with existing access restrictions.
- Do not make a tab switch start, stop, pair or synchronize a strap.
- Keep explanation sheets and details presentation-only; read existing repository projections.
- Test route reachability, back behavior, tab restoration, large text and offline/empty states before rollout.
