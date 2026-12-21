# 002 — Navigation

## Objective

Reshape primary navigation around Today, Health, Workout and Trends, adding Goals only when its goal workflow is functional, while retaining every existing route.

## User stories

- As a user, I land on Today and can move among primary areas with predictable back behavior.
- As a user, I can still reach existing settings, diagnostics, device and experimental features.
- As a user, switching tabs preserves useful context.

## Approved navigation presentation

Use the [approved five-tab reference](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-2) with the existing route roster,
state ownership and Goals eligibility. The default redesigned bottom bar is fixed, has
clearance for scrollable content, and uses labeled icons and a visible selected treatment.
Preserve existing saved navigation appearance options. Keep contextual detail destinations,
More/Settings, connection controls and active session navigation available.

## Functional requirements

- FR-01: Today is the default landing destination.
- FR-02: Provide primary destinations Today, Health, Workout and Trends; expose Goals as a primary tab only when create/view/progress goal flows work end to end.
- FR-03: Workout opens history and presents a prominent Start Workout action.
- FR-04: Health groups Sleep, Stress and Hydration entry points; Coach and Insights are reachable from Today.
- FR-05: Preserve route IDs where practical, deep/contextual links and More/Settings access to all existing destinations.
- FR-06: Define per-tab back stack behavior, selected state, process recreation and destination semantics; explanation sheets are modal details, not tabs.
- FR-07: Do not render inactive Goals as fabricated progress or a nonfunctional tab.

## Non-functional requirements

- NFR-01: Navigation changes must not restart, duplicate or alter an active BLE connection/workout.
- NFR-02: Back handling follows Android expectations; state restoration must not expose stale or incorrect selected routes.
- NFR-03: Keep all destinations accessible with keyboard and assistive technology.

## Scope and out of scope

In scope: route hierarchy, tab shell and route organization. Out of scope: removing functionality, altering device/sync behavior or implementing goal logic.

## UI wireframe

```text
[Today] [Health] [Workout] [Trends] [Goals when functional]
Today → Coach / Insights / More
Health → Sleep / Stress / Hydration / metric details
Workout → History → Start → Active → Summary
More → Devices / Data / Settings / Notifications / Diagnostics
```

## Existing reusable components

AppRoot.kt Destination and existing route handlers, AppViewModel state, current Today/Health/Trends/Workouts screens, current More/Settings routes.

## Affected source files

The Android UI changes center on `AppRoot.kt`, `TodayScreen.kt`, a passive Health
landing, and the existing Workout and Trends UI where needed. `AppViewModel.kt`
and `HealthScreen.kt` are behavioral references.

## Dependencies on other features

001 design foundation. 008 goal tracking gates Goals tab exposure.

## Measurable acceptance criteria

- AC-01: Cold start selects Today.
- AC-02: Workout destination opens history with a visible Start Workout action.
- AC-03: Every existing Destination remains reachable through a primary, nested, contextual or More route.
- AC-04: Goals is absent from primary navigation until its functional acceptance criteria pass.
- AC-05: Tab switching and system Back preserve the documented stacks across recreation.

## Automated testing requirements

Navigation tests for cold-start route, tab selection, back stack, state restoration, route reachability and conditional Goals visibility; assert existing route destinations are not orphaned.

## Manual validation requirements

Walk every existing route from the shell, deep/contextual entry points, active workout/connection flows, rotation/process recreation and Android Back.

## Definition of Done

The route map is implemented and audited against AppRoot destinations, all routes remain reachable, navigation tests pass and device flows show no lifecycle regression.


## 2026-12-10 Android implementation plan

