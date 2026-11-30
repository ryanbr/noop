# Contributing to NOOP

NOOP is an offline-first Android companion. Read the [scope](SCOPE.md),
[privacy and security](PRIVACY_SECURITY.md) and [build guide](BUILD.md).
Discuss substantial changes and new strap commands in an issue first.

## Ground rules

Preserve the offline data path, local storage, consent boundaries and stable file formats.
Issue #1314 permits a default-off one-way export to a user-owned endpoint independent of
strap sync. The repo ships the client. Keep third-party credit and license notices.

Contributions must use clean-room interoperability. Use observed wire behavior, public
specifications and appropriately licensed code. A fact observed elsewhere, such as
a byte offset, may be re-derived with attribution and qualified as a candidate until
tested. Proprietary app implementation, firmware, assets and DRM circumvention are out
of scope.

## Where logic belongs

Put frame formats, checksum checks, payload builders and decoders in `protocol` or `oura`.
Keep Bluetooth APIs in `ble`. Use `data` for Room and backups, `ingest` for readers, and
`analytics` for deterministic scoring. Keep presentation in `ui` and `widget`.
The [architecture guide](ARCHITECTURE.md) maps those layers to their entry points.

Use Compose's shared `Palette`, `Metrics`, `NoopType` and components. Put translatable copy
in Android resources and use complete format strings and plurals. Keep meaning and
measurement state consistent across views.

## The BLE safety contract

### 1. Command authorization

Do not add firmware/DFU, ship mode, force trim, fuel-gauge reset or commands that can wipe,
brick or permanently alter the device. Start a new nontrivial write with an issue that
identifies the payload, explains how its effect reverses and records genuine on-device
evidence. Require user confirmation and keep the command out of automatic paths. Name
protocol commands through the curated sender enum or an existing scoped probe gate.

### 2. Frame integrity

Gate routing, side effects and storage on the full frame verdict. WHOOP 4.0 uses CRC8 for
the header and CRC32 for the payload. WHOOP 5/MG uses CRC16-Modbus and CRC32. Validate
minimum and declared lengths too. A payload checksum is useful diagnostic data but cannot
establish the full verdict on its own. Keep failures and unknown layouts attributable to
the actual parse decision. Persist eligible unknown historical bytes before allowing the
normal acknowledgement to advance the strap's trim.

### 3. Connection stability

Use the existing queue, bond gate, notification reassembly and attempt accounting.
Audit watchdog, reconnect pausing and refusal readers when changing `didBond`. Record a
refusal only when an attempted operation returned an attributable failure. Use the GATT
status namespace for GATT codes and Android Bluetooth status codes for immediate API results.
Leave rare state transitions diagnosable. Validate discovery, handshake, live HR, offload
and reconnect on a phone and compatible strap after changing those paths.

## Schema, scoring and tests

Add a versioned Room migration and test it against supported prior schemas. Match entity
column order and verify generated SQL against the Android schema fixture. Preserve the
`.noopbak` portable column rules and settings key types. Use stable device IDs and
platform-neutral hashes on persisted export boundaries.

For a new metric, identify the measurement source, units and missingness. Separate the
observed data from derived guesses. For physiological estimates, demonstrate that the
method follows multiple changing cases. Keep unverified work behind a default-off
experiment or as instrumentation, and keep it out of downstream scoring gates.

Run the relevant Gradle tasks before submitting. Keep protocol cases in
`android/app/src/test/resources`, where the Android test runner can load them. Keep
fixtures sanitized. The Kotlin linter's count-based baseline may report old locations
when a new edit detaches a comment. Check the doc block above the changed declaration.

See the [CI check list](../CONTRIBUTING.md#checks). Keep source-dependent Python suites
unfiltered so the change that introduces a regression triggers its own check.

## Commit and PR conventions

Open one concern per PR. Use English for repository text and the intended languages for
resource translations. Reference issues with `Refs #N` and leave closure to maintainers.
Describe tests and any unverified behavior. Keep generated files and signing credentials out of Git.
Version bumps update `versionName` and increment `versionCode` in the Android Gradle file.
Credit third-party authors and reporters with GitHub handles in release notes.
`Tools/release-contributors.sh` can enumerate candidates from a prior release tag.
