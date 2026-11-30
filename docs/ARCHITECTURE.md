# NOOP system architecture

The Android app connects over Bluetooth Low Energy, stores observations in Room/SQLite
and computes scores on the phone. The Gradle project lives in [android/](../android/).

```text
Strap → Bluetooth GATT → Framing and decoding → Collection → Room
Files / Health Connect → Import ────────────────────────────┘
Room → Repositories → Analytics and view state → Compose / widgets
```

## Data paths

| Layer | Android implementation |
|---|---|
| Connection | [WhoopBleClient](../android/app/src/main/java/com/noop/ble/WhoopBleClient.kt) coordinates GATT and device lifecycle. [WhoopConnectionService](../android/app/src/main/java/com/noop/ble/WhoopConnectionService.kt) keeps eligible collection running in the background. |
| Protocol | [protocol](../android/app/src/main/java/com/noop/protocol/) owns WHOOP framing, integrity checks, commands and decoded layouts. [oura](../android/app/src/main/java/com/noop/oura/) owns experimental ring framing and decoding. |
| Collection | [Backfiller](../android/app/src/main/java/com/noop/ble/Backfiller.kt) assembles decoded records for storage. History is acknowledged after the corresponding records are persisted. |
| Storage | [WhoopRepository](../android/app/src/main/java/com/noop/data/WhoopRepository.kt) provides device-scoped reads and writes. [WhoopDatabase](../android/app/src/main/java/com/noop/data/WhoopDatabase.kt) registers the Room schema and migrations. |
| Imports | [ingest](../android/app/src/main/java/com/noop/ingest/) handles selected files. Android Health Connect integration uses its own read and write permissions. |
| Analytics | [analytics](../android/app/src/main/java/com/noop/analytics/) owns HRV, recovery, strain, sleep and physiology calculations. |
| Presentation | [AppRoot](../android/app/src/main/java/com/noop/ui/AppRoot.kt) hosts Compose navigation. [AppViewModel](../android/app/src/main/java/com/noop/ui/AppViewModel.kt) coordinates screen data. [widget](../android/app/src/main/java/com/noop/widget/) publishes Glance snapshots. |

## Live and historical collection

The live path adapts current GATT heart-rate notifications for the UI and bankable
measurements. The historical path reassembles fragments and verifies complete frames before
extracting stored sensor records. It advances the offload cursor only when the corresponding
records are durable. Both paths associate rows with the active device registry identity.

Optional coaching, the update check and self-hosted push have their own execution paths.
See [privacy and security](PRIVACY_SECURITY.md#11-network-paths-canonical-inventory).

See the [Android guide](ANDROID.md), [data model](DATA_MODEL.md) and
[protocol implementation map](PROTOCOL_IMPLEMENTATION.md) for deeper details.
