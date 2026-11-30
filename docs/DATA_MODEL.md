# NOOP on-device data model

## Where the database lives

Room opens `noop_whoop.db` in Android's private app storage. The package ID defines the app
sandbox. Full, Demo, debug and staging variants use separate installations where their IDs
differ. Profile and other preferences live in local SharedPreferences. See [privacy and security](PRIVACY_SECURITY.md).

[WhoopDatabase.kt](../android/app/src/main/java/com/noop/data/WhoopDatabase.kt) declares the
database version and migrations. [Entities.kt](../android/app/src/main/java/com/noop/data/Entities.kt)
and [WhoopDao.kt](../android/app/src/main/java/com/noop/data/WhoopDao.kt) describe persisted
rows and queries. `WhoopRepository` is the app's main storage interface.

## Schema at a glance

| Area | Examples |
|---|---|
| Device registry | `device` identifies a registered strap and provides the logical ID for its data. |
| Decoded streams | `hrSample`, `rrInterval`, `event`, `battery`, `spo2Sample`, `skinTempSample`, `respSample`, `gravitySample`, `stepSample`, and `sleepStateSample`. |
| Raw signals | `v18AuxSample`, `ppgWaveformSample` and `ecgWaveformSample` preserve supported signal data. Raw history archives retain selected undecodable frames for later recovery. |
| Daily results | `dailyMetric`, `sleepSession`, `metricSeries` and `scoreInputProvenance`. |
| Imported and user-entered records | `appleDaily`, `appleStepHour`, `workout`, `journal` and other source-specific rows. |

Most sensor streams use Unix seconds for `ts`. Check each entity's units before adding a
consumer. Most time-series primary keys include `deviceId` and `ts`. R-R data also keys on
`rrMs` and `seq`, preserving multiple intervals at one timestamp. Read active-strap data
through the registry ID. Use the existing union and provenance resolvers where a surface
combines measurements from more than one device.

## Migration history

Add a new versioned migration for a schema change. The JVM suite compares KSP's generated
SQLite schema with `android/app/src/test/resources/schema_oracle.json`, including column
order, primary keys, affinities and indices. Preserve the committed historical Room schema
snapshots used by upgrade tests.

## Backup and restore

Android's system backup is disabled. Use NOOP's local backup screen to select a location for
a `.noopbak` archive and to restore it. Keep a copy before uninstalling. A restore can replace
the app's stored data. The backup settings whitelist preserves the existing portable keys
and JSON types, including older archives from the same project.
