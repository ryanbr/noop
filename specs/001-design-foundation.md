# 001 — Design foundation

## Objective

Establish a token-led Compose design foundation for the redesign while preserving NOOP’s current appearance preferences and metric semantics.

## User stories

- As a user, I can use a coherent dark or light presentation that respects my saved appearance choice.
- As a user relying on color, larger text or assistive technology, I can distinguish values and states without relying on color alone.

## Approved redesign reference

Follow the accepted [Electric Precision palette](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=5-2)
and [design system](../docs/DESIGN_SYSTEM.md#approved-visual-direction--2026-12-17).
Shared tokens define the dark and light palettes, compact cards, circular gauges and restrained
glow. Feature 004 is the first application of the approved presentation. Preserve saved
appearance and background/card/chart preferences and apply accessibility behavior through shared
components. Verify that color and decorative effects do not change metric meaning or control
availability.

## Functional requirements

- FR-01: Use Palette/PaletteTokens.kt and Metrics as the only source for colors, typography, spacing and semantic styles; extend existing tokens where gaps exist.
- FR-02: Retain Dark, Light and System modes, mint accent, chart style and existing background/card customization; a new first-launch default must not override saved preference.
- FR-03: Define reusable type roles, surface hierarchy, spacing, shape, focus and interaction states for cards, metric values, charts, sheets and navigation.
- FR-04: Support loading, empty, stale, estimated, partial, permission and error states with explicit labels; unavailable values are not zero.
- FR-05: Define semantics for metric rings and chart summaries, touch targets, focus order and reduced motion.

## Non-functional requirements

- NFR-01: No new dependencies or hardcoded per-screen colors, fonts or spacing.
- NFR-02: Support Android font scaling and screen sizes without clipping essential values.
- NFR-03: Keep visual effects decorative and avoid expensive effects in scrolling/live screens.
- NFR-04: Dark and light themes maintain readable contrast and semantic distinctions.

## Scope and out of scope

In scope: Android Compose tokens, shared components and usage guidance. Out of scope: analytics, sensor, database, BLE, brand/logo assets and changing existing user settings without migration.

## UI wireframe

```text
Theme: [Canvas] [Top bar]
       [Raised card: label · value/unit · source · info]
       [Inline stale/empty/error state]
       [Primary action] [secondary action]
```

## Existing reusable components

PaletteTokens.kt, Theme.kt/NoopType, Metrics, Components.kt (NoopCard, GlowRing, RecoveryRing, InsightCard), frostedCardSurface; existing chart and appearance settings. Verify exact token coverage against current source before implementation.

## Affected source files

android/app/src/main/java/com/noop/ui/PaletteTokens.kt; Theme.kt; Metrics.kt (verify path); Components.kt; SettingsScreen.kt (verify path); docs/DESIGN_SYSTEM.md

## Dependencies on other features

None. Navigation and screen specifications consume the foundation.

## Measurable acceptance criteria

- AC-01: All redesigned components obtain style values from design tokens.
- AC-02: Saved appearance, chart, card and background choices continue to render.
- AC-03: Dark and light variants exist for all new shared components.
- AC-04: Accessibility audit confirms labels/values, contrast, scalable text, focus order and at least 48 dp targets.

## Automated testing requirements

Compose/UI tests for theme preference mapping, semantic states, component semantics and scalable text; token-level tests where the project already has a suitable pattern. Do not add a test dependency.

## Manual validation requirements

Review key screens in Dark, Light and System modes; vary font/display size; inspect contrast, focus and live-update behavior on a device/emulator.

## Definition of Done

Tokens, shared component contracts and both theme variants are implemented, existing preferences are preserved, automated checks pass, and visual/accessibility review is recorded.

