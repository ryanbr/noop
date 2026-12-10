# Android architecture analysis

## Scope and evidence

This review covers the Android application under `android/`, its checked-in Gradle configuration, tests and GitHub Actions workflow. Implementation statements below are verified from the repository at the time of review. Recommendations are architectural judgments. Hardware behavior, runtime performance and the visual quality of every destination have not been independently evaluated on a paired strap.

The repository describes NOOP as an offline-by-default, on-device companion with no account, operated server, telemetry or cloud dependency. Keep that privacy boundary and the clean-room interoperability rules in [AGENTS.md](../AGENTS.md), [CONTRIBUTING.md](CONTRIBUTING.md) and [SCOPE.md](SCOPE.md) as product requirements during redesign.

## 1. Technology stack and dependencies

The Android target is a single application module, `:app`, implemented in Kotlin with Jetpack Compose and Material, AndroidX lifecycle and navigation, coroutines, Room/SQLite, Kotlin Symbol Processing (KSP), and Robolectric/JUnit for local unit tests. Bluetooth and operating system APIs come from the Android SDK. The main entry is the `com.noop` application and Compose UI. The Android Gradle Plugin is 8.5.2, Kotlin is 1.9.24, KSP is 1.9.24-1.0.20, and the wrapper pins Gradle 8.7. Source and target compatibility and Kotlin bytecode target are Java 17.

The app declares compile SDK 35, target SDK 34 and minimum SDK 26. Flavors are `full` and `demo`. Dependency versions are declared in the app module and dependency locks and verification metadata live under `android/app` and `android/gradle`. This analysis does not propose dependency upgrades.

**Recommendation:** retain Kotlin, Compose, Room and the pinned toolchain. Build the new experience on the existing design tokens and components before considering new UI libraries.

## 2. Application architecture and package structure

The Android implementation is an independent Kotlin implementation of the cross-platform Swift architecture. The major `com.noop` packages include:

| Package | Responsibility |
|---|---|
| `ui` | Compose shell, screens, presentation projections and reusable components |
| `data` | Room entities, DAOs, migrations, repository, device registry and backup |
| `ble` | WHOOP GATT connection, protocol exchange, live sensors and synchronization |
| `protocol` | Kotlin-side protocol decoding and event/stream handling |
| `collect`, `ingest` | Acquisition coordination and imports |
| `analytics` | Local health calculations and derived outputs |
| `widget` | Home-screen widget data and presentation |
| `oura`, `polar` | Experimental or secondary-device integrations and decoding |

This table summarizes source ownership, not a fully isolated module graph. The Android project has one application Gradle module, so package boundaries are conventions enforced by code and tests, rather than dependency boundaries enforced by separate Gradle modules.

```mermaid
flowchart LR
    Strap[WHOOP strap] --> BLE[ble acquisition]
    BLE --> Protocol[protocol decoding]
    Protocol --> Collect[collect coordination]
    Collect --> Repo[data repository]
    Imports[ingest and imports] --> Repo
    Repo <--> Room[Room and SQLite]
    Room --> Analytics[analytics]
    Analytics --> Repo
    Repo --> UI[Compose screens and state]
    UI --> Widget[widget projection]
    UI --> BLE
    Demo[demo flavor seeder] --> Repo
```

**Recommendation:** reuse the repository, database, protocol, collectors and analytics boundaries. Extend presentation projections for redesigned screens. If the redesign needs stronger compilation-time separation, consider a later, separately scoped Gradle module migration. It is not required to deliver a UI redesign.

## 3. Bluetooth communication and synchronization

The WHOOP path lives primarily in `com.noop.ble`. It owns scanning, GATT connection lifecycle, characteristic discovery, notifications, writes and strap-specific synchronization. Protocol decoding is represented separately under `com.noop.protocol`. Collection and repository code persist acquired values. The codebase also contains independent standard Bluetooth sensor paths and a heart-rate broadcaster. These capabilities are distinct from the WHOOP strap connection.

History synchronization is coordinated by explicit state and preconditions. For example, the Today refresh affordance requires a connected, bonded and idle state with history readiness. Repository guidance treats bond state and reconnect behavior as coupled lifecycle signals. BLE changes require real strap validation because JVM tests cannot prove device behavior.

**Recommendation:** preserve the existing BLE client and synchronization state machine. Keep screens dependent on explicit observable state and user actions. Redesign connection and sync feedback at the presentation boundary. Avoid initiating or retrying strap commands implicitly from new UI effects.

## 4. Database and data models

The local database is Room-backed SQLite. `WhoopDatabase` declares schema version 42 and an explicit production migration chain. Related models cover daily metrics, metric series, sleep, workouts, device registry and imported data. `WhoopRepository` combines Room reads and writes with source attribution, merge rules and derived data. Database changes are pinned with exported Room schema fixtures and tests that check both current schema parity and the production upgrade chain. The repository also has a backup format with a canonical settings whitelist.

**Recommendation:** reuse stored entities and repository APIs as the source for redesigned views. Add tables only where a product requirement requires new durable facts. Treat any schema change as a cross-platform migration with an additive migration, fixture and Room/GRDB parity review.

## 5. Health metric calculations

Health calculations live in `com.noop.analytics`, with implementations covering recovery, HRV, sleep staging and summaries, strain or training load, stress, workouts, trends and other derived views. They are local Kotlin implementations. Matching shared Swift code and oracle fixtures enforce cross-platform parity for selected calculations and stored values. The repository guidance requires analytical changes to maintain parity and be tested against representative or synthetic input cases.

