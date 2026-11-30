# Building NOOP for Android

Install JDK 17 and Android SDK Platform 35, Build-Tools 34.0.0 and Platform-Tools. Gradle 8.7
comes from the wrapper in [android/](../android/). Open that directory in Android Studio or
set `ANDROID_HOME` to your SDK. An ignored `android/local.properties` with `sdk.dir=...` also works.

The app targets API 34 and runs on Android 8.0 (API 26) and newer.

## Debug and tests

Run from the repository root.

```sh
cd android
./gradlew assembleFullDebug testFullDebugUnitTest
./gradlew assembleDemoDebug
```

On Windows, use the same task names with the batch wrapper.

```powershell
Set-Location android
.\gradlew.bat assembleFullDebug testFullDebugUnitTest
.\gradlew.bat assembleDemoDebug
```

APK outputs are under `android/app/build/outputs/apk/`.

| Variant | Output | Application ID |
|---|---|---|
| Full debug | `full/debug/app-full-debug.apk` | `com.noop.whoop.debug` |
| Demo debug | `demo/debug/app-demo-debug.apk` | `com.noop.whoop.demo.debug` |
| Full staging release | `full/release/app-full-release.apk` | `com.noop.whoop.staging` |
| Full release | `full/release/app-full-release.apk` | `com.noop.whoop` |

Use `./gradlew installFullDebug` or Android Studio to install on a connected device. App variants
with different IDs have separate local databases. Android requires matching signatures to update
an existing installation.

## GitHub Actions

Open **Actions → Android CI → Run workflow** to build the Full debug APK and run the JVM tests.
The workflow also runs for Android changes in pull requests to `main` and pushes to `main`.
After a successful run, download `noop-full-debug` from **Artifacts** and extract
`app-full-debug.apk`.

## Release and staging builds

A standard release requires an ignored `android/keystore.properties` describing an existing signing
key. Keep the keystore and passwords local.

```properties
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Run `./gradlew assembleFullRelease` for the normal ID or `assembleDemoRelease` for a signed
sample-data build. For a local staging APK use `./gradlew assembleFullRelease -PstagingRelease`.
The staging build uses the repository's debug key when no release keystore is configured.
The release build configuration ships without code minification or resource shrinking.

The manual [testing workflow](../.github/workflows/fork-testing-build.yml) builds the Full debug
and staging APKs before replacing `testing-latest`. The manual
[release workflow](../.github/workflows/fork-release.yml) can bump `versionName` and `versionCode`
in Gradle, then publishes a versioned Full staging APK.

## Before shipping

The JVM tests cover Room, decoding, analytics and interaction contracts. For Bluetooth changes,
also check discovery, pairing, live data, historical offload and reconnection on an Android
phone with a real device. See the [verification checklist](../android/README.md#verification-checklist).
