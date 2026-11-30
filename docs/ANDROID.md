# NOOP Android implementation guide

The [Gradle project](../android/) contains the Full app and the sample-data Demo. See
[BUILD.md](BUILD.md) for toolchain, signing and APK paths. The app code is under
`android/app/src/main/java/com/noop`.

## The protocol module

The `protocol` package owns WHOOP framing, CRCs, integrity checks, device families and decoders.
The `oura` package owns the experimental ring protocol. See the
[protocol-to-code map](PROTOCOL_IMPLEMENTATION.md#protocol-contract-to-implementation-map) for
the active code and its test fixtures.

`Framing` selects the envelope by device family and checks declared length and both checksums
before treating a frame as valid. The generation-specific minima are 11 bytes for WHOOP 4.0
and 13 bytes for WHOOP 5/MG. Preserve the rejection reason for diagnostics. Use bounded
reassembly for fragmented transfers and validate complete input before altering state.

`CommandNumber` is the curated sender vocabulary. Diagnostic labels in `CommandNames` also
name commands that NOOP never sends. Confirm new writes against the [BLE safety
contract](CONTRIBUTING.md#the-ble-safety-contract) before adding them.

## Android BLE layer

`WhoopBleClient` coordinates discovery, characteristic subscriptions, queued GATT operations
and historical offload. Resolve the device family from the active registry entry. Serialize
operations and advance the queue from the matching callback. Characteristic and descriptor operations and
app-level handshake writes are scoped to the current connection.

WHOOP 4.0 and WHOOP 5/MG have different custom services and handshake requirements.
Standard heart rate (0x2A37) may be available before app-level bonding. Verify completion of
the expected handshake characteristic before publishing `didBond`. Historical chunks are
decoded and persisted before progress is acknowledged.

`WhoopConnectionService` handles eligible background collection as a foreground service.
Android 12 and newer use Nearby devices permissions. Earlier Android versions use location
permission for scanning. See the [BLE verification checklist](../android/README.md#verification-checklist).
For a connection issue, collect the in-app strap log together with the model, firmware and
steps to reproduce.

## Storage with Room

See the [data model](DATA_MODEL.md) for the database, natural keys and migrations. Use
`WhoopRepository` to read and write device-scoped data. The logical device ID comes from the
registry and can outlive changes to a Bluetooth address.

## Raw capture import (capture.json)

Data Sources can import a raw capture produced by the
[Linux capture workbench](../Tools/linux-capture/README.md). A capture is an array of objects.
Each object has a hex-encoded frame in `hex` and its notify-characteristic UUID in `char`.
Optional `ts_ms` and `hr` describe the capture. Historical records supply their own timestamps.
The UUID selects the WHOOP 4.0 or 5/MG decoder.

`CaptureImporter` streams and bounds the input, uses the historical decoder and writes via
the repository's deduplicating path. Rejected but recoverable frames may be archived for
later decoding. The app schedules a score recalculation for the imported time range.

Raw optical counts and raw temperature readings do not supply calibrated percentages or
degrees. Recovery and other baseline-derived metrics need enough valid nights.

## Analytics and Compose

The `analytics` package computes on-device scores from local inputs. Unit tests exercise
decoding, scoring and storage without a connected device. UI state is projected through the
ViewModel and rendered in Compose. Use the shared `Palette`, `Metrics`, `NoopType` and UI
components for new screens.

## Permissions and offline collection

Keep Bluetooth and Health Connect permission checks at their Android APIs. Health Connect
uses explicit read and write grants. Android's manifest and in-app Settings describe
notifications, background collection and optional features. See the
[network inventory](PRIVACY_SECURITY.md#11-network-paths-canonical-inventory) for data destinations.