This plan implements product requirements [FR-002 and FR-009](../docs/REQUIREMENTS.md) and
supports the entry points for FR-001, FR-004 and FR-005. It follows PD-01–PD-05 in the
[decision log](../docs/DECISIONS.md). The source baseline is `4a36d557` on
`feature/001-design-foundation`. [Feature 001 validation](../docs/PROGRESS.md#001-validation)
is still open. Recheck the accepted integration revision before branching for application work.

### Route inventory

The live source is [AppRoot.kt](../android/app/src/main/java/com/noop/ui/AppRoot.kt).
Its current bar shows Today, Trends, Sleep, Coach when enabled, and More. More is a
navigated page. Several comments describe older bar or sheet layouts. The table follows
the rendered bar, `drawerGroups`, graph registrations and screen callbacks.

| Destination and route ID | Current entry | Retained path in 002 |
|---|---|---|
| Today `today` | Start destination and tab | Default tab after terms/onboarding, including when unpaired |
| Health Monitor `health` | More → Body and a Today callback | More → Body → Health Monitor and Health tab → Health Monitor. Keep the existing screen and ID |
| Sleep `sleep` | Tab, Today dashboard/hosted cards, Coupled view | Health tab → Sleep. Keep Today and Coupled contextual pushes |
| Stress `stress` | More → Body, Today dashboard/hosted cards | Health tab → Stress. Keep More and Today entries |
| Hydration `hydration` | Today opt-in dashboard card | Health tab → Hydration when tracking is enabled. Otherwise show a path to the existing opt-in in Settings |
| Workouts `workouts` | More → Body, Today quick action labelled Start Workout | Workout tab → existing history and Start section. Retain the More row as a push and keep the Today quick action as an explicit switch to Workout |
| Trends `trends` | Tab, Updates key `trends` | Trends tab and existing Updates tab switch |
| Coach `coach` | Conditional tab and customizable Today launcher | Fixed Today action when Coach is enabled, plus the existing launcher. Preserve Settings re-enable path |
| CoachSettings `coach_settings` | Coach settings strip | Today → Coach → Coach settings, retaining Coach as the parent ViewModel owner |
| Insights `insights` | More → Insights, Today journal reminder and quick action, Sleep morning journal | Fixed Today Insights action to this screen. Keep all journal entries and the More row |
| InsightsHub `insights_hub` | More → Insights and Insights screen | Keep both entries |
| Intelligence `intelligence` | More → Insights | Same |
| Explore `explore` | More → Insights | Same |
| Compare `compare` | More → Insights | Same |
| CoupledView `coupled_view` | Optional Today Coupled card | Same gated card and its Sleep link |
| Live `live` | More → Body, Today quick action and active-workout indicator | Same, including indicator handoff to existing overlay |
| Intervals `intervals` | More → Body | Same |
| Breathe `breathe` | More → Body, Today quick action, Stress action | Same |
| VitalSigns `vital_signs` | More → Body | Keep the More entry. Metric details remain reachable through Health Monitor |
| VitalSignsDetail `vital_detail/{key}` | Today metric tiles and hosted cards, Health Monitor and Vital Signs | Keep each contextual push with the same metric key and caller as its Back target |
| LabBook `lab_book` | More → Body, Health Monitor | Same |
| Rhythm `rhythm` | More → Body | Same |
| AppleHealth `apple_health` | More → Data | Same. Preserve the existing Apple Health/Health Connect and permission flows |
| DataSources `data_sources` | More → Data, Devices file-import action | Same |
| FusedRecord `fused_record` | More → Data, Health Monitor | Same |
| BackupSync `backup_sync` | More → Data and Settings | Same |
| Devices `devices` | More → Data, Today battery ring, Live manage devices | Same |
| NoopLimitations `noop_limitations` | More → Data | Same |
| Automations `automations` | More → App | Same |
| SmartAlarm `smart_alarm` | More → App and Sleep Alarms action | Same |
| Notifications `notifications` | More → App | Same |
| PowerSaving `power_saving` | More → App | Same |
| Settings `settings` | More → App, Today profile and Health Monitor | Same, including direct Today profile access and appearance controls |
| StepsCalibration `steps_calibration` | Eligible Settings steps row and blank uncalibrated WHOOP 4.0 Today tile | Same gates and both return paths |
| SelfHostedPush `self_hosted_push` | Settings → Advanced | Same default-off configuration and disclosure. Opening the page does not enable export |
| TestCentre `test_centre` | More → App and Settings diagnostics | Same. Keep model-dependent tools and Experimental algorithms under their existing gates |
| GroundTruthCollector `ground_truth_collector` | Test Centre diagnostic tools | Same nested path |
| More `more` | Bottom-bar item | Fixed, labelled Today action outside the four tabs. Use Today tab reselect to reach the action from a Today detail |

Quick Actions and Updates are sheets. Retain the Quick Actions Updates row, unread badge
and the existing Live HR, Start Workout, Journal and Breathe actions. Updates handles
`trends`, What's New and dismissal/restore behavior. Keep the existing What's New dialog
and the separate Settings → About entry. These are in-app links. The audited NavHost has
no external deep-link registrations. Preserve existing Activity intents and launch gates.

Reachability risks include losing Coach when the optional dashboard card is hidden,
losing Sleep and More when their bar slots disappear, and confusing `insights` with
`insights_hub`. Preserve the two Insights routes and make the fixed actions independent
of dashboard-card selection. Leave Coach Settings nested so its parent owner exists.
Health lacks a Hydration link today. Preserve the tracking opt-in in both entry paths.
Settings Advanced, Test Centre's model-specific controls, Coupled view and steps
calibration keep their current restrictions. Keep the four existing More section keys,
defaults and CSV encoding.

### Smallest implementation

1. Keep the one Compose Scaffold, GlassBottomBar and NavHost on the pinned Navigation
   Compose 2.7.7. Replace both bar layouts' tab lists with one ordered definition and
   one selection callback. Preserve overlay/slot, auto-hide, scale, transparency and
   reduced-motion preferences. Expose one selected tab in accessibility semantics,
   with localized labels, focus and tokenized touch targets.
2. Add a small passive Health landing route, provisionally `health_home`. Link to
   Sleep, Stress, Hydration and the existing Health Monitor. Today’s legacy Health
   Monitor callback, if invoked, still opens the monitor. HealthScreen currently
   acquires/releases realtime HR in a DisposableEffect, which can start/stop strap
   streaming at zero/one consumers. Mounting it on a primary tab would move that
   behavior to ordinary tab selection. Keep the existing effect on the explicitly
   opened monitor. Defer the full overview to 005.
3. Add a fixed Today action row for Coach, Insights and More using accepted 001
   components. Keep the current profile button, quick actions and card callbacks.
   Keep the Coach preference and its existing feature effects. Move or relabel its
   Settings row within existing settings if needed so it describes feature availability.
   Preserve the existing launcher callback without adding Coach prompt delivery. At
   this revision AppRoot ignores its optional prompt argument.
4. Use WorkoutsScreen and WorkoutStartSection directly. The history, editing and
   detail views already exist. A bonded idle user already sees the primary Start
   action and sport sheet. During an active workout use the existing reopen controls.
   For an unbonded user, keep manual Add and show Start unavailable with a clear
   Devices path or explanation. Keep the Today quick action landing in Workouts
   without starting a session. Leave recording and parity work to 007.
5. Extract only a small navigation policy if needed for clarity or tests. Keep
   AppViewModel activity-scoped as in MainActivity and preserve its BLE, sync,
   realtime reference counting and ActiveWorkoutStore ownership. No new navigation
   library, dependency, repository, data migration or broad state rewrite is needed.
   Leave the existing grouping search proposal outside this feature.

### Back and restoration contract

- A fresh task opens Today after the current terms/onboarding gates. System recreation
  with usable saved state restores the selected tab and its active route. Tab switches
  save the outgoing branch and resume the target at its last destination, or its
  root on first visit. Only the four tab actions and explicit tab-switch shortcuts
  (Updates → Trends and Today Quick Actions → Workout) switch owners. A contextual
  push stays in its caller's tab, even if its route also serves as a primary root.
- Back dismisses a sheet/dialog first, including the sport picker or live workout
  overlay. Popping a route returns to its immediate caller, including More rows,
  Coach Settings, contextual Sleep and metric details. At a non-Today root, Back
  switches to the saved Today branch. At Today root, defer to system task behavior.
  Reselect the current tab to pop that branch to its root, with a no-op at the root.
  This makes More discoverable from any tab without a fifth slot.
- First prove the save/restore path with the pinned controller. Use a single live
  branch and save it under its primary root using inclusive save-state pop on tab
  changes, then navigate to the target root with single-top/restore-state. Keep the
  active owner in saved UI state so a More push of `workouts` cannot select Workout.
  Express each Back/reselect operation against the active branch's root boundary.
  The current shared-start `popUpTo(today)` helper alone does not establish that
  Today details restore independently. Verify switching both ways with Today details,
  returning from a non-Today root, duplicate route IDs through More, and recreation
  before finalizing the graph wiring. If the flat graph cannot isolate the saved
  branches, use stable tab graph boundaries under the same controller and library.
- Rotation and Android saved-task process recreation restore valid route arguments,
  the selected tab and suspended branches. Store small user selections that need to
  survive (existing Today date behavior, Trends range/week, Workout history range and
  filters) with existing saveable UI facilities. Plain `remember` on the latter
  screens currently loses context. Leave transient dialogs, draft edits and one-shot
  navigation requests closed or unconsumed on restore. If a restored route is legacy,
  invalid or now gated off, use the nearest valid parent or owning root, with Today
  as the final fallback. Test disabling Coach/Hydration in a suspended branch. More
  and Advanced expansion keep using their separate existing preferences.
- Rotation, Back and tab switching must never start/end/duplicate a workout or
  pair/disconnect/sync a strap. Reopen an existing workout via Today → active workout
  or Workout → Open. After process death the existing snapshot recovery owns the
  session and existing BLE startup owns reconnection. OS process death can interrupt
  the transport. Verify one recovered session and no navigation-triggered reconnect
  or extra commands. Preserve intentional realtime consumers such as Live,
  Health Monitor and the live workout view when their screens are opened.

### Acceptance and verification

All results below are pending implementation. Use JDK 17 and the checked-in
[`Tools/android`](../Tools/android/) scripts. Run with `-AfterBranchSwitch` on the first
affected Gradle verification after switching branches.

| Criterion | Targeted automated evidence | Seeded Demo and device evidence |
|---|---|---|
| AC-01 Today default | Shell test starts at Today with selected semantics in a fresh task. Test restored non-Today separately | Fresh Demo task after terms/onboarding, with seeded day/workout data and no physical strap. Verify Today and profile access offline |
| AC-02 Workout history and Start | Assert Workout primary route resolves to history. Cover idle bonded Start → existing sport picker using a controlled test fixture, and unbonded availability/manual Add. Cover active banner instead of another Start | Demo history and session details, unbonded hint and Add, and an empty-history fixture. Seeded registry data does not establish a bond. On Full with a paired strap, verify Start, cancel picker, start once, close/reopen, then finish once through existing controls |
| AC-03 Retained routes | Compare all enum entries against registered and reachable routes, with supplied arguments and enabled fixtures for gated routes. Assert More rows push rather than switch. Extend existing Steps and More contracts and replace the old Coach tab test with Today visibility coverage while retaining preference tests | Walk every inventory row plus Today hosted cards, Updates/What's New, journal from Today and Sleep, steps from both entry points, More collapse preferences and Settings Advanced. Test Coach off/on and card hidden, Hydration off/on, and supported Coupled, model-specific and diagnostic gates without initiating export or experimental actions |
| AC-04 Goals gated | Assert exactly Today, Health, Workout, Trends in order for both bar layouts and both Coach settings, with no Goals route/slot | Verify four tabs in seeded Demo in dark/light and after rotating, with no Goals placeholder |
| AC-05 Back and restoration | Assert tab-owner semantics on detail routes, More → Workout as a push, Back from modal/detail/root, reselect, independent Today and Health branches, keyed detail restoration, invalid/gated fallback and activity recreation. Retain active-workout persistence regression coverage | Open Today → Insights → Hub, switch to Health → Sleep → Alarms, move to Trends, then revisit the two branches. Check Back order and reselect. Change Trends range and Workout filters. Rotate, background and kill the process without clearing task state, then reopen the task from Recents. Separately launch a fresh task. On Full, repeat tab/Back/rotation with a connected strap and recording. Inspect one session, stable connection and expected realtime behavior using local observations |

Use a supported pinned-runner AVD for connected assertions. The installed API 37 images
failed during Feature 001 Espresso initialization. Reuse 001's compatible runtime or
record the same blocker if it remains. Inspect Demo dark/light, 180% font scale,
TalkBack selected state, focus order, keyboard activation, overlay and reserved bar
layouts. Save relevant captures under `android/captures/002/` with API, theme and font
scale noted. Before merge run the full Android JVM suite, build Full and Demo debug,
and record independent review against the spec and actual diff. Use the repository's
physical device and app-identity guidance before Full strap tests.
