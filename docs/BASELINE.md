# Windows Android development baseline

The starting point was commit `2a1de760` on Windows 11 x64. The existing Full debug JUnit reports contained 6,752 tests across 791 classes, with 15 failures, 0 errors and 6 skips. The Demo debug build had already succeeded.

## Reproduce in PowerShell

Set `JAVA_HOME` to an installed **JDK 17**. The baseline uses Microsoft OpenJDK 17.0.21.1 and the repository's **Gradle 8.7** wrapper. The Android module compiles against SDK platform 35. This installation also has Build Tools 34.0.0. Set the SDK path in the gitignored `android/local.properties` (`sdk.dir=C:/path/to/Android/Sdk`) or via `ANDROID_HOME`.

```powershell
# From the repository root. Adjust the JDK path for the installation.
$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot'
Set-Location android
.\gradlew.bat --version
.\gradlew.bat assembleDemoDebug testFullDebugUnitTest --max-workers=1 `
    '-Pkotlin.compiler.execution.strategy=in-process' `
    '-Dorg.gradle.jvmargs=-Xmx4096m -Dfile.encoding=UTF-8' `
    --no-build-cache --rerun-tasks
```

The version output should identify both Gradle 8.7 and JVM 17. On this workstation a Kotlin daemon from an earlier JBR 21 session accepted compilation work even after Gradle started on JDK 17. Running Kotlin in the Gradle process makes the compiler JVM explicit. One worker bounds peak memory, and the 4 GiB heap gives the in-process compiler the allocation it normally gets in its own daemon. The last two flags force fresh task execution, including the branch-switch checks described in [AGENTS.md](../AGENTS.md). They can be omitted for incremental builds.

Machine-readable reports are under `android/app/build/test-results/testFullDebugUnitTest/`. The HTML summary is at `android/app/build/reports/tests/testFullDebugUnitTest/index.html`.

## Findings and changes

| Affected tests | Evidence from the original reports | Change |
|---|---|---|
| `StandardHrSensorFormatTest` (2) | The Android workout speed formatter used the JVM format locale. German produced `12,3` and `8,6` where the sensor readout contract specifies `12.3` and `8.6`. | Format speed with `Locale.ROOT`. The one-decimal test exercises a German format locale and restores it afterwards. This corrects an Android display discrepancy with the Swift reference. |
| `TodayExplainabilityTest` (4) | The day and carry state were correct. German abbreviated January as `Jan.`, while the expected English captions used `Jan`. | Supply the English locale for the literal copy assertions. The app still formats carried dates in the device locale. |
| `VitalReadingsTableTest` (1) | The rows were in the expected order, with German weekday and month labels. The test expected English and also read the current date. | Give the projection an explicit locale and reference day in the ordering test so the fixture dates always receive absolute labels. |
| `GlowRingFlatArcTest` (3) | Each failed before inspecting any drawing code. The source anchor contained LF while the checkout used CRLF. | Read the source as lines and join with LF before locating the composable. The three drawing assertions still inspect the same body. |
| `WhoopDatabaseUpgradeTest` (2) | Room generated a 64,717-byte LF v42 export. The checked-out fixture was 66,921 bytes, with CR at the first differing byte. Both test methods also reported a Windows sharing violation in teardown when deleting a ZIP still mounted by Robolectric. | Pin the committed Room JSON fixtures to LF with a path-specific Git attribute. Gradle builds the migration asset ZIP under `app/build`, where it outlives the test worker. The test still opens v41 through the production migration chain and compares the complete v42 export byte for byte. |
| `StrapLogArchiveTest` (3) | Clearing directory writability did not prevent child-file creation on this Windows host. The fixture therefore exercised disk writes during the simulated locked interval. | Place a regular file at the archive directory path, then replace it with a directory to let writes resume. The byte-budget, retry, restart and Swift-oracle assertions all exercise the real archive implementation. |

The host JVM defaults were `de-DE` and `Europe/Berlin`. The date failures showed differences in language and punctuation on the same calendar days. The suite can run with these defaults.

For an existing checkout, `git ls-files --eol -- "android/app/src/test/resources/roomSchemas/**/*.json"` shows the schema fixtures' working-tree line endings. If a fixture still shows `w/crlf` after applying the attribute, save it with LF before running the byte comparison. The corrected v42 fixture and Room export both have SHA-256 `05690f175340c9c31db1b3aad6e36f486d4cffba459cd675be0ea466cafd34ff`.

The local dependency-verification XML also contained a pasted shell command after `</configuration>`. The stray text was removed while preserving the existing trust entries. It was separate from the 15 JUnit failures.

The first fresh JDK 17 run passed all 15 original failures and exposed one more in `StrapLogArchiveTest.oracleOldestPrunedAndTheClippedRunSaysSoAsIOSRendersIt`. Its export still contained the first run's three lines. The test created consecutive archive instances in one JVM, so the first writer could keep its segment open when the next run attempted to delete it. A real process exit releases that handle. The archive now exposes `close()`, the pruning fixture calls it at each simulated exit, and teardown releases any remaining writers before deleting the temporary directory. The independent crash-durability test still reads the previous writer's lines before closing it.

## Verification

The six original skips cover optional external fixtures in five analytics agreement tests and the WHOOP 5 raw optical corpus test. Their existing JUnit assumptions allow a checkout without those datasets to run the rest of the suite.
