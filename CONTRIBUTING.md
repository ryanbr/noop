# Contributing to NOOP

See the [contributing guide](docs/CONTRIBUTING.md) for architecture, BLE safety and review
requirements. Discuss substantial changes and new strap commands in an issue first.

## Quick start

From the [Android project](android/), run `./gradlew assembleFullDebug testFullDebugUnitTest`
with JDK 17 and Android SDK Platform 35. On Windows, use `.\gradlew.bat`. The full
[build guide](docs/BUILD.md) covers signing and APK variants.

## Checks

- Android CI assembles the Full debug APK and runs JVM tests for changes under `android/`.
- Source Hygiene checks Kotlin doc comments and the protocol documentation.
- i18n Coverage checks new localization regressions on PRs and pushes to main.
- Tools Python CI checks the tooling and Android source contracts. The Windows leg covers capture tooling.

Use existing design tokens and test fixtures. Describe the change and how it was verified.
Provide real-hardware results for changes that touch Bluetooth behavior.

## Issues and license

Use the [support guide](SUPPORT.md) to report a problem and include a redacted strap log when relevant.
Repository contributions follow the [Code of Conduct](CODE_OF_CONDUCT.md) and the
[PolyForm Noncommercial License 1.0.0](LICENSE).
