# Proactive NOOP navigation

## Primary model

Use five persistent bottom-navigation destinations: **Today**, **Health**, **Workout**, **Trends** and **Goals**. The selected destination owns a top-level back stack so switching tabs preserves context. Back returns within that stack, then follows standard Android behavior. Detail pages and explanation sheets are nested destinations or modal surfaces, not extra tabs.

Goals is proposed, but a complete persistent goal feature is not verified in the existing application. Until implemented, this destination should show a clear empty-state preview and link to setup only when setup is real. Do not fabricate progress.

```mermaid
flowchart TD
    Tabs[Primary navigation] --> Today[Today]
    Tabs --> Health[Health]
    Tabs --> Workout[Workout]
    Tabs --> Trends[Trends]
    Tabs --> Goals[Goals]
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

## Destination hierarchy

| Primary destination | Initial screen hierarchy | Nested screens / actions |
|---|---|---|
| Today | Date/context; connection/sync; recovery, sleep, strain and selected vitals; recommendation when available; quick actions | Metric detail; explanation; Coach/Insights; connection/device details |
| Health | Health overview; vital groups; sleep/recovery context; provenance and freshness | Vital detail, period selection, metric explanation |
| Workout | Active-session entry; recent workouts; filter/history; summary totals | Sport selection, live workout, confirmed finish, session summary/detail, manual add/edit |
| Trends | Metric selector; time range; chart with gaps, units and sources; accessible summary | Metric detail/explanation; relevant health/workout detail |
| Goals | Active/paused goals; progress by period; create goal | Goal editor/detail/history; explanation for goal measure |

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
│ Today Health Workout Trends Goals   │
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
│ Today Health Workout Trends Goals   │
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
│ Today Health Workout Trends Goals   │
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
│ Today Health Workout Trends Goals   │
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

## Open navigation decisions

1. Should Goals be a visible primary tab before goal creation and persistence ship?
2. Should Coach remain primary, appear inside Today, or move to More? Existing Coach and Intelligence destinations remain reachable.
3. Which existing destinations belong in Health versus More, especially Sleep, Stress, Hydration and Vital Signs?
4. Does Workout open history with a prominent start action, or open sport selection first?
5. Which destination becomes the post-onboarding landing screen when no strap is paired?
6. How should the redesigned shell preserve current More-section expansion and per-tab back-stack preferences?
7. Which contextual or experimental destinations require explicit Settings paths versus contextual entry only?

## Implementation guardrails

- Map existing route IDs to new visual destinations where possible; avoid route churn and broken restored stacks.
- Keep all current destinations reachable, including diagnostics and experimental features with existing access restrictions.
- Do not make a tab switch start, stop, pair or synchronize a strap.
- Keep explanation sheets and details presentation-only; read existing repository projections.
- Test route reachability, back behavior, tab restoration, large text and offline/empty states before rollout.
