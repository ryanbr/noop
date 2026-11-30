<p align="center">
  <img src="docs/assets/logo-v3.png" alt="NOOP" width="72">
</p>

<h1 align="center">NOOP for Android</h1>

NOOP is an offline companion for WHOOP 4.0 and WHOOP 5.0/MG straps. It reads data over
Bluetooth and computes recovery, strain, HRV and sleep on the phone. NOOP keeps its data in
local SQLite and works without a WHOOP account or a NOOP service.

<p align="center">
  <img src="docs/assets/shot-android-today.png" alt="Today on Android" width="218">
  &nbsp;&nbsp;
  <img src="docs/assets/shot-android-trend.png" alt="Metric trend on Android" width="218">
</p>

## Install

NOOP requires Android 8.0 or newer. Download an Android APK from this repository's
[releases](https://github.com/haitodo/noop/releases) when one is available, or
[build from source](docs/BUILD.md). Android may ask you to allow installation from the browser
or file manager that opens the APK.

The Full build supports actual straps and imports. The Demo build uses sample data so you
can explore the app without pairing. Make a [local backup](docs/DATA_MODEL.md#backup-and-restore)
before uninstalling or changing to a build with a different signing key.

## Devices

| Device | Support |
|---|---|
| WHOOP 4.0 | Live heart rate, historical sync, recovery, strain and sleep with sufficient data. |
| WHOOP 5.0 / MG | Live heart rate and historical records on supported layouts. Overnight coverage varies by firmware and available R-R, motion and optical data. |
| Oura Ring | Experimental Bluetooth support. Overnight data is available on tested firmware. Metrics depend on the data the ring returns. |

For WHOOP 5.0/MG, put the strap into Bluetooth pairing mode and select its model in the app's
device wizard. Release an active connection from another app or device first. Live heart
rate can be available before the encrypted connection used for history and commands. Use the
[Android guide](docs/ANDROID.md) and [protocol notes](docs/PROTOCOL.md) for setup and diagnostics.

## Features

- Live heart rate and training zones, historical strap sync, sleep analysis, strain and recovery.
- On-device dashboards, metric trends, workouts, journaling and strap alarms on supported hardware.
- WHOOP CSV and Apple Health file import, plus permission-based Android Health Connect integration.
- Local backups, diagnostics and exports through Android's file and share dialogs.

An automatic release check reads public GitHub release metadata and can be disabled in Settings.
The AI Coach needs explicit provider setup. Experimental self-hosted push is enabled separately
for a user-owned endpoint. See the [privacy and network inventory](docs/PRIVACY_SECURITY.md#11-network-paths-canonical-inventory).

## Project guides

- [Build and signing](docs/BUILD.md)
- [Android implementation](docs/ANDROID.md) and [architecture](docs/ARCHITECTURE.md)
- [Feature guide](docs/FEATURES.md) and [local data model](docs/DATA_MODEL.md)
- [Protocol reference](docs/PROTOCOL.md) and [raw data capture](docs/RAW_DATA_CAPTURE.md)
- [Contribution guide](CONTRIBUTING.md), [scope](docs/SCOPE.md) and [support](SUPPORT.md)

## Attribution and license

This Android fork builds on the [upstream NOOP project](https://github.com/ryanbr/noop) and
community interoperability work, including `johnmiddleton12/my-whoop` for WHOOP 4.0 and
`b-nnett/goose` for WHOOP 5.0/MG. See the full [attribution](ATTRIBUTION.md) and [notices](NOTICE).

NOOP is independent of WHOOP, Inc. Its measurements and scores are for personal information.
See the [disclaimer](DISCLAIMER.md) and [PolyForm Noncommercial License 1.0.0](LICENSE).
