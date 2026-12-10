# 002 — Navigation

## Objective

Reshape primary navigation around Today, Health, Workout and Trends, adding Goals only when its goal workflow is functional, while retaining every existing route.

## User stories

- As a user, I land on Today and can move among primary areas with predictable back behavior.
- As a user, I can still reach existing settings, diagnostics, device and experimental features.
- As a user, switching tabs preserves useful context.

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

android/app/src/main/java/com/noop/ui/AppRoot.kt; AppViewModel.kt; TodayScreen.kt; HealthScreen.kt; WorkoutsScreen.kt; TrendsScreen.kt; destination-specific existing screens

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

