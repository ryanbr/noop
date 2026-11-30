# Privacy and security

NOOP runs on Android and keeps strap collection, imports and scoring on the phone. It has no
NOOP account, telemetry endpoint or hosted backend. See the [scope](SCOPE.md) and [disclaimer](../DISCLAIMER.md).

## 1. Design principle: offline by default

Bluetooth collection and normal use work offline. Local file imports and backups use
Android's document picker. Sharing a file or opening a link hands it to the app you choose.
Health Connect reads and writes use Android's permission system.

### 1.1 Network paths (canonical inventory)

| Feature | When it runs | What it sends | Destination |
|---|---|---|---|
| AI Coach | After the user configures a provider and uses chat, model refresh or enabled briefs | Provider authentication as required, conversation text, and health context allowed by the user's settings | Chosen provider or configured custom endpoint |
| Update check | Manual tap or at most daily after setup, enabled by default | Public release metadata request with no health data or NOOP account identifier | GitHub Releases API |
| Self-hosted push | Separately enabled Experimental feature with a configured endpoint | Authenticated connection/capability requests and incremental health records on export | The HTTP(S) endpoint the user owns and configures |

### 1.1a The AI Coach (optional, provider setup required)

The Coach uses the provider and credentials the user supplies. Chat text is sent when a request
is made. Health summaries require the user to allow them, and extra signal summaries have a
separate setting. The provider's retention and privacy terms apply to the material it receives.

### 1.1c The update check

The app reads public release metadata and opens the release page on request. Disable
automatic checks in Settings → About. The existing checker reads the upstream
`ryanbr/noop` GitHub Releases API.

### 1.1d Self-hosted push (Experimental, Android, off by default)

The client has its own background job. It exports versioned data after a successful offload
or when manually requested, using the endpoint and bearer token supplied by the user. The
connection test asks the endpoint which known streams it accepts. Incoming responses do not
supply health data or change local settings. See the [push format](PUSH_PROTOCOL.md).

## 2. Data at rest

### 2.1 Where the data lives

Android private storage holds the Room database, app preferences and local archives. Android's
system backup is disabled for NOOP. Backup/export files selected through the system picker are
under the control of the selected document provider. See the [data model](DATA_MODEL.md).

### 2.2 Encryption

The database relies on Android's device encryption and app sandbox. Supported credentials use
Android Keystore-backed storage. Handle backups, route exports and diagnostic files as personal
data when you copy them out of the app.

### 2.3 Data minimization and pruning

Keep ordinary measurements needed for the user's charts and estimates. Apply bounded retention
to raw capture and diagnostic paths according to their settings. User-entered data, imported
measurements and archives are local until the user exports or explicitly shares them.

### 2.4 Diagnostics: the strap connection log

The app keeps a bounded strap log for discovery, connection, pairing, history and error events.
Routine diagnostics redact device identifiers. Review the text before sharing. Detailed raw
captures can carry sensor data and identifying records. Those captures have separate controls
and export paths.

### 2.5 Wrist alerts: the Android notification listener

Wrist alerts require Android notification-access permission. NOOP receives enough information to
match the posting app against the user's selections and trigger supported strap haptics. The
listener does not provide a separate remote destination. Disable the feature or revoke
notification access in Android Settings to stop it.

## 3. Input boundaries

The BLE layer checks both checksums and frame length before routing complete frames. CRC detects
wire corruption. An accepted frame still needs the expected family, record type and layout before
the pipeline derives values. See [protocol integrity](PROTOCOL_IMPLEMENTATION.md#frame-integrity-verdict).

File imports consume bounded input and validate records before storage. Apple Health exports are
read from user-selected XML or ZIP files. WHOOP CSV and raw capture imports similarly use local
files. Treat archive size, streaming and parsing limits as part of the import contract.

## 4. Reporting a security issue

Follow the [security policy](../SECURITY.md). Share the minimum information needed to explain the
issue and omit personal health data where possible.
