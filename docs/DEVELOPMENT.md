# Proactive NOOP development

## 1. Refine the requirements

Start with [product requirements](REQUIREMENTS.md), the [roadmap](ROADMAP.md), and the applicable
[feature specification](../specs/). The product requirements define intent and scope, the roadmap
orders dependencies, and the feature spec defines behavior and acceptance. [AGENTS.md](../AGENTS.md),
[scope](SCOPE.md), and [contributing guidance](CONTRIBUTING.md) supply the repository-wide contracts.
Check the current source and existing tests for the behavior and data the feature must preserve.

Use the spec's template for new work. Link applicable product FR/NFR IDs and assign stable IDs to
measurable acceptance criteria. Record which user states the feature covers, how behavior can be
observed, which dependencies must land first, and what is out of scope. Use the existing design,
architecture, metric and parity docs when those contracts apply. Resolve material contradictions
before implementing the affected behavior.

Ask for decisions when product scope or behavior changes materially, an architectural change is
significant, or an error blocks further progress after reasonable diagnosis. Include the impact,
available options and a recommendation. Resolve routine implementation choices locally and record
assumptions that affect acceptance.

## 2. Plan and implement one feature

1. Inspect the working tree and the branch. For new work, branch from the fork's current integration
   base (normally `main`) using `codex/<NNN>-<short-name>`. Keep the established branch for work
   already in flight, including `feature/001-design-foundation`. Preserve unrelated edits and use a
   separate checkout when switching would disturb them. Obtain explicit approval before committing
   or pushing.
2. Record the branch, status, spec, dependencies and next action in [PROGRESS.md](PROGRESS.md).
   Map each acceptance criterion to a focused automated check, a manual scenario, or review of a
   source or documentation contract. List the changed surfaces and nearby behavior to regress.
3. Implement in small slices through the app's normal entry points. Reuse existing owners of state
   and calculations, and apply the existing Compose design tokens. Keep the upstream BLE, migration,
   backup and cross-platform parity rules in force. Capture reasons for approved spec deviations
   where future readers will find them.

## 3. Run targeted Android checks

Use the checked-in Gradle wrapper and JDK 17. Set `JAVA_HOME` to an installed **JDK** 17 and set
Android Studio's **Gradle JDK** to that same installation. Pass `-JdkHome` when you need an explicit
override. The scripts use the selected path for the wrapper JVM and the Gradle daemon and restore
the caller's environment. Keep the same JDK path across normal invocations to reuse compatible
daemons. Install the SDK platform required by [the Android build file](../android/app/build.gradle.kts)
(currently API 35), compatible build tools and Platform-Tools. Follow [BUILD.md](BUILD.md) for SDK setup.

Run these commands from the repository root in Windows PowerShell 5.1 or later:

```powershell
# Focused JVM test during development
.\Tools\android\Test.ps1 -Tests 'com.noop.ui.DesignFoundationTokensTest'

# Demo APK for manual validation
.\Tools\android\Build.ps1 -Flavor Demo

# Required before merge
.\Tools\android\Test.ps1
.\Tools\android\Build.ps1 -Flavor Both
```

`Test.ps1` defaults to the Full debug JVM suite, supports repeated filters as a PowerShell array
(`-Tests 'com.noop.ui.FirstTest','com.noop.ui.SecondTest'`), and accepts `-Flavor Demo` for Demo-specific
checks. The build script defaults to Full debug. Run the tests and additional parity, migration,
source-hygiene or localization checks required by the affected code and spec.

Keep Gradle's normal daemon, incremental outputs, dependency cache and build cache. After switching
branches, use `-AfterBranchSwitch` on the first Gradle verification of the affected tasks to apply
the repository's `--no-build-cache --rerun-tasks` rule. Use the ordinary cached commands again for
same-branch iteration. Keep `GRADLE_USER_HOME` stable and leave `clean` for diagnosed stale-output
problems.

## 4. Validate on an emulator and capture evidence

Start a local AVD from Android Studio Device Manager and wait for Android to finish booting. Use the
Demo flavor and seeded data for UI verification. Set `ANDROID_HOME` to the SDK used by Gradle or pass
`-SdkHome` to the emulator scripts when ADB is outside the configured SDK and PATH. Leave only the
intended emulator online during connected Gradle tests.

```powershell
.\Tools\android\Test.ps1 -Flavor Demo -Connected -TestClass com.noop.ui.DesignStateMessageTest
.\Tools\android\Install.ps1 -Flavor Demo
# Open the app and navigate to the scenario before capturing.
.\Tools\android\Screenshot.ps1 -OutputPath android/captures/001/dark-today.png
```

The install and screenshot scripts accept `-Serial emulator-5554` when several local emulators are
online. Installation updates the debug APK in place, retaining emulator app data. Use a disposable
AVD for fresh-install scenarios. Use the documented physical-device process for required hardware
checks, with the separate app-identity and backup decision in FR-009 resolved before any real-device
installation alongside the original app.

Exercise the spec's manual scenarios. For UI work, cover both themes, larger text, accessible labels
and focus, and the relevant empty, stale, permission and error states. Inspect the screenshot itself.
Capture one image per useful visual state and record the screen, theme, emulator/API, font scale when
relevant, and artifact location. Use the ignored `android/captures/` directory for local evidence.
Share only approved, demo-data artifacts. Record physical strap results separately when BLE, live
sensors or hardware-dependent behavior changes.

## 5. Review and accept

Ask an independent reviewer who did not implement the feature to compare the actual diff with the
spec, acceptance criteria and repository rules. Provide the feature's base, the current diff,
commands and results, evidence, and known gaps. Ask the reviewer to check regressions, missing
coverage and scope drift. Resolve findings, rerun affected checks and have the reviewer verify
material follow-up edits. Record the reviewer, reviewed revision or working diff, and disposition
in the progress log. Leave independent review pending until it happens.

For each criterion, record a result of Pass, Fail, Pending, Blocked or N/A, with evidence or a reason.
Record the date, checkout or revision, environment, commands and outcomes. Only mark a feature
accepted when its criteria and required validation have passed, findings have been resolved, and
affected docs are current. Record outstanding hardware checks and any intentional pre-existing test
skips explicitly. Run the full JVM regression suite and assemble Full and Demo debug APKs before
merging. Apply the repository's CI roster and hardware validation rules where relevant.

Update the spec for agreed behavior changes, and update the impacted design, user or architecture
docs when their contracts change. Update [PROGRESS.md](PROGRESS.md) at the end of the session with
the latest implementation status, validation, remaining blockers and next action.