**Recommendation:** reuse the existing calculation outputs and provenance in the redesign. Focus changes on how users explore the metrics, their history and explanations. Do not recalculate values inside Compose screens or duplicate scoring logic in new presentation models.

## 6. UI components and navigation

The UI is a Compose application with a shared shell in `AppRoot.kt`. A single Navigation Compose host defines destinations including Today, Live, Sleep, Workouts, Trends, Insights, Health, device management, settings and diagnostics. The app already contains reusable cards, charts, metric detail projections, palette and spacing tokens. The presentation layer also includes projections for date labels, reading rows, source attribution and score state.

**Recommendation:** redesign the shell, information hierarchy, navigation labels and screen composition around user tasks. Retain the current route destinations and data-backed screen capabilities where they still meet the product requirements. Reuse the design system and chart primitives, extending them only when the new visual language requires it. Keep navigation actions explicit and test their state restoration.

## 7. State management

The app uses a central application/view-model state surface passed to Compose destinations, lifecycle-aware collection of asynchronous state, Kotlin flows/coroutines, and local repositories. Some existing UI code uses a `mutate { }` recomposition-counter idiom. Screens also retain some local Compose state. These approaches mean state ownership is not uniformly expressed as isolated screen-level immutable state models.

**Recommendation:** use the existing ViewModel/repository sources when extending screens. For newly redesigned feature flows, define clear immutable screen state and event inputs at the view-model boundary. Migrate incrementally when touching a feature, rather than replacing application state management as a prerequisite for visual work.

## 8. Demo mode and synthetic data

The `demo` product flavor has a distinct application identity and enables demo configuration. `DemoSeeder` seeds deterministic synthetic history and device examples into the local data stack, including a comprehensive range of metrics for navigating screens without a strap. The `full` flavor is the real-data configuration. Synthetic examples are useful for UI development but are not physiological validation data.

**Recommendation:** retain the demo flavor and seeder as the main UI design and screenshot fixture. Extend seed data when redesigned screens need scenarios such as empty, sparse, imported, stale and multi-source histories. Keep synthetic data clearly identified and isolated from real user records.

## 9. Existing automated tests

The Android test source tree contains hundreds of Kotlin test classes across UI, analytics, BLE, data, ingest, protocol, widgets, Oura and supporting packages. Tests include pure logic contracts, repository and migration checks, schema export comparisons, source parity/oracle fixtures and Robolectric tests. The checked-in suite uses JUnit, Robolectric and AndroidX Room testing. It includes local-only agreement tests that report skipped when optional external datasets are absent.

**Recommendation:** keep existing assertions as migration guardrails while changing presentation. Add focused navigation, state projection and screenshot tests only for new user-facing contracts. Run the existing Full unit suite after UI changes. Validate BLE changes with real hardware in addition to JVM coverage.

## 10. Build configuration and CI/CD

The Gradle wrapper pins 8.7. AGP, Kotlin and KSP versions are pinned in the root build file. The app has `full` and `demo` variants, release signing properties are local and git-ignored, and dependency locks and verification metadata constrain resolution.

The active Android GitHub Actions workflow runs on Ubuntu with Temurin JDK 17. It validates the Gradle wrapper, builds `assembleFullDebug`, then runs `testFullDebugUnitTest`. It also triggers for selected Swift decoder, schema and localization oracle fixtures that Android tests read. This CI does not build the Demo flavor and does not validate live BLE behavior.

**Recommendation:** preserve the existing CI workflow and Gradle wrapper. Use `assembleDemoDebug` locally or in a separate appropriately scoped job when a change depends on demo-only startup behavior.

## 11. Technical debt and architectural risks

**Verified:** the Android application ships as one Gradle module despite package-level separation. The shared UI shell passes broad application state through many destinations. Some Compose mutation-counter usage makes state ownership less apparent. WHOOP and secondary Bluetooth integrations have device-specific asynchronous behavior that cannot be validated by unit tests alone. Cross-platform analytics and schema parity make unilateral data or calculation changes risky. The Demo flavor exercises seeded state, which differs from first-run real-data state.

**Architectural assessment:** a large visual redesign can accidentally couple layout to repository details, duplicate health logic in composables, or change empty/loading/permission states while focusing on the happy path. Broad navigation or state rewrites would also increase regression risk beyond what is necessary for a presentation-focused objective.

**Recommendation:** address these risks in the redesigned UI boundary and rollout plan. Define screen states for empty, loading, permission-denied, offline and stale data. Keep calculations and persistence behind their existing APIs. Migrate reusable visual patterns incrementally. Treat broader moduleization or application-wide state restructuring as separate future work with its own scope and tests.

## Summary and redesign recommendations

The project already has a mature local acquisition, persistence and analytics foundation, a broad set of Compose screens and a deterministic Demo flavor. Reuse those foundations. Put redesign effort into navigation, screen hierarchy, visualizations, onboarding and the clarity of metric provenance and sync status. Extend reusable Compose presentation components where needed, while keeping metric calculations, BLE command behavior, database contracts and dependency versions stable. Use the Demo flavor to exercise realistic UI scenarios, then verify Full flavor behavior and cross-platform data parity.

No application source, dependency versions or health calculations were modified for this analysis.
