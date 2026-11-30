# AGENTS.md — working on NOOP

NOOP is an offline-first Android companion for WHOOP 4.0 and WHOOP 5.0/MG. Experimental
Oura support stays behind `ExperimentalBrand`. Data and analytics live on the phone.
NOOP has no hosted server, account or telemetry. See the [scope](docs/SCOPE.md) and
[network inventory](docs/PRIVACY_SECURITY.md#11-network-paths-canonical-inventory).
Issue #1314 permits default-off one-way push to a user-configured endpoint. Keep it outside
strap sync and ship no receiver. Preserve clean-room interoperability and repository credits.

## Where code belongs

The Gradle project is in `android/`. The app module uses Kotlin, Compose and Room. Full uses
real data and Demo uses synthetic data. Under `android/app/src/main/java/com/noop/`, use:

| Package | Responsibility |
|---|---|
| `protocol`, `oura` | BLE framing, CRCs, command builders and decoding without Android Bluetooth APIs |
| `ble` | Connection lifecycle, command gating, live data and history coordination |
| `data`, `ingest` | Room, stored data, migrations, backup and import |
| `analytics` | Pure scoring and physiological calculations |
| `ui`, `widget` | Compose and Glance. Use shared `Palette`, `Metrics` and typography tokens |

## Correctness and safety

- Read the [BLE safety contract](docs/CONTRIBUTING.md#the-ble-safety-contract) before touching
  Bluetooth. CRC-gate every inbound frame. Keep wire literals in protocol code. Destructive
  commands are out of scope. New non-trivial writes need an issue, proven reversibility, explicit
  confirmation and no automatic send.
- Audit the listeners of `didBond` before changing the handshake. The watchdog, never-bonded
  detector and refusal handling all rely on it. Count failed bonds only when a bond was attempted.
- A diagnostic must name only the observed operation and status domain. Keep evidence of rare
  state changes available without Test Centre. Resolve duplicate UI readouts through one source
  and one clock, with the relevant eligibility gate.
- Resolve registry models through `DeviceFamily.forRegistryModel`. Read data with the active
  registry strap ID. Use deterministic platform-neutral keys for exported data.
- Preserve the `.noopbak` canonical settings keys and types (Int, Double and String). Keep Room
  migrations additive and transactional where possible, and test each new version. Preserve
  column order and verify the generated schema against the committed test fixture.
- Validate new physiological estimates over multiple varying inputs or injected values. Keep
  unproven estimates as instrumentation or default-off Experimental features. Avoid using a
  candidate as a downstream scoring gate.

## Build and verification

Use JDK 17, Gradle 8.7 from the wrapper, SDK Platform 35 and Build-Tools 34.0.0. From `android/`
run `./gradlew assembleFullDebug testFullDebugUnitTest` or the Windows batch wrapper. After a
branch switch use `--no-build-cache --rerun-tasks` to discard stale Room/KSP outputs. Android CI
runs the debug build and JVM tests. Validate Bluetooth behavior on hardware when the BLE,
offload or live-HR path changes.

The Python tools suites run on every PR and main push because their tests read Android code and
docs. Keep CI triggers aligned with the files each gate reads. Treat an absent or incomplete check
roster as pending. The Kotlin doc-comment linter uses a per-file allowance, so a new detached
comment can report against a different existing line.

## Contributions

Read the [full guide](docs/CONTRIBUTING.md) and [build and signing instructions](docs/BUILD.md).
Keep generated outputs and local credentials out of Git. Use English for repository text and
each target language for app translations. Keep one concern per PR, use neutral `Refs #N`, and
leave issue closure to maintainers. Bump Android `versionName` and increment `versionCode` in
`android/app/build.gradle.kts` for releases. Credit relevant third-party authors and reporters
with GitHub handles. Gather them with `Tools/release-contributors.sh`.
