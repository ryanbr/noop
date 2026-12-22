# Proactive NOOP feature progress

Updated 2026-12-22. The [roadmap](ROADMAP.md) defines delivery order and dependencies. The specs
set acceptance. Existing NOOP capabilities remain the baseline for each feature. This summary records
the Android final integration on `codex/final-integration` at `6faa1aa3`, with the verification
follow-ups in its working tree. Earlier feature records below retain their original chronology.

| Feature | Implementation | Validation | Blockers or dependencies | Next step |
|---|---|---|---|---|
| [001 Design foundation](../specs/001-design-foundation.md) | Accepted and integrated on `main` | Full JVM and debug builds, shared Compose checks, both themes, enlarged text and saved appearance relaunch passed. | None for the accepted scope. | Integrated. |
| [002 Navigation](../specs/002-navigation.md) | Accepted and integrated | Five primary tabs, More and secondary routes, connected tests, emulator walkthrough and physical Devices route passed. | None for the accepted scope. | Integrated. |
| [003 Metric explanations](../specs/003-metric-explanations.md) | Accepted within the agreed Android detail-screen scope and integrated | Full regression, both APKs, connected production and sheet checks, German walkthroughs, stale/calibration fixtures, localization and independent review passed. | TalkBack excluded by the wearer. | Integrated. |
| [004 Today dashboard](../specs/004-today-dashboard.md) | Accepted and integrated | Approved visual redesign, seeded and empty/calibrating Today, full Android regression and physical WHOOP connection, known battery, recent sync and Devices route verified. | None for the accepted scope. | Integrated. |
| [005 Health overview](../specs/005-health-overview.md) | Accepted and integrated | AC-01–AC-05, full regression, both APKs, connected production checks, both-theme/enlarged fixture walkthrough and prior physical smoke passed. | None for the accepted scope. | Integrated. |
| [006 Trends](../specs/006-trends.md) | Integrated; final acceptance partial | Approved visuals, full regression, both APKs, production and sparse/empty fixture checks, saved chart style and range passed. | AC-03 spoken TalkBack and genuine Close/Back accessibility focus restoration remain unverified. | Complete or explicitly revise the remaining AC-03 scope. |
| [007 Workout tracker](../specs/007-workout-tracker.md) | Accepted and integrated | Full regression, both APKs, connected workout checks, offline plan-to-log and history relaunch, both themes/enlarged text, prior physical WHOOP presentation and independent review passed. | None for the accepted scope. | Integrated. |
| [008 Goal tracking](../specs/008-goal-tracking.md) | Accepted and integrated | AC-01–AC-06, full regression, both APKs, connected Goals/navigation/notification/backup/restart checks and offline manual goal progress passed. | None for the accepted scope. | Integrated. |
| [009 Daily recommendations](../specs/009-daily-recommendations.md) | Accepted under updated scope and integrated | AC-01–AC-05, deterministic rules, controlled production profiles, offline cold restarts, live day rollover, local data changes, both themes, enlarged text and keyboard focus passed. Independent review passed. | TalkBack walkthrough waived by the product owner. Existing WHOOP imports require re-import to populate guidance. | Integrated. |
| [010 Intelligent notifications](../specs/010-intelligent-notifications.md) | Accepted and integrated on `main` in [PR #15](https://github.com/kravalli/proactive_noop/pull/15) at `ea43096b` | Both APKs, full JVM and connected tests, optional settings, permission denied/restored, local alarm and prior continuous offline Samsung reboot/Doze check passed. | None for the accepted scope. | Integrated. |
## Approved redesign direction · 2026-12-17

The product owner approved Data-Focused Modern with the balanced Electric Precision palette,
the updated at-a-glance Health screen and the revised strength-oriented Workout flow.
References: [palette](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=5-2),
[five destinations](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-2),
[Health revision](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-92) and
[Workout](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=8-2).
Updated design system, navigation, decision log and affected specs 001–009.
These are design approvals. Implementation and acceptance validation for the new visual
presentation remain pending.

Feature 004 Today is implemented and locally verified on the established
`codex/004-today-dashboard` checkout, refreshed to local integration `main` at
`e23d1749`. Feature 003 acceptance is on `codex/003-hrv-detail` at `50b97d45`
and has not yet been merged into this base. Keep that branch intact and coordinate the
dependency before final integration of Today. For Feature 004 AC-01–AC-08, record the
baseline route and control inventory, targeted tests and manual emulator evidence,
both themes and large text, independent review, full regression suite and both debug
builds before acceptance. Then proceed with Health, Workout, Trends and Goals individually.
No BLE, analytics or persistence behavior is authorized to change as part of the redesign.

## 003 Today, Health and Trends coverage on 2026-12-15

| Surface | Detail entry points exercised by the source audit |
|---|---|
| Today | The Charge breakdown and the existing shared vital details carry the header action. Sleep and Stress shortcuts retain their destinations. Weight opens a detail using the displayed value and identifying imported health data or the profile. |
| Health | Vital Signs and Health Monitor use the same vital details. The seven existing Sleep metric drill-ins and the Stress and Hydration detail screens carry the shared header action. The Sleep landing page and Health overviews have no info action. |
| Trends | The daily chart selector and Recovery history link to the shared vital details. Weekly rows open details for the selected week and its reading count. Training load has individual drill-ins for chronic load, acute load and balance. Explore opens a reading detail for known and unrecognized series. Unrecognized series explain which metadata is unavailable. |

The new labels use English and German resources. The Sleep consistency explanation
identifies that the detail chart uses sleep duration and the overview can use a
separate sleep-timing score. Calculations and source selection were preserved.
All 24 focused Full Debug JVM tests passed after regenerating the ignored Room
schema fixture. All 204 explanation resource keys and placeholders match across
English and German. The Full Debug APK assembled and was installed in place on
the USB Samsung. The original installation time was retained and populated
metric history was visible. German explanations opened for Stress, Energy from
the Trends chart, and Sleep Efficiency. The German Close button returned to
Stress detail. System Back returned to Energy detail and the Sleep Efficiency
detail sheet. A follow-up on the same device verified German explanations and
return to the owning detail for Hydration, the Today Charge breakdown, and all
three Training Load metrics. These checks cover button and system Back
dismissal. Accessibility focus and feature-wide coverage remain open.

The final German coverage pass added explanations for Today Weight, the three
weekly Trends rows, and unrecognized Explore series. The Full Debug APK
assembled and 24 focused JVM tests passed. All 210 explanation resource keys
and placeholders match in English and German. The same Samsung retained its
original installation after the update. German explanations opened and returned
to the detail for Weight, weekly Charge, Effort and Rest, and the unrecognized
Sleep mark series. The overview screens showed no info action in these flows.

### Acceptance recheck of `22bc3136`

Independent review by `acceptance_review` and USB verification on the Samsung
SM-S938B with German UI and Android API 37.

| Criterion | Result |
|---|---|
| AC-01 | Open. Workout details have no shared explanation action. Readiness and Daytime Stress have registry entries without production openers. Today ring labels can still open the legacy guide directly. |
| AC-02 | Open. Charge breakdown omits the provider and calibration already resolved by Today. Explore does not retain the selected reading's source or show the effective window in the explanation. A one-reading Sleep history is treated as missing. |
| AC-03 | Open. Review found no changes to analytics, stored values, or calculations. Skin temperature still needs to state the mode of the shown reading. Manual Effort scale, age estimate, sparse history, and candidate SpO₂ checks remain open. |
| AC-04 | Partial pass. API 34 verified keyboard focus return on Close and Back, 48 dp targets, and a German Stress walkthrough at 180% text. The wider theme and dismissal walkthrough remains open. TalkBack verification was removed from Feature 003 acceptance by the wearer. The earlier phone observation remains in ignored `android/captures/003/talkback-stress-close-return.png`. |

Both debug APKs and the Demo instrumentation APK assembled. Full Debug JVM
reported 6,815 tests, six skipped and zero failures or errors. On API 34,
`MetricExplanationSheetTest` passed the 48 dp size assertions and Compose
input-focus return on Close and Back. A seeded German Stress walkthrough at
180% text showed an unclipped info button and reached the last paragraph and
Close. Evidence is in ignored `android/captures/003/demo-stress-german-180-*.png`.
The localization audit passed its Android focus-locale checks. Its wider gate
reported allowance gaps in Italian, Polish, Russian and Chinese locale files,
which were untouched by this revision.

### Coverage and reading-context follow-up on 2026-12-16

| Criterion | Evidence |
|---|---|
| AC-01 | Workout duration has the shared detail-header action. Workout HR, zones, distance, energy, Effort and steps link to their metric details. The Today ring labels lead to metric details. German Workout Duration, Readiness and Daytime Stress opened and dismissed in seeded API 34 Demo. Daytime Stress has an explanation on days with no usable timeline. |
| AC-02 | Charge uses only a provider matching the displayed score and day, and passes its existing calibration and carry state. Vital and Explore chart scrubbing provides the selected reading. Explore keeps source and effective window where known. Sleep can explain a single available reading. |
| AC-03 | Skin temperature specifies absolute or deviation mode. Workout labels distinguish a saved session's source from derived chart data and leave undocumented attribution unavailable. The change is confined to presentation and tests. |
| AC-04 | The final API 34 run passed both connected tests. They verified chart selection, missing-bar handling, 48 dp targets and keyboard focus return after Close and Back. The test waits for the host window focus handoff. TalkBack is outside Feature 003 acceptance. The wider theme and dismissal walkthrough remains open. |

Independent review by `review_finish` checked the working diff and prompted
corrections to chart selection, device and day scoping, and workout attribution.
The German and English explanation XML files have 228 matching keys and format
placeholders. Full and Demo debug APKs and the Demo instrumentation APK
assembled. The final Full JVM run reported 6,816 tests, six skipped and zero
failures or errors. The complete seeded provenance and permission scenario
matrix remains open. The first wider localization audit reported gaps in the
Italian, Polish, Russian and Chinese locale files.

### Full acceptance follow-up on 2026-12-16

| Criterion | Added evidence and remaining work |
|---|---|
| AC-01 | Independent recheck found no material blocker in the new detail routes. The exhaustive production card and host inventory is still open, including the legacy Goals card placement. |
| AC-02 | API 34 connected fixtures passed in Light and Dark for candidate SpO₂ versus imported SpO₂, stale imported data, calibration and permission unavailable. The permission case simulates the state at the sheet boundary. A production permission-denial route and the remaining seeded source combinations still need end-to-end verification. |
| AC-03 | Existing Full JVM coverage includes source resolution, Steps density and estimates, and sleep debt. German explanations showed both 0–100 and 0–21 Effort scales in Demo. Explore limits the number of readings, so the explanation now distinguishes the reading limit from the dates actually covered. The sparse calendar-window widening requested by the spec needs an owner decision because the current chart does not implement that behavior. The age-estimate walkthrough also remains open. |
| AC-04 | All three connected tests passed on API 34 after clearing a System UI ANR dialog. They cover keyboard focus return, chart selection and semantic dismissal. German Stress passed on a narrow emulator at 180% text in Light and Dark. Daytime Stress returned to the same scroll position after closing its explanation and backing out of its detail. Captures are in ignored `android/captures/003/`. |

Both app APKs and the Demo instrumentation APK assembled. The four locale
files now include the existing workout import label and timestamp format. The
repository-wide i18n gate passed without raising locale allowances.
TalkBack remains outside acceptance. Feature 003 stays open until the remaining
production scenarios have evidence.

### Remaining acceptance implementation on 2026-12-17

The wearer requested the calendar-range correction and Goals detail relocation.
Explore now anchors a requested interval to the current local day, widens an
empty range to the smallest larger interval with historical readings, and
compares against the preceding equal-length calendar interval. Future readings
are excluded. The chart uses calendar positions and breaks segments across
missing days. The stored readings and their source IDs are preserved.

Goals now opens a workout-count reading detail from the card. The explanation
uses the saved goal week and tracking state. German goal resources cover the
detail title, count rule, source, statuses, and existing card labels. Vital
details report Health Connect access only for a relevant permission that is
selected, previously requested and confirmed denied by the system. The source
note is independent of saved values and other sources.

The independent review by `review_finish` checked these changes and identified
calendar axes, future-row filtering and exact fixture restoration, which were
addressed. German Goals resources match all 36 default keys, resource types,
plural quantities and placeholders. Full Debug assembled and its JVM suite
reported 6,822 cases, six skipped and zero failures or errors. The localization
gate passed. Demo Debug and its instrumentation APK also assembled.

| Criterion | Final acceptance evidence |
|---|---|
| AC-01 | Today, Health and Trends detail-route audit and prior device walkthroughs, plus the production Goals test and German card walkthrough. The Goals overview has no information action. The workout-count detail opens the German count rule and returns through Close and Back. Summary-only statistics without an existing standalone detail remain part of the future overview redesigns. |
| AC-02 | Production vital-detail tests confirmed the same-day active-energy winner changing from Health Connect to Apple Health, the row date, imported qualifier, and the estimated fitness-age reading. An actual denied Health Connect read grant was observed and its message was asserted in the production HRV explanation on API 34. Previous connected source/availability cases covered calibration, stale and missing readings and imported versus candidate SpO₂. |
| AC-03 | Sparse Explore production test confirmed two dated imported protein readings widen W to M with the 30-calendar-day interval and import source. Five JVM window tests cover sparse, empty, future and discontinuous data, including blank edges. The stored fitness-age estimate and both Effort scales were exercised. Independent review confirmed the changed presentation and no changes to metric formulas or persisted values. |
| AC-04 | All three shared connected checks passed for keyboard focus return, semantic dismissal, chart selection and Light/Dark source states. Earlier German Stress checks at narrow width and 180% text confirmed scroll and dismissal. German Goals was verified through the overview, detail, explanation, Close and Back at normal text scale. Captures: `android/captures/003/goals-overview-de.png`, `goals-detail-de.png` and `goals-explanation-de.png`. TalkBack was explicitly excluded. |

Eight connected acceptance cases passed across runs. The first combined run had
six passes and two failures. The source assertion was corrected to require the
sheet to add an additional matching source label, then passed on clean Demo.
The Goals test passed separately on clean Demo after a Room/Compose thread error
and duplicate cards left in the disposable test database. The user's phone and
imported data were not touched. The final implementation awaits commit and
integration approval.

## 003 HRV detail follow-up on 2026-12-14

Started `codex/003-hrv-detail` from `main` at `e23d1749`. The top-right
information action on HRV detail opens the existing shared sheet. It uses
the latest reading in the active detail range and the chart's trusted
personal baseline. The merged daily row cannot establish field-level
provenance, so the sheet reports that the source and method are unavailable.
The existing Today and Health overview routes still open the detail.

Independent reviewer `review_hrv_detail` found no source blocker in the
working diff. The acceptance recheck above records the subsequent accessibility results.

The wearer verified the HRV action on the Samsung. The follow-up extends
the same header action to all 13 routes handled by `VitalDetailScreen`.
Overview entry points continue to open the existing detail. The sheet uses
the latest visible reading or Steps bucket and only attributes a source
when the projection retains that evidence. Device verification of the
additional routes remains pending.
Eight focused JVM tests passed after regenerating the Room schema fixture,
and the Full debug APK assembled. The independent recheck confirmed the
VO₂ max per-minute unit and source-aware Steps and active energy estimates.

The Full Debug build was updated in place on the USB-connected Samsung
SM-S938B (API 37). Live UI checks confirmed that Today, Health and the Vital
Signs overview stayed free of new info actions. HRV, resting heart rate,
respiratory rate and skin temperature opened the correct sheet from the
top-right header. Both Close and system Back returned to the metric detail.
The installed app kept its original install time. Steps was not exercised
on the phone. The Full instrumentation APK could not build because its
runtime dependency lock lacked `kotlin-stdlib-common:1.9.24`.

The shared explanation sheet and info button accessibility labels have complete
German resources. All 196 keys and format placeholders matched the English
resources. Other locales use the English fallback for explanations. The Full
Debug APK assembled and was updated in place on the Samsung. The German HRV
info label, sheet title, description and Close action were visible on-device.

## 010 main integration on 2026-12-14

Fetched and verified `origin/main` at merge commit `ea43096b` ([PR #15](https://github.com/kravalli/proactive_noop/pull/15)).
The validated implementation commit `33428dff` is an ancestor of main.
The acceptance evidence below is for that implementation. The roadmap has no
Feature 011. The next unfinished dependency is Feature 003, starting with the
the HRV detail header action and the feature-wide acceptance checks.

## 010 acceptance verification on 2026-12-14

The integrated implementation was independently reviewed against the spec. Follow-up fixes
anchor an overnight phone alarm override to its wake deadline, capture whether Android
could deliver when Today accepts evidence, and bring warm notification taps above open
sheets. The reviewer rechecked the revised production diff and found no remaining blocker.
Goal crossing still uses canonical workout history. Its cost on a long workout history
with the category enabled has not been measured on a physical phone.

| Criterion | Evidence |
|---|---|
| AC-01 | API 34 Demo Settings and Android channel tests verified the independent toggles. Blocking Goal progress left Daily guidance available and suppressed a newly saved qualifying workout. |
| AC-02 | JVM tests cover delivery eligibility, quiet hours, freshness and durable claims. API 34 saved accepted guidance while permission was denied, then ran a fresh worker after grant with no alert. Both staged alerts survived reboot and stayed silent through the quiet boundary in forced Doze. They posted in the first run after normal emulator conditions returned. Force-stop and a fresh worker then verified no repeat. A repeat on a newly reset Demo install did not post during the offline wait. Later attempts on initialized Demo hit Android boot timeouts or the instrumentation process crashed before it could stage events. Combined offline reboot recovery remains unverified. |
| AC-03 | API 34 covered cold and warm taps to Goal details and Today`s guidance card, plus fallback for missing content. Both delivered alerts were private with immutable intents and generic public payloads. Secure System UI showed the app name with details hidden and hid the entries when lock-screen notifications were disabled. |
| AC-04 | The full JVM suite covered existing alarm and notification policies. On API 34 the existing smart alarm registered the expected Android alarm-clock deadline, and the wind-down path posted on its existing channel. Connection notification and foreground-service code were unchanged. |
| AC-05 | Both API 34 post-and-tap tests passed with airplane mode on and Wi-Fi off, on a fresh Demo install. Neither delivery worker requests network access. |
| AC-06 | JVM tests covered midnight, override weekdays, re-resolution with changed schedule and time zone, fallback and paused states. API 34 Settings verified Fixed hours and the effective follow-sleep, fallback and paused states. |

Full debug JVM verification ran 6,808 tests with zero failures and six existing skips.
Full and Demo debug APKs built. Seven focused API 34 Demo tests passed for Settings,
actual posts, destination taps, and Today state. The diff-scoped localization audit and
doc-comment lint passed. Two existing Goals instrumentation fixtures were aligned with the
current Demo seeder signature. The localization checks now honor existing Android strings
declared non-translatable. The repository parity check found stale authority at the exact
integration base and nine new Android-only declarations. The guarded authority migration
passed with independently reviewed dispositions for the Room and Android delivery adapters.
All 338 repository Python tests passed on Ubuntu after regeneration. The final physical rerun is recorded below.

The disposable API 34 Demo emulator recordings are under ignored `android/captures/010/`.
The lock-screen captures are `api34-lock-app-only.png` and
`api34-lock-notifications-off.png`. The Android channel capture is
`api34-goal-channel-blocked.png`.

### Physical device recovery on 2026-12-14

On a Samsung SM-S938B with isolated Demo data, both alerts were queued before reboot.
The phone briefly reconnected after reboot when the harness restored radios after
encountering an unsupported Samsung shell command. With airplane mode back on
and Wi-Fi off, both alerts stayed silent past the 12:58 quiet-hours boundary in forced
Doze, posted after Doze ended, and did not repeat after force-stop and a fresh worker.
The phone's original radio settings were restored. Continuous offline recovery still
needs one run early enough in the morning delivery window to allow reboot and first
unlock. Use the Samsung started-user state to verify unlock without restoring radios
between phases.

### Continuous offline Samsung rerun on 2026-12-14

A separately installed Demo package preserved the existing phone data. With the phone
temporarily set to UTC to enter the normal morning delivery window, both alerts were
queued offline. The Samsung rebooted from boot count 65 to 66, was unlocked offline,
and remained silent through the quiet-hours boundary in forced Doze. The harness
checked airplane mode and Wi-Fi throughout the observable phases. The pair did not
post within 75 seconds after leaving Doze. Goal progress was visible after restoring
normal settings. The run did not verify both alerts delivering offline, so publication
remains pending. The original radios, Europe/Berlin time zone and automatic setting
were restored. The temporary package suffix was removed from the build file.

### Samsung standby diagnosis and recovery change on 2026-12-14

The Samsung restored both new inexact notification alarms after reboot. Their requested
time matched the quiet-hours boundary. AlarmManager reported an app-standby policy
delay of about 365 days for the isolated Demo package in bucket 50 (Never), even after
the device returned to ACTIVE idle state. There was no network constraint on the
notification work. A retry assigned the disposable package to Active before reboot,
but the Samsung reset it to Never. A subsequent run flushed usage stats before reboot
and lost the USB connection before the first unlock could be verified.

Deferred notification work now also persists an inexact local AlarmManager wake-up.
The clock receiver rearms it after reboot. A non-exported receiver runs the existing
eligibility, quiet-hours and deduplication checks. WorkManager remains the fallback.
The wake-up respects Doze and Android standby limits. The focused JVM regression and
full Android JVM suite passed. Both normal debug APKs built. Independent source review
found no blocker in the revised implementation. The final physical rerun below resolved the remaining delivery and restart check.

### Final Samsung offline recovery pass on 2026-12-14

The revised isolated Demo build passed the continuous offline test on the Samsung
SM-S938B. The harness initialized the package in the Active standby bucket and
flushed that state before reboot. Boot count advanced from 70 to 71. First unlock
and the post-boot Active state were verified while airplane mode remained on and
Wi-Fi stayed off. Android entered deep Doze again immediately before the 12:37 UTC
quiet-hours boundary after a transient wake. Neither alert posted through the boundary
and the following ten seconds. Both alerts posted after idle release with no network
reconnection. The fixture verified both private payloads and immutable taps, then
force-stopped the Demo app and ran a fresh delivery worker without a repeated alert.

The two debug flavors built. The final Full debug JVM run completed 6,808 cases
with zero failures and six skips. The isolated package suffix was only used to
preserve existing phone data during the retest.

## 010 policy implementation on 2026-12-13

Created and attached the dedicated worktree from remote main at `e818708c`.
The slice covers the shared dated quiet-hours result, goal-crossing and daily-guidance
eligibility, and a delivery gate with durable identity inputs. Settings, workers,
platform posting, persistence and routes follow in later slices. Independent review
and end-to-end acceptance remain pending.

On Windows with JDK 17, the filtered Full debug JVM run passed 48 tests.
`Tools/android/Test.ps1 -AfterBranchSwitch` ran both guidance policy test classes,
`PhoneAlarmWeekdayTest`, `SmartAlarmDayOverrideTest` and `SleepWindowWatcherTest`.
Gradle produced JUnit XML results. Kotlin's optional build report was unavailable.

## 010 Settings and channels on 2026-12-13

The second slice introduced independent phone opt-ins and Android channels plus a
dated quiet-hours preview, saved Fixed hours fallback and paused states. The focused
Full debug run passed 12 JVM tests. One dark-theme Demo Compose test passed on API 34.
Captures are in ignored `android/captures/010/guidance-paused.png` and
`android/captures/010/guidance-fixed-fallback.png`. All 28 added keys matched across
nine Android resource sets. The repository-wide localization audit reported
existing Alpha import strings and Windows Apple catalog-path issues. Two existing
Goals instrumentation fixtures require a Demo seeder context argument, which the
focused runner supplied temporarily and restored afterward.

## 010 goal progress delivery on 2026-12-13

Explicit new manual and retained tracker saves can produce one alert per active
goal and goal-zone week when canonical saved Workout history crosses the target.
Edits, bulk imports and historical rows use their existing paths. A private journal
records the qualifying row and candidate while the Workout transaction is open.
The worker checks the committed row, active goal and minimum again before posting.
This avoids a Room migration or a cross-platform backup format change. A durable
goal identity and consumed-week marker are written before posting. A crash around
the platform call may miss the alert and cannot replay its claimed week.

WorkManager handles deferred delivery. The worker reevaluates active goals,
freshness, permission, channel state, local delivery time and the quiet-hours
resolver. Settings, app resume and the clock receiver can bring pending work
forward for reevaluation. Direct immutable taps focus the relevant goal on the
existing Goals tab. A removed goal falls back to the list. The private alert
contains generic progress copy and uses the same public title shown in Settings.

Full debug focused JVM verification passed 21 tests across the new goal
delivery suite, quiet-hours, notification Settings and existing GoalStore and
GoalProgress cases. It verified the durable claimed-week marker on disk,
stale or rolled-back workout evidence, pause/resume invalidation and tap intent
identity. All 31 notification resource keys matched across nine locale files.
The focused Demo test passed on the API 34 validation emulator. It exercised an
actual WorkManager post from a new saved workout, verified the immutable tap
and generic public payload, and opened the target goal through cold activity
launch and a warm notification tap. The runner temporarily supplied the missing
Demo seeder context in two pre-existing Goals test fixtures and restored both
files byte-for-byte. Independent review, reboot and delayed-delivery device
checks, daily guidance delivery, and feature-wide acceptance remain pending.

## 010 daily guidance delivery on 2026-12-14

Today and the worker share the same source and intact-session checks before running
Feature 009's deterministic rules. The evidence snapshot records when it was
accepted. Opt-in records the nights already present so importing the same night
does not retroactively alert. The daily worker reevaluates the latest snapshot,
the current local wake day, the 07:00–13:00 delivery window, Android permission,
channel status and quiet hours. An on-disk claim suppresses repeats by local day
and source/night identity. Package restart, clock and time-zone events, new
accepted evidence, and Settings changes can recheck deferred work.

A private notification uses the same generic public payload as Goal progress.
Its direct immutable tap opens the Daily guidance card at the top of Today and
shows the current evidence-unavailable state if the recommendation has gone away.
No new data source, network client or BLE activity is involved.

The Full debug focused JVM run passed 24 cases covering shared recommendation
evidence, date and night deduplication, quiet hours, permissions, tap identity and
goal-alert regressions. All nine Android locale files matched on 33 keys and
placeholders. One API 34 Demo instrumentation test passed. It verified an actual
private notification with a generic public payload, cold launch to the current
recommendation, and a warm tap from Health after the evidence was removed.
The run temporarily supplied the missing Demo seeder argument in two existing
Goals fixtures and restored both byte-for-byte. The focused run did not exercise
OS reboot or long background deferral. Independent review, the full regression
suite and feature-wide acceptance remain pending.

## 007 slice 1 on 2026-12-11

The working diff on `22cdbea7` keeps Workout history and the existing start,
recording, pause, end and discard handlers. Live presentation distinguishes
unavailable HR and external sensor readings, GPS off and insufficient fixes,
and unavailable effort versus a calculated zero. The active snapshot format
and score calculation are preserved. The GPS flag records whether capture
started and carries no permission-denial reason.

Independent reviewer `review007` checked the application working diff and
verified the correction for unavailable and restored zero effort. Source-hygiene
and diff checks passed. Both Android resource tasks passed with all nine catalogs.
The aggregate Windows localization audit passed its Android checks and reported
existing Apple extra-locale baseline path mismatches. Apple catalogs match the base.

- AC-01 and AC-02 passed for the retained tracker. All four `PrimaryNavigationTest` checks passed on
  NOOP_Validation_API_34. Inspected unbonded history with visible Start,
  Devices and Add, and opened and dismissed the manual Add dialog.
  Dark theme, default text scale, empty history. Capture
  `android/captures/007/api34-unbonded-history.png`. The wearer also confirmed bonded Start, existing history and manual Add.
- AC-03 and AC-04 passed for the retained tracker. The final Full workout-focused JVM run passed
  102 tests. The final Demo build compiled and launched. The incremental JVM
  run initially lacked the generated Room schema snapshot directory. The rerun
  supplied the checked-in Room fixture in the build output and skipped only the
  snapshot copy task. The run did not include schema-oracle verification.
  The wearer confirmed live availability states, end and discard confirmations,
  one saved Strength summary and no history entry for the discarded Walking session.
- AC-05 passed on a physical paired WHOOP, as reported by the wearer on
  2026-12-11. The tested Full debug APK was `12.1.0-debug` (558),
  application ID `com.noop.whoop.debug`, built from the slice 1 working diff on
  `22cdbea7`. The wearer reported that all supplied checks passed, including
  pause/resume, navigation and background return, HR loss and reconnection,
  and GPS waiting and route readouts. Strap model, phone and Android version
  were not supplied.
- AC-06 through AC-09 pending their respective later slices.
- On 2026-12-12, verified a representative German workout-history export privately and added a synthetic test fixture. The same-minute collisions are covered by the proposed import identity changes in [the import contract](WORKOUT_ALPHA_IMPORT.md).

## 007 import schema on 2026-12-12

The wearer approved the Alpha Progression import schema. The working diff adds
Room 42→43 and GRDB v49 with source metadata and an import key for same-minute
sessions. Native session upsert, carry-forward and muscle counts retain their
existing scope. The shared schema oracle and generated Room 43 fixture cover
the new shape. Independent reviewer `review007` checked the working diff on
`6278e590`.

Matching SQL ran against SQLite for legacy rows, duplicate starts,
registry re-keying, metadata cascades and foreign-key integrity. All 23 focused
Android JVM tests passed, including upgrade, schema oracle and registry tests.
Swift XCTest execution remains pending on a host with Swift. The Android import
uses a stable source owner and reserves deterministic session IDs across the
database. Strength-plan storage remains pending its separate approval.

## 007 Android import on 2026-12-12

Workout now opens an offline Alpha Progression import preview and a separate
Strength history. Preview and cancel leave the database intact. Confirmation
rechecks import identities and saves the reviewed sessions, source metadata
and sets in one Room transaction. The new UI is Android-specific. Apple keeps
the matching schema and its native strength history behavior.

Fifteen focused JVM tests passed on Windows with JDK 17. Coverage includes
strict record boundaries, recorded set values, fixture timezone and identity,
same-minute workouts, a read-only preview, concurrent confirmations, rollback,
reopening history and database upgrade. KSP regenerated the Room schema before
the final run. All nine Android locale catalogs have matching format arguments.
The Full debug APK assembled. Reviewer `review007` checked the working diff on
`6278e590` and verified the parser recovery and history error handling fixes.

A local parser-only dry run of the representative export verified the German
dialect and warnings for blocks with no usable sets. It made no database
writes. Repository tests use the synthetic fixture.

The API 34 emulator initially timed out during launch. Physical-phone
verification on 2026-12-12 used the separate Demo debug package
`com.noop.whoop.demo.debug` on Samsung SM-S938B with Android 17, German
locale and Europe/Berlin selected. The tested application diff is the
uncommitted Feature 007 work on base `6278e590`.

- AC-06 passed on Android with the synthetic fixture. Confirmation saved
  two distinct workouts at the same recorded minute with five sets. The
  Alpha Progression source, start time, duration, custom exercise, reps,
  decimal kilograms and signed loads were visible. Both workouts survived
  stopping and relaunching Demo.
- AC-07 passed on Android. Cancel left the history empty before the first
  save. Reopening the same CSV after restart showed zero workouts to add
  and two already imported. Import was disabled and the history still held
  exactly two fixture workouts. A second synthetic CSV showed unsupported
  column, invalid set and empty workout warnings. Cancelling preserved the
  saved history. Transaction rollback and concurrent confirmation were
  covered by the focused JVM tests.
- The paired Full app was left alone. Capture
  `android/captures/007/phone-alpha-repeat-preview.png` shows the
  duplicate-only preview in the phone's dark theme.

## 007 strength plans on 2026-12-13

The user approved plan storage. Fast-forwarded the Feature 007 checkout to
merged main at `daa2d041` and implemented local plans, ordered templates and
exercises, persisted drafts, and transactional completed-session writes.
Completed sets use actual reps and weight. Their history and draft snapshots
are independent of later plan edits and deletion. The strength plans and integration repair merged in PR #13 at `e818708c`.

Room and GRDB use the same plan migration SQL. SQLite checks passed for
ordering, membership uniqueness, cascade behavior and existing completed
history preservation. The two schema oracle fixtures match. The nine Android
resource catalogs match in keys and format arguments. Independent reviewer
`review007` checked the working diff and verified the registry, accessibility
and completed-history corrections.

Base `daa2d041` contained conflicting Room 42→43 declarations for Goals and
Alpha Progression and lost the Goals Room registration and Daily Guidance
resources during integration. The approved repair keeps the existing Alpha
42→43 migration and reconciles both historical v43 shapes before creating the
plans tables in v44. Goals tables use the original definitions. The missing
Daily Guidance resources match the original feature commit in all nine locales.
SQLite verification opened both legacy shapes and preserved their seeded goal
targets, intervals and imported history. Production Room upgrade tests cover
both variants. Thirty focused Android JVM tests passed on JDK 17, including
both migration paths, schema oracle, registry, Goals, Guidance and import
regressions. The final Room 44 export is checked into the test resources.
The Demo debug APK assembled. Swift XCTest execution remains pending on a
Swift-capable host.

- AC-08 passed on Samsung SM-S938B with Android 17 in German Demo debug
  `12.1.0-demo-debug` (558). Created two templates, entered rep and
  weight targets, reordered exercises and templates, reopened the app and
  checked the order, then renamed and deleted the synthetic plan.
- AC-09 passed on the same APK. A logged set of 7 reps at 17.5 kg survived
  restarting Demo while the draft retained its 20 kg target. Finishing
  saved exactly one session. A second draft with a logged set was
  discarded. The completed session and actual load survived plan
  deletion and another restart. Both existing synthetic Alpha Progression
  workouts also survived the APK upgrade.
- Physical verification used the separate Demo package. The completed
  synthetic session remains there. Capture
  `android/captures/007/phone-strength-completed.png` is local evidence.

## 007 post-merge verification on 2026-12-13

[PR #13](https://github.com/kravalli/proactive_noop/pull/13) merged into main at
`e818708c`. [The Swift packages workflow](https://github.com/kravalli/proactive_noop/actions/runs/49126152979)
was dispatched against that revision. GitHub blocked every job before runner
startup due to an account billing lock. The WhoopStore XCTest suite remains
unverified. Rerun the workflow after the account lock is cleared.

Both Android debug APKs assembled on JDK 17 at the merged revision.
`testFullDebugUnitTest` and `testDemoDebugUnitTest` each reported 6,787
tests, one failure and six skipped. Both failed
`GermanLocalizationTest.germanResourcesResolveForEveryLocalizedKey`
because the German catalog lacked `alpha_import_timestamp` and
`alpha_import_source`.

The local follow-up adds the German timestamp and source strings while
preserving timestamp argument order and the Alpha Progression name.
Both Android JVM suites passed on JDK 17. Full reported 6,787 tests,
with 6 skipped, and Demo reported 6,787 tests, with 6 skipped.
Both debug APKs assembled again. Feature 007 acceptance still requires
Swift verification.

## 001 validation

### Initial verification on API 37

The follow-up working diff resolves the mint foreground by comparing the accent fill luminance
against the crossover for black and white. Shared actions use a tokenized 48 dp minimum, readable
tertiary text, a visible focus border and wrapping labels. Existing partial-data notes use the new
state message. The connected-test lock entry pins the already used Kotlin standard-library version
for the Demo instrumentation runtime. No library was added.

An independent Codex reviewer (`review001`) inspected the working diff on base `e08bfedb` and
rechecked the fixes for light tertiary contrast, wrapped action labels and fixture preference
isolation. The remaining review finding was evidence for scaled layout and focus. The Compose
fixture now checks for visual overflow on a narrow layout. Device execution and focus validation
are required to close that criterion.

Local working tree on base `e08bfedb`. Coverage below reflects the checked-in spec and available
working-tree evidence. Independent review is pending.

| Criterion | Result | Evidence or next check |
|---|---|---|
| AC-01 Token use | Pass | Reviewed the shared button and state message against Palette, Metrics and NoopType. The focused token tests passed. |
| AC-02 Saved appearance and customization | Pending | Verified Dark, Light and System selections and Classic and Default chart selections through Demo Settings and read back the saved values. Complete the card and background rendering and relaunch checks. |
| AC-03 Shared components in both themes | Pending | Inspected seeded Demo Today in both themes. The shared state fixture still needs connected results. |
| AC-04 Accessibility | Blocked | Focused contrast tests passed. Connected semantics, 48 dp targets and wrapping assertions could not run because Espresso failed in setup. Existing Today tiles truncate some labels at 180%. Focus and live-update validation remain pending. |

On 2026-12-10, Windows/JDK 17, `Tools/android/Test.ps1 -Tests com.noop.ui.DesignFoundationTokensTest`
ran five tests. Four passed, including the appearance preference round-trip. The semantic foreground
contrast test measured 1.53:1 for `#F4F6F8` on `#69DDB8` against a 4.5:1 threshold.

`Tools/android/Build.ps1 -Flavor Both` assembled Full and Demo debug APKs successfully on JDK 17.
Gradle reported five tasks from cache and 50 up to date.

`Tools/android/Test.ps1 -Flavor Demo -Connected -TestClass com.noop.ui.DesignStateMessageTest`
selected the Pixel 10 Pro XL AVD (API 37). Gradle stopped before running tests because
`demoDebugAndroidTestRuntimeClasspath` resolved `kotlin-stdlib-common:1.9.24` outside its dependency
lock state.

The install and screenshot scripts passed a smoke check using an existing Demo debug APK on a
read-only Pixel 10 Pro XL AVD (API 37). The inspected Today screenshot is at
`android/captures/workflow-check/demo-smoke.png`. The current feature still needs both-theme,
preference and accessibility validation.

The final application diff passed six focused JVM tests on JDK 17 and Gradle 8.7. The KSP
schema export had to be regenerated explicitly before rerunning the focused test script.
The current Demo APK built and installed on the read-only Pixel 10 Pro XL AVD, API 37.
Inspected seeded Today captures in [dark](../android/captures/001/today-dark.png),
[light](../android/captures/001/today-light.png), and
[light at 180% font scale](../android/captures/001/today-light-180.png). The large-text capture
shows ellipsized labels in the existing Today metric tiles. These tiles were outside the
shared-component changes and the result does not establish a pass for the full accessibility audit.

The Demo instrumentation APK compiled and installed after adding the existing Kotlin standard
library to the Demo runtime lock and using DEX-compatible test method names. On API 37 all three
tests failed during Espresso initialization with `NoSuchMethodException: InputManager.getInstance`,
before their assertions. At the time only API 37 images were available.

### Follow-up verification on API 34

On 2026-12-10, the original revision `4a36d557` was verified on `origin/main`
at `6ccca050` after PR #2. The current working diff adds a pressed outline that
keeps enabled foreground and fill opaque, and a polite live region for discrete
state messages. Independent reviewer `review001` audited `e08bfedb..4a36d557`
and rechecked the three Android follow-up files. The review found destructive
action label contrast below 4.5:1 on press. The updated feedback resolved that
finding and retains a distinct pressed state when keyboard-focused with Reduce
Motion. The final source recheck reported no blocking findings.

| Criterion | Result | Evidence |
|---|---|---|
| AC-01 Token use | Pass | Reviewed shared actions and state messages against Palette, Metrics and NoopType. Token tests passed in the full JVM suite. |
| AC-02 Saved appearance and customization | Pass | Exercised Dark, Light, System and Classic/Default through Demo Settings across the two emulator runs. On API 34, saved Dark, Classic, 70% card opacity and day-cycle background off survived a force-stop and relaunch and rendered on seeded Today. System followed Android night mode in both directions. |
| AC-03 Shared components in both themes | Pass | Connected tests exercised the same state and action in both themes and every state type. Inspected seeded Dark and Light surfaces. |
| AC-04 Accessibility | Pass for Feature 001 shared components | API 34 tests verified labels, minimum 48 dp targets, 180% wrapping, keyboard Tab order, retained focus on state update, polite live-region semantics and opaque pressed fill. The test did not verify spoken TalkBack output. The large-text walkthrough reproduced clipped labels in the existing Today tiles. The light transparent-card scenario also exposed low-contrast legacy header text. Track those Today surfaces in 004. |

Windows, JDK 17 and Gradle 8.7. `Tools/android/Test.ps1` passed on the working
diff after regenerating the existing Room export with
`:app:kspFullDebugKotlin --rerun --no-build-cache`. The suite reported 6,757 cases,
including six existing fixture-dependent skips and zero failures or errors.
`Tools/android/Build.ps1 -Flavor Both` assembled both debug APKs.

Built `:app:assembleDemoDebugAndroidTest` and ran `DesignStateMessageTest` via
`adb -s emulator-5556 shell am instrument`. A separate AVD was already running,
so ADB targeted the disposable Pixel 6 API 34 validation AVD explicitly.
The three baseline tests and all five tests on the follow-up passed. No
dependency was added. Inspected seeded, offline Demo captures under
`android/captures/001/`, including `api34-dark-classic-card70-after.png` at 100%
and `api34-dark-card70-font180.png` at 180%. The System mode captures are
`api34-system-light.png` and `api34-system-dark.png` at 100%. No strap was used.

The shared foundation passed local verification. The reviewed follow-up was committed and pushed on
`codex/001-design-accessibility` at `f924b525`. PR #3 integrated the follow-up, and the user confirmed the Demo. The working
baseline for 002 is `d5ce778a` with `f924b525` in its ancestry. Feature 002 commits
and pushes require separate approval.

## 002 planning audit

On 2026-12-10, the working tree was clean before documentation edits.
`feature/001-design-foundation` and its local origin-tracking ref pointed at `4a36d557`.
At the initial audit, both local integration refs pointed at `e08bfedb`. A follow-up
fetch confirmed that `origin/main` advanced to `6ccca050` via PR #2 and contains
`4a36d557`. Local `main` was left in place. The follow-up accessibility changes were validated and integrated before 002 began.

The [002 plan](../specs/002-navigation.md#2026-12-10-android-implementation-plan) maps the
current graph, conditional entries and non-route surfaces to retained paths, and defines
Back, restoration and AC-01–AC-05 verification. The audit and test design can proceed
before 001 acceptance. The production shell and entry controls will use 001's accepted
tokens and shared actions. Review the accepted integration diff before implementing so
002 starts with the accepted foundation. The route audit changed only documentation.
The implementation and verification are recorded below.

## 002 implementation

On 2026-12-11, confirmed `f924b525` is an ancestor of `origin/main` at
`d5ce778a` and started `codex/002-navigation` in a separate checkout. The four
primary tabs share the existing NavHost. The Health landing opens the existing
monitor on demand. Today actions preserve Coach, Insights and More. Workout opens
the existing history and Start section. Existing recording and connection
owners remain activity-scoped.

### 002 verification on the working diff

| Criterion | Result | Evidence or remaining check |
|---|---|---|
| AC-01 Today is the default | Pass | Seeded Demo started on Today with Today selected. Terms and onboarding gates use the existing entry. |
| AC-02 Workout history and Start | Pass | Seeded Workout opened history. An empty Full fixture showed unavailable Start and manual Add. On the paired phone, Start opened the sport picker and the wearer completed and saved one session. |
| AC-03 Retained routes | Pass for navigation | Source audit matched all 39 enum entries to unique registrations. Walked all 26 grouped More destinations, Today contextual links, Settings calibration, Advanced export and Test Centre collector. Verified opt-in and consent entry points on API 34. |
| AC-04 Goals gated | Pass | The shared bar model and seeded Demo have exactly Today, Health, Workout and Trends. |
| AC-05 Back and restoration | Pass | Connected tests saved and restored independent branches and parameterized routes. In seeded Demo, switching Health → Trends → Health resumed Sleep. Back returned to Health and then to Today’s saved Insights route. Workout → Devices retained its tab through rotation and saved-task process death. Workout’s 30-day range survived a tab round trip. Back dismissed Add Workout. Workout search and Trends week survived restoration. A disabled restored Hydration route fell back to Health. The wearer confirmed the timer and WHOOP connection held through the physical navigation and lifecycle checks, and finishing produced one history entry. |

Windows and JDK 17. `Tools/android/Build.ps1 -Flavor Demo -AfterBranchSwitch`
completed. Demo and instrumentation APKs assembled, and all four
`PrimaryNavigationTest` cases passed on the disposable Pixel 6 API 34 AVD.
The focused Demo JVM run passed all 24 cases across the bottom bar, Coach
preference, More routes and preferences, Steps links and active-workout
persistence. A first cold launch during simultaneous builds and locale scans hit an Android
bind timeout. A clean relaunch opened the app and allowed the manual checks.

Inspected dark, 100% font-scale captures in the implementation checkout under
`android/captures/002/`: `api34-today.png`, `api34-health.png` and
`api34-workout-offline.png`. Verified the new string resources in all nine
Android language catalogs. The aggregate Windows localization audit also
reported existing Apple locale-baseline path mismatches. Apple resources are
identical to the integration base.

Independent reviewer `review001` inspected the working diff against
`d5ce778a`. Fixed the findings on Workout range initialization, the Trends
week clamp before history loads and selected tab contrast. Recheck found no
blocking source issues and identified the device verification still needed.

### Remaining 002 checks on 2026-12-11

- Full JVM regression passed on JDK 17. Gradle reported 6,752 cases, zero
  failures or errors, and the same six fixture-dependent skips recorded for 001.
  Both Full and Demo debug APKs assembled successfully.
- The Android-only localization comparison against `d5ce778a` found no new
  hardcoded copy, focus-locale gaps, or formatting errors.
- On the disposable API 34 emulator, all 26 grouped More destinations opened
  and returned with Back. Rhythm presented its existing consent gate.
  Settings → Steps estimate opened calibration. Settings → Advanced opened
  Self-hosted push with export off. Test Centre opened the 5/MG Raw Data
  Collector and Back returned to Test Centre. No capture or export ran.
- Back dismissed the Add Workout modal. Workout retained its 30-day range
  and a sport search across tab switches. The Today Start Workout shortcut
  opened history with a Devices child previously saved on the Workout branch.
  Today’s other quick actions opened the journal and Updates. Coach opened
  with its provider setup gate. An offline dummy key also allowed the
  nested Coach settings and Back path to be checked. The dummy key was removed.
  Seeded Steps and HRV opened their metric trends, and the opt-in Coupled
  card opened its contextual destination. The user confirmed the four-tab
  Demo on the Pixel.
- In a separate empty Full fixture on API 34, with Nearby Devices and
  notification permissions denied, Today still opened first. A blank Steps
  tile with a WHOOP 4.0 selected opened calibration. Workout showed empty
  history, unavailable Start, and manual Add. Back from Workout root returned
  to Today and Back from Today root returned to Android.
- On API 34, the reserved bar retained four readable labels, one selected
  state and 48 dp targets in Light at 180% font scale. Tab moved through
  Today, Health, Workout and Trends in order. Enter selected Trends. Coach
  was hidden when disabled. After saved-task process death, disabling the
  restored Hydration route returned to Health and Trends retained its prior
  week. Spoken TalkBack output was outside the headless check. Today’s legacy
  light-header contrast remains tracked in 004.
- Additional offline captures under `android/captures/002/` include
  `api34-light-reserved-font180.png`, `api34-self-hosted-push.png`,
  `api34-raw-data-collector.png`, `api34-updates.png`,
  `api34-coach-settings.png` and `api34-full-empty-workout.png` on API 34.

### Paired WHOOP acceptance on 2026-12-11

Installed the checked Full debug APK (`12.1.0-debug`, application ID
`com.noop.whoop.debug`) on a physical Samsung SM-S938B alongside the existing
NOOP Staging installation. The wearer confirmed these results:

- A bonded WHOOP enabled Start Workout. The existing sport picker opened,
  and Back dismissed it with the connection intact and no workout started.
- In one subsequent workout, the timer kept running and the WHOOP stayed
  connected while switching tabs, using Back, rotating, backgrounding and
  reopening the active workout from the navigation entry points.
- Finishing produced exactly one history entry.

This was a wearer-observed hardware walkthrough. No Bluetooth packet trace was
collected. The acceptance decision uses this hardware result together with the
JVM, build, connected and emulator evidence above.

## 009 implementation and verification

Feature branch `codex/009-daily-recommendations` uses the independently verified
integration head `c70b1adb`. The current Android Today region follows the health
summaries and precedes the retained Coach and Insights shortcuts. Existing WHOOP
records can qualify after a complete export is re-imported.

Independent reviewer `review009` inspected the working diff on `c70b1adb` and
rechecked the follow-ups. Changes addressed strict time and cycle identity,
malformed readings, private evidence erasure and restore, and a lock spanning
each evidence mutation. The final lock-order review reported no blocker.

On Windows and JDK 17, the focused evaluator and WHOOP CSV importer tests
passed. Regenerated the existing ignored Room schema export with
`:app:kspFullDebugKotlin --rerun --no-build-cache` after the regression task
reported a missing `roomSchemaOracle` directory. The final full JVM run reported
6,769 cases, six skipped and zero failures or errors. Full and Demo debug APKs
and the Demo instrumentation APK assembled.
Source comment and diff checks passed. The Android localization comparison
reported no new violations. The aggregate Windows audit also reported existing
Apple path and locale-baseline mismatches.

| Criterion | Result | Evidence or remaining check |
|---|---|---|
| AC-01 | Pass | Approved rules and evidence policy are in `specs/009-daily-recommendations.md` and PD-09. Exact join, date-only, duplicate, disagreement and nap cases passed in the full JVM run. |
| AC-02 | Pass | Pure fixtures verified stable output across repeated and permuted inputs, source scoping, sleep-first ranking, invalid data and opposing signals. |
| AC-03 | Pass | JVM cases suppressed missing, stale and conflicting evidence. API 34 connected tests displayed both evidence and limitation texts, exercised both detail callbacks, and checked insufficient and no-match rendering. |
| AC-04 | Pass | Read-only analytics integration, no shared schema, backup-format, dependency or score changes. The final JVM suite passed and both debug flavors assembled. |
| AC-05 | Blocked for standalone walkthrough | All four connected tests passed in airplane mode with Wi-Fi off, including snapshot round-trip and invalidation. The clean Demo launch wrote 31 synthetic nights offline. Persistent system and app ANRs blocked visual confirmation of seeded Demo and empty Full Today on retry. |

The API 34 Pixel 6 emulator test used an ephemeral Android profile and test-only
onboarding flags. Ran `DailyGuidanceCardTest` via ADB with airplane mode on and
Wi-Fi disabled. The connected run covered the dark sleep card, light activity
card, both detail callbacks, the insufficient/no-match states and persistence
invalidation. During the standalone retry, the inspected capture
`android/captures/009/api34-diagnostic-window.png` showed the system ANR dialog.
The seeded and empty Today screens, their cold-relaunch and rollover behavior,
and the standalone large-text and spoken TalkBack walkthrough remain pending.

On 2026-12-12, installed Full Debug (12.1.0-debug) in place on the Samsung SM-S938B. Android retained the original install timestamp and resumed the updated activity. Recommendation eligibility after re-import was outside this launch check.

On the Samsung, a missing snapshot initially hid the guidance region because the lifecycle observer cleared the insufficient result as soon as its empty branch returned. The observer now holds that result until cancellation. Rebuilt and updated Full Debug in place, then verified the German insufficient-data message on the current Heute screen above Coach and Einblicke.

## Updating this log

Update the feature row as work advances. Use `Planned`, `In progress`, `In review`, `Blocked` or
`Accepted` for implementation status. Add a validation section when implementation starts. For each
criterion, record Pass, Fail, Pending, Blocked or N/A, with a reason or link to evidence. Include
the date, branch and tested revision or working diff, commands and results, relevant emulator/API
or hardware, and independent review result. Record unresolved blockers and the next concrete
action in the feature row.

## 005 passive Android landing on 2026-12-11

Implemented the initial navigation slice on `codex/005-health-overview` from
`main` at `22cdbea7`. The Health landing uses the existing scrollable scaffold
and opens Vital Signs through its existing destination. Health Monitor,
Sleep, Stress and the Hydration opt-in were retained.

On Windows with JDK 17, the Demo debug APK and its instrumentation APK built.
All four `PrimaryNavigationTest` cases passed on the API 34 validation
emulator, including callbacks for both vital destinations and the existing
Hydration preference behavior. App and test APK installation targeted only
that emulator. This covers the passive slice's launcher checks for AC-01 and
AC-02. Full fixture and accessibility checks, AC-03
and AC-04 remain open for feature acceptance. The approved treatment is a
labeled text explanation action after Feature 003 integrates.

### Seeded Demo real-route walkthrough

On 2026-12-11, walked the installed Demo debug app on
`NOOP_Validation_API_34` (1080 × 2400 pixels, English). The seed had
historical sleep, stress and vital records and no current-day vital snapshot.

- **AC-01, passive launcher paths:** Sleep and Stress opened their existing
  screens. With Hydration off, Health linked to Settings. Turning on
  Hydration tracking there and pressing system Back exposed the Hydration
  launcher. It opened the existing empty daily log and Back returned to Health.
- **AC-02, retained routes and Back:** Sleep, Stress, Vital Signs and Health
  Monitor each returned to Health with system Back. Back from Health returned
  to Today. Vital Signs initially reported missing data for Today. Yesterday
  exposed the seeded readings. HRV opened its history, including a 76 ms
  reading dated 10 December with Whoop attribution. Back returned to Vital
  Signs and reset its date selection to Today. The existing screen stores the
  selected day in composition-local state. The Feature 005 diff leaves that
  detail behavior intact.
- **Appearance:** Visually inspected the Health landing in dark and light at
  100% and 180% Android font scale. With Hydration enabled, all five launchers
  and the bottom navigation labels remained readable and free of clipping or
  overlap on this display. At 180%, verified opening Health Monitor in light
  and Vital Signs in dark, and Back to Health in both. The dark 100% capture
  also records the Hydration-disabled Settings affordance.
- Captures under `android/captures/005/` include `health-dark-100.png`,
  `health-dark-100-hydration-enabled.png`, `health-light-100.png`,
  `health-light-180.png` and `health-dark-180.png`. Restored the emulator's
  original dark mode and 100% font scale. Hydration remains enabled in Demo.

Summary values, their labeled text explanations, AC-03 and the full AC-04
fixture matrix remain pending Feature 003 integration. This walkthrough made
no application changes.

### Passive slice regression gate

On 2026-12-11, `Tools/android/Test.ps1 -Flavor Full` passed on Windows
with JDK 17. Gradle reported 6,752 JVM cases, with six skipped and zero
failures or errors. `Tools/android/Build.ps1 -Flavor Both` assembled
Full and Demo debug APKs successfully.

### Feature 008 weekly workout goals (2026-12-11)

The isolated `codex/008-goal-tracking` checkout starts at `origin/main` revision `5a9af080`.
Features 001, 002, 003, 005 and 006 are integrated. The initial workflow uses the existing
Workout history, independent of Feature 007. The [approved goal contract](../specs/008-goal-tracking.md#approved-initial-contract)
records the source rules, weekly periods, target history, tracking intervals and Android backup behavior.

Room migration 42 → 43 adds the three goal tables. Its exported schema is pinned, and the paired
schema oracles record the Android-only tables. Goals are available through More for verification.
The primary navigation retained four tabs until AC-01–AC-04 passed. Goals now follows Trends in the primary bar.

Independent reviewer `/root/review` examined the working diff against `5a9af080`. Review findings
on live history refresh, its clock, the scrollable editor and the same-source overlap wording
were resolved and rechecked. The reviewer also verified the final five-tab roster and contextual More route.

| Criterion | Result | Evidence |
| --- | --- | --- |
| AC-01 | Pass | Seeded Demo Compose flow created, validated, edited, paused, resumed and deleted a goal. A separate forced process stop and fresh test launch reopened the saved target. |
| AC-02 | Pass | API 34 captures show the user-defined minimum, saved-workout unit and week in the goal’s time zone. The light-theme run verified the text grew at 1.5× and completed the same controls. The metric explanation identifies Workout history and the counting rule. |
| AC-03 | Pass | GoalProgressTest covered cross-source overlap, completed workout eligibility, partial and empty periods, met/missed outcomes, the exact Monday boundary and a Berlin daylight saving week. In offline seeded Demo a qualifying late Room write updated the open goal from no records to one. |
| AC-04 | Pass | The Room 42→43 upgrade retained a seeded source workout, and the fresh schema matched the Room export and the Android/Apple oracle. GoalBackupTest exported and restored the Android .noopbak via the production methods on API 34. It compared the restored targets and intervals and the unchanged source row count. The shared settings codec contract passed. |
| AC-05 | Pass | The four-tab shell and More route passed with the gate in force. After AC-01–AC-04 passed, the final Demo test selected Goals from the five-tab production bar and opened the goal screen at 1.5× text. BottomBarTabsTest pins the final order. |

Demo validation used API 34 on `emulator-5556` in airplane mode with Wi-Fi off, with the original
connectivity restored afterward. Visual evidence is in ignored `android/captures/008/` as
`008-dark-empty.png`, `008-dark-progress.png`, `008-light-large-progress.png`, `008-restarted.png`, and `008-primary-tab.png`.
The Linux localization check and detached-doc-comment check passed. The backup round trip runs on
Android because Robolectric’s file-descriptor interceptor cannot close the Android URI stream
on this JDK. The JVM persistence test covers transactions, DB reopen and goal deletion independently.

On the final working diff, Windows and JDK 17 ran the full `Tools/android/Test.ps1` suite with
6,765 cases, zero failures or errors, and six existing skips. `Tools/android/Build.ps1 -Flavor Both`
assembled Full and Demo debug APKs. The final seeded Demo run passed the two Goals UI cases,
four navigation cases and the Android backup round trip. Separate Demo instrumentation launches
verified persistence across a forced process stop. No physical strap behavior changed.

## Feature 004 baseline and verification plan (2026-12-17)

Base `e23d1749`, Android Today working diff. Baseline inventory from TodayScreen, AppRoot and TodayLayoutPrefs:

- Header: day picker and horizontal day navigation; profile/settings; quick actions; device battery to Devices; sync/status chip, permission-aware rescan, pull-to-sync; Arrange and layout editor; existing wordmark action.
- Scores: Charge breakdown, scoring guide for each score, Effort and Rest detail routes; carried Charge, pending Rest, calibration and source label; Effort scale and ring/vessel preference.
- Sections: live session start/resume, active workout, synthesis expansion/readiness, Key Metrics edit/detail/window and Steps calibration, workouts and workout detail, HR window/zoom, recovery vitals, Your Cards customization and metric routes, hydration, stress, sleep, Coupled, gated Coach, cycle tracking and journal, hosted cards, sources, daily guidance and update/status notices. Sections retain saved order, visibility and drag behavior.
- Navigation: Today cold start, contextual Coach/Insights/More, Health, Workout, Trends, Goals where eligible, existing bottom bar settings.
- Preserve source resolution, local data ownership, sync/BLE and calculation behavior on both platforms. Feature 003's accepted branch `50b97d45` must integrate before final acceptance.

| Criterion | Planned verification |
| --- | --- |
| AC-01 | TodayLaunchLandTest and Demo cold launch. |
| AC-02 | TodayExplainabilityTest, score and metric tests; inspect actual units, carried date and provenance. |
| AC-03 | TodayMetricTilesTest and sparse/calibration Demo; check missing readings. |
| AC-04 | PrimaryNavigationTest and walkthrough Coach/Insights/More. |
| AC-05 | Seeded Demo offline and historical/empty dates; full regression. |
| AC-06 | Compare API 34 populated dark capture with approved concept. |
| AC-07 | TodayLayoutPrefsTest, TodayGaugeStylePrefTest, TodayChargeTapCollapseTest, TodayWorkoutTapTest, StepsTileNavigationTest, effort-scale test and header/card walkthrough. |
| AC-08 | Demo dark/light, large font and partial/stale/calibration scenarios, guidance gate and chart gaps. |

Full JVM suite, both debug APKs and independent working-diff review are acceptance gates.

### Feature 004 implementation and validation log

Android presentation changes: fresh dashboard order places the Recovery Vitals section (seven-day
calendar-aligned HRV chart and dated/source-matched vital rows) after the daily scores. Existing
saved section order and visibility remain authoritative. The daily scores retain the current
calculation and gauge preference, Charge breakdown and detail routes. The approved visual theme
uses the shared palette and introduces a Today-only dark halo, with the flat shared default preserved.
The shared bottom navigation now defaults to fixed visibility while retaining the stored auto-hide,
overlay, scale and opacity choices. Header dates, scan and device actions, profile, quick actions and
Coach/Insights/More remain accessible. Existing guidance eligibility and health data owners are reused.

Independent reviewer `/root/review` reviewed the actual uncommitted diff against `e23d1749`.
Findings on hierarchy, date/source alignment and refresh, non-finite chart observations,
constant/single readings, explicit provider fallback, large type and score presentation were
addressed. Final review and visual validation are tracked below.

Feature 003 dependency: `50b97d45` and local `main` share base `e23d1749`. Its accepted
changes include the Today score label routes, Charge breakdown and metric explanation actions,
now overlapping the redesigned Today source. Integrate 003 first and reconcile its routing and
provenance changes with 004, including the shared Docs and AppRoot edits, then run its production
explanation tests alongside Today. The accepted 003 branch is preserved. Neither feature has
been committed or merged by this work.

Windows JDK 17 targeted tests: first attempt lacked the local Android SDK path. After setting
`ANDROID_HOME`, a test started during source authoring and failed on the new chart helper. A
subsequent Gradle run compiled application and tests but encountered an absent Room schema
snapshot; regenerated `:app:kspFullDebugKotlin` and `:app:syncRoomSchemaSnapshot` with
`--no-build-cache --rerun-tasks`. Targeted suite then passed 153 cases, zero failures or skips.
Full regression initially ran 6810 cases with two failures in the old flat-ring source guard and
six pre-existing skips. Revised that guard to verify the default flat arc and the explicit
Today-only halo requested by the approved design. Final verification is recorded below.
Source hygiene: `python Tools/doc_comment_lint.py` and `git diff --check` passed.

The first complete regression after the halo guard passed was 6,811 tests (six existing skips,
zero failures or errors), with both debug APKs assembled. The API 34 walkthrough then reproduced
a real normal-font gauge wrap and a pre-existing inappropriate live-HR claim on an offline
missing-data day. The revised layout uses an explicit Row for three equal scores at normal
font size and vertical layout at enlarged sizes, a compact header with explicit connection and
More actions, and the saved appearance preference remains effective with matte background and
reserved navigation slot as the new defaults. Unavailable-score copy uses the live wording
only when Today is selected and the current connection has an HR reading. Normal guidance is
placed before Coach/Insights after the primary summary, while focused notification guidance
remains at the top. Added `TodayDashboardLayoutTest` for the one-row regression. The final
source was reviewed and is being verified again on the final APKs.

Calibration fixture: emulator secondary ephemeral user, isolated Full debug app with no
measurements, test-only post-onboarding preferences and denied Bluetooth/notification permissions.
No actual user terms acceptance or existing user data was changed. That temporary emulator user
was removed automatically when switching to the owner. The first calibration capture revealed
the gauge wrapping issue and predates the final layout fix.

### Final Feature 004 verification (2026-12-17)

Windows JDK 17 final working diff: the focused JVM suite passed 157 cases with zero
failures, errors or skips. The full `Tools/android/Test.ps1` regression passed 6,811
cases with zero failures or errors and six existing skips. `Tools/android/Build.ps1
-Flavor Both` assembled Full and Demo debug APKs. The final API 34 connected run
(`PrimaryNavigationTest`, `DailyGuidanceCardTest`, `TodayDashboardLayoutTest`) passed
all nine cases on `NOOP_Validation_API_34`, `emulator-5554`, with airplane mode on
and Wi-Fi off. Independent reviewer `/root/review` checked the final actual diff
against `e23d1749`, including amended layout, calibration and light contrast, and
reported no outstanding material source findings. Source hygiene and diff checks passed.

| Criterion | Result | Evidence |
| --- | --- | --- |
| AC-01 | Pass | Today cold start on seeded Demo and existing launch/navigation checks. |
| AC-02 | Pass for Today summary; integration pending | Populated scores and vitals show their actual units, carried date and source. History uses a date-aligned seven-day series. Accepted 003 explanation-route integration remains pending. Legacy Effort detail still uses a percent label and HRV detail has a wrapped maximum label at 180%; reconcile these with the detail integration. |
| AC-03 | Pass | Sparse, stale, empty and calibration captures distinguish unavailable data from measured values. The empty calibration counter shows 0 of 4 nights. History tests cover non-finite readings, missing days and isolated observations. |
| AC-04 | Pass | Offline Compose navigation plus manual Today entry to Coach, Insights and More. |
| AC-05 | Pass | Offline seeded Demo, historical dates, sparse synthetic fixture and isolated empty Full app rendered without a network or attached strap. |
| AC-06 | Pass for local visual validation | Fresh populated dark/light captures show the compact three-score hierarchy, Recovery Vitals chart, guidance and approved theme. Normal-font row and enlarged-font stacking verified. Product design acceptance pending. |
| AC-07 | Pass for tested controls; integration pending | Existing control inventory reviewed; preference tests and persisted vessel, Classic color, unitless Effort scale, sky, opacity and overlay-nav fixture verified. Manual Charge/Rest/Effort/HRV, Coach/Insights/More, Devices, profile, Customize, quick actions and guidance Sleep entry checks. Active physical strap and conditionally eligible controls remain unexercised; Feature 003 route reconciliation remains pending. |
| AC-08 | Pass | Dark/light at normal and 180% text; populated, stale, sparse, missing interior HRV observation, isolated point and calibration fixtures. Fresh current-day Demo also showed eligible daily guidance and opened Sleep. |

Ignored visual evidence is under `android/captures/004/`:

- `004-fresh-demo-populated-dark-final.png`, `004-fresh-demo-populated-light-final.png`,
  `004-fresh-demo-guidance-dark-final.png`, `004-fresh-demo-guidance-light-final.png`.
- `004-populated-light-180-header-final.png`, `004-populated-light-180-chart-final.png`,
  `004-populated-dark-180-chart-final.png`.
- `004-stale-dark-100-final.png`, `004-sparse-dark-100-final.png`,
  `004-stale-light-100-fixture.png`, `004-gap-light-100-fixture.png`,
  `004-gap-dark-180-chart-fixture.png`, `004-gap-light-180-chart-fixture.png`.
- `004-calibration-dark-100-final.png`, `004-calibration-light-100-final.png`,
  `004-calibration-light-180-final.png`, `004-saved-preferences-variant-final.png`.
- Route evidence includes `004-charge-breakdown-verified.png`, `004-rest-detail-verified.png`,
  `004-effort-detail-verified.png`, `004-hrv-route-dark-180-final.png`,
  `004-coach-route-final.png`, `004-insights-route-final.png`, `004-more-route-final.png`,
  `004-devices-route-verified.png`, `004-profile-route-verified.png`,
  `004-customize-route-final.png`, `004-quick-actions-final.png` and
  `004-guidance-sleep-route-final.png`.

The partial-history fixture used only synthetic Demo rows in a separate ephemeral emulator
user. It removed three recent days and an interior HRV reading to exercise a genuine gap.
Gradle connected-test cleanup removed the validation Demo app; it was reinstalled with fresh
synthetic seed data. The temporary users were removed and emulator network, theme and font
settings restored. No physical strap was available. BLE, scoring, analytics, persistence and
Apple implementations have no feature-specific behavioral changes in this Android slice.

Status remains in review until the accepted Feature 003 dependency is integrated and its
explanation routes reconciled, and the product owner reviews Today. Keep the existing 003
branch intact. No commit, push or integration merge was performed.

Product owner visually approved the Today redesign. Combined verification is recorded below.


### Combined Feature 003/004 integration and verification

The accepted Feature 003 changes from `codex/003-hrv-detail` at `50b97d45` are
reconciled into the uncommitted Feature 004 working diff against local main
`e23d1749`. Today hero and vital detail routes use the integrated shared explanation
sheet. Effort details and explanations respect the selected scale. The HRV statistics
stack at enlarged text; the existing Charge breakdown and scoring guide remain reachable.

- Windows JDK 17: 203 focused JVM cases passed without failures or skips.
- Full regression: 6,825 cases, zero failures or errors, six existing skips.
- Full and Demo debug APKs assembled successfully.
- API 34 emulator, airplane mode on and Wi-Fi off: all 16 connected cases passed
  across PrimaryNavigationTest, DailyGuidanceCardTest, TodayDashboardLayoutTest,
  MetricExplanationSheetTest and MetricExplanationProductionTest.
- Independent reviewer `/root/review_integration` reviewed the actual combined
  working diff against `e23d1749` after callback resolution; no material findings.
- Source hygiene and git diff checks passed.

Manual combined Demo screenshots in ignored `android/captures/004/`:
`004-combined-dashboard-dark.png`, `004-combined-dashboard-light-final.png`,
`004-combined-effort-route.png`, `004-combined-effort-explanation.png`,
`004-combined-hrv-sheet-final.png`, and
`004-combined-hrv-statistics-large-verified.png`. Inspected the populated dark/light
dashboard, actual Effort /100 detail and matching explanation, HRV detail
definition at normal text, and non-clipped stacked minimum/average/maximum
at 180% text. Rest explanation also opened. The earlier stale, sparse, calibration,
customization and guidance evidence remains recorded above.

AC-02 and AC-07 explanation integration and local visual checks pass. AC-06
product visual approval is recorded. AC-07 physical active strap walkthrough
remains pending (ADB had only the API 34 emulator). Verify connected status and
battery, sync, active session controls and conditionally eligible live data on a
paired physical phone/strap before final acceptance; no hardware behavior changed.
The user requested the next Health screen in a separate chat. Preserve the combined
working diff and use it as the Health design baseline while the physical check
remains open. Do not mark Today fully accepted until that check is resolved.
No commits or pushes were made.

### Feature 005 Health overview — implementation in progress

Working tree: `codex/005-health-overview`, main `e23d1749` plus the uncommitted combined Today baseline. Initial focused Stress JVM verification passed (JDK 17, branch-switch tasks). Both devices were detected by ADB (API 34 emulator and SM-S938B). Independent review identified missing provenance, incomplete state handling and inadequate production-route test coverage. Follow-up implementation is in progress; full regression, APK builds, device validation and independent re-review must be verified before acceptance. No commit or push.

Validation follow-up: Android Studio sync succeeded after independently verifying the Gradle 8.7 source archive and 147 Maven source archives; strict checksums remain enabled. The Full JVM suite passed 6,825 tests with zero failures/errors and six existing skips. Full debug APK assembled and installed on the connected SM-S938B; Health overview opened with real stale/partial readings, strap-connected state, disabled hydration and the Sleep explanation sheet. Independent review identified AC03–AC05 gaps; the latest per-field source matching and large-text changes require a fresh verification run. Demo compilation and final connected acceptance are pending. No commit/push as of this entry.

### Feature 005 final verification · 2026-12-20–21

The approved Electric Precision Health overview is implemented on
`codex/005-health-overview`, atop the preserved combined 003/004 working baseline
from `e23d1749`. The Health tab is passive. Sleep and Rest share the existing
night selection and score logic; individual vital cards use the existing
reading projection and carry limit, and attribute the source only when the
field, day and value match a repository resolution. The stress headline uses
`StressModel` and its scored date; hydration uses the existing store and goal
with one timestamp. Disabled tracking opens Settings. Health Monitor and the
other existing details remain reachable. No BLE, analytics, schema or storage
behavior changed.

| Criterion | Result and evidence |
|---|---|
| AC-01 | Pass. Final API 34 production walkthrough opened Sleep, Stress and enabled Hydration and returned to Health with system Back. The connected production test also exercises disabled Hydration → Settings and both vital routes. |
| AC-02 | Pass. Final captures show Rest 100%, HRV 85 ms, respiratory rate 15.1 rpm, SpO₂ 95%, resting HR 50 bpm and Stress 0.1/3 matching the existing detail screens. Hydration detail and overview agree on 1.2 L of the existing 4.0 L goal; tapping the 500 mL bottle updates the overview to 1.7 L. Health Monitor and Vital Signs opened independently. No live HR is requested by the overview. |
| AC-03 | Pass. `HealthOverviewLogicTest` verifies exact field/day/value attribution, explicit unknown and unverified SpO₂ context, and stale versus missing states. The production test opened the Sleep duration explanation and checked its definition; direct vital routes retain their existing explanations. The physical German walkthrough opened the same Sleep explanation. |
| AC-04 | Pass. Restored isolated Demo snapshots exercised full, partial (missing SpO₂), stale (readings older than the existing carry threshold), and empty summaries in the running app. A successful empty hydration log displayed 0.0 L and actual logged totals and goal were shown only when enabled. The focused tests cover manual, imported, mixed and empty sources. Read errors have a distinct state. Offline snapshots with airplane mode and Wi-Fi off passed. |
| AC-05 | Pass. Reviewed the approved design hierarchy against populated, partial, stale and empty screenshots, light/dark and 180% text. Large text stacks the vitals in one column and presents the Rest value as text; controls remain reachable by scrolling. Accessibility labels and explanation dismissal were verified by the connected tests. |

Final verification on Windows/JDK 17:

- Full JVM suite: 6,829 tests, zero failures or errors, six existing skips;
  includes all four new `HealthOverviewLogicTest` cases.
- Full and Demo debug APKs and Demo instrumentation APK assembled; sequential
  Gradle tasks with one worker were used after the earlier daemon memory pressure.
- API 34 emulator: 17 connected cases passed across `HealthOverviewProductionTest`,
  `PrimaryNavigationTest`, `MetricExplanationSheetTest`,
  `MetricExplanationProductionTest`, `TodayDashboardLayoutTest` and
  `DailyGuidanceCardTest`. All results are from the final source build.
- Android Studio sync succeeded after independently verifying all missing source
  archive checksums against official Gradle/Maven repositories. Strict dependency
  verification was retained. `doc_comment_lint.py`, `i18n_audit.py --ci e23d1749`
  and `git diff --check` passed.
- Independent reviewer `/root/final_review` reviewed the Health-specific working
  diff against the combined Today checkout, re-reviewed the follow-up fixes,
  and confirmed the final localized percentage change with no outstanding code
  findings.
- Physical SM-S938B debug installation was updated in place. The earlier connected
  German walkthrough verified the Health overview, real dates, partial readings,
  disabled hydration, strap-connected status and Sleep explanation. The final
  APK also installed successfully; the phone disconnected before the final UI
  recheck. The final source presentation was independently verified on the API 34 emulator, including a final 180% offline recheck on 2026-12-21. The physical Today acceptance walkthrough remains separately open.

Inspected Demo-only captures in ignored `android/captures/005/`:
`health-final-overview.png`, `health-final-sleep-detail.png`,
`health-final-hrv-detail.png`, `health-final-stress-detail.png`,
`health-final-hydration-detail.png`, `health-final-hydration-after-log.png`,
`health-final-monitor-detail.png`, `health-final-vitals-detail.png`,
`health-dark-partial.png`, `health-dark-stale.png`, `health-dark-empty.png`,
`health-light-populated-enabled.png`, `health-light-offline-partial.png`,
`health-light-offline-empty.png`, `health-light-180-percent.png`,
`health-light-180-percent-scroll.png`, `health-dark-offline-180.png` and
`health-dark-offline-180-scroll.png`. The original Demo database and preferences
were restored after the fixture walkthroughs, including the hydration log test.

Feature 005 AC-01–AC-05 passed. Local acceptance is recorded for the Android Health redesign; integration is on the feature branch with its preserved 003/004 dependency baseline. Manual TalkBack speech was not repeated; the connected focus-restoration and accessible-label checks passed. The original Today physical gate remains open.

## 007 approved Workout redesign on 2026-12-21 (in progress)

Checkout `codex/007-workout-tracker`, base `0a404cc2` (accepted Health overview).
The approved seven-screen Figma flow and Feature 007 specification govern this
Android presentation update. Existing storage, parser, analytics and recording
owners remain in use. No commits or pushes are authorized.

| Criterion | Verification planned | Current result |
|---|---|---|
| AC-01 | Production Demo Workout landing, primary start and history controls | Pending |
| AC-02 | Manual add, import/history, plan entry and existing active route | Pending |
| AC-03 | Existing live availability labels, unavailable values in recorder | Pending |
| AC-04 | Active persistence, clock, edit and end/discard checks | Pending |
| AC-05 | Supported strap validation if recording behavior changes; live visual walkthrough | Pending |
| AC-06 | Alpha fixture parser and persisted import tests, Demo import walkthrough | Pending |
| AC-07 | Preview, repeat import, cancel and atomic save tests and walkthrough | Pending |
| AC-08 | Plan store tests, Demo multi-template create/edit/reorder/restart | Pending |
| AC-09 | Plan store tests, actual set logging, finish, discard and saved details | Pending |
| AC-10 | Seven approved screen captures, dark/light and expanded-text walkthrough, reviewer and user approval | Pending |

Verification runner: ignored `android/captures/007/verify.ps1`. The first run
failed before build because SDK location was missing; configured the installed
SDK with `ANDROID_HOME`. The second run failed compilation (local suspend
`run` shadowed the intended inline block and a layout import was missing).
Both compilation issues were corrected and the runner restarted. Independent
reviewer `review007` checked the initial working diff, reporting draft-loading,
set-order, progress, accessibility, localization and visual-flow gaps. Final
review and visual approval are pending.

### Final implementation and review evidence

The revised Android Workout hub, full-screen strength plan routes, template and
active-set cards, completed-set detail, compact recorded-activity rows, imported
strength preview cards and bounded live Effort ring use the existing shared
Palette and Metrics. The final review by `review007` against the working diff
from `0a404cc2` confirmed no outstanding blocking source findings. Navigation,
source labels, draft loading, set order, selected semantics, planned-set counts
and localized labels were corrected during review. All eight translated
resource files contain the new keys and matching format placeholders.

Final sequential run `android/captures/007/validation-20261221-095116.csv`
on Windows with JDK 17 and Android SDK 35: focused JVM, full JVM, both debug
APKs and five connected tests all exited zero. Full JVM results: 6,829 cases,
zero failures/errors and six existing skips. API 34 AVD `emulator-5554`,
`NOOP_Validation_API_34`, 1080 × 2400 pixels, density 420. The connected run
includes `PrimaryNavigationTest` and `WorkoutRecorderProductionTest`. The latter
started a test-only unpaired Demo recorder and checked missing HR/effort, GPS off,
pause/resume and confirmed discard. No actual strap was connected. The preceding
run reached both builds and failed only on a test selector matching two Delete
buttons; the final run correctly scoped the confirmation. Source hygiene and
`git diff --check` passed.

The `android/captures/007/final/` folder contains the seven dark-mode screen
captures with standard font scale, including a test-only live activity screenshot:
`01-hub.png`, `02-plans.png`, `03-plan-overview.png`, `04-template-editor.png`,
`05-strength-log.png`, `06-live-activity.png`, `07-saved-strength.png`.
`seven-screens.png` combines them for visual review. The live capture intentionally
shows unavailable readings; there is no attached sensor or simulated HR.
`08-hub-light.png` and `09-hub-light-large.png` document the light hub and 130%
text. `10-import-preview.png`, `11-imported-detail.png`, and
`12-repeat-preview.png` capture the offline import evidence. Test-only Demo
post-onboarding preferences were seeded after installing the APK. No actual user
terms acceptance or personal data was changed. Airplane mode and Wi-Fi-off were
used during the Alpha fixture walkthrough and the previous emulator network
settings were restored afterward.

| Criterion | Result | Current evidence |
|---|---|---|
| AC-01 | Pass | Workout hub with Start Upper A, Plans, disconnected activity action, Add and history; dark/light/130% screenshots. |
| AC-02 | Pass for observed paths | Existing manual action, activity detail/history filters, source-specific import and plan routes retained. Existing JVM edit and active persistence tests pass. |
| AC-03 | Pass for unpaired scenario | Production recorder test and live capture explicitly show absent HR, effort, GPS-off and sensor readings. Real sensor loss/recovery pending. |
| AC-04 | Pass for tested lifecycle | JVM persistence/clock checks, connected pause/resume and confirmed discard, manual strength finish and discard walkthrough. |
| AC-05 | Pending hardware evidence | Prior tracker slice hardware validation recorded above. Final redesign did not change recorder state owners or BLE. Current live presentation has not been exercised on an attached strap. |
| AC-06 | Pass for parser/store and import walkthrough | Verified local synthetic fixture SHA-256 `271e8416e51a6cbd187a49095f2c1aec2b6101cc4b9252cdaa7c143e22b49ee4`; offline import of two sessions and five sets, duplicate same-minute sessions preserved; custom exercise and reps inspected. |
| AC-07 | Pass | Preview and cancel, confirmed offline import and repeat preview (zero additions, two duplicates); parser and transactional store tests passed. |
| AC-08 | Pass for observed paths | UI created Upper Lower with Upper A and Lower A, two exercises in Upper A, moved template order and restored it; plan reopened after restart; store tests cover persistence, edits and deletion. |
| AC-09 | Pass for observed paths | Upper A targets 8 × 60 kg and 10 × 45 kg; actual sets 7 × 57.5 kg and 9 × 42.5 kg, saved one session, reopened after restart; new draft discarded without another completion. |
| AC-10 | Pending visual approval and hardware | Seven screen captures plus light/130% hub. Source histories use distinct groups and existing filter controls remain visible, so the hub is taller than the illustrative Figma flow. The unpaired live screenshot cannot show populated HR/effort or GPS. The follow-up below records all seven 130% screens; real strap states remain unverified. Figma MCP Starter limit prevented retrieving six individual design nodes; the checked-in approved specification and shared design reference were used. |

Status: implemented and reviewed for visual approval. Acceptance remains pending
user review and the outstanding acceptance evidence. The branch is uncommitted
and no push was performed.

Localization follow-up: the i18n audit identified the activity date/duration
separator as a newly hardcoded UI string. Moved the identical format to a
resource in all nine locale files. `python Tools/i18n_audit.py --ci HEAD`
then exited zero. The final sequential verification run
`android/captures/007/validation-20261221-100513.csv` passed all four steps,
including five connected tests. The seven captures from the preceding verified
APK remain visually representative because the localized date/duration format
is identical in the capture locale. No user approval or commit was inferred.

### Extended accessibility walkthrough, 2026-12-21

Installed the final verified Demo APK on the API 34 validation emulator and
created a fresh synthetic Upper Lower plan with two templates and a completed
strength session. The seven production UI states were exercised at Android
font scale 1.3 in dark and light system modes. Inspected both screenshot
montages and the accessible node hierarchy while traversing the routes.

| Screen | Dark 130% | Light 130% | Evidence |
|---|---|---|---|
| Workout hub | Pass | Pass | Start/Resume and Plans remain reachable; long connection guidance wraps, history categories and View sets remain legible. |
| Plans | Pass | Pass | Plan and template names, New plan, completed history and Close remain reachable. |
| Plan overview | Pass | Pass | Template names/counts, accessible move arrows, Edit, Remove and Start remain visible. Light state shows active-draft gating and Resume. |
| Template editor | Pass | Pass | Target values and exercise actions remain visible, Save and Back remain reachable. |
| Active strength log | Pass | Pass | Exercise switching, pending/set counts, Log set and discard/finish/back controls remain legible. Actual draft resumed after theme change and was discarded. |
| Live recorder | Pass (unpaired) | Pass (unpaired) | Production instrumentation passed in each configuration; unavailable metrics, pause/resume and confirmed discard remained reachable. The light test-host system status bar has low-contrast icons; the recorder content itself remains legible. |
| Saved strength | Pass | Pass | Date/source, actual set, Edit and Back remain readable; light 130% set editor opened with recorded values and Cancel/Save visible. |

Evidence: `android/captures/007/final/seven-dark-130.png` and
`seven-light-130.png` contain the fourteen individual verified screenshots.
The saved-set edit dialog is `07-edit-set-light-large.png`. Dark and light
recorder checks used the installed production instrumentation APK directly,
with one passing test in each configuration. Restored emulator font scale 1.0
and dark mode. Only `emulator-5554` was connected; hardware validation of
populated HR, effort, sensor-loss and GPS states still awaits a paired phone.
The visual review is pending. No new source fixes were required by this
walkthrough; the last sequential build/test results remain applicable.

### Physical Workout validation, 2026-12-21 (interrupted)

Connected Samsung SM-S938B, Android 17/API 37. Verified the existing Full Debug
package `com.noop.whoop.debug` (12.1.0-debug, code 558), separate from the
installed staging package. The installed and validated APK certificates matched.
Installed the last verified Full APK in place using `adb install -r`; Android
reported success and retained the original 2026-12-11 install timestamp. The
app opened to the German Today screen and reported connected; Devices showed
an active WHOOP 5.0/MG. No app data was cleared and no pairing was removed.

- Opened Workout from Today, confirmed the existing strength draft still
  offered Resume, and opened the paired live activity picker. Did not touch
  the existing strength draft.
- Started a temporary Running test with GPS enabled, granting precise location
  for this session only. The live screen showed HR, the zone label (below
  Zone 1), average/peak HR and conditional distance/pace after GPS fixes.
  Effort explicitly reported unavailable. External speed/cadence/power reported
  unavailable. No personal metric values or GPS coordinates are retained in
  this record.
- Paused and resumed the session, confirming the control labels changed.
  On the shorter physical viewport, scrolling made all three bottom actions
  completely visible. Cropped control-only evidence is in ignored
  `android/captures/007/phone-workout-controls-scroll.png` and
  `phone-workout-resumed.png`. `phone-effort-status.png` shows the unavailable
  effort and zone label without personal HR values.
- Returning from the recorder preserved its Running banner, and Today and
  More were reachable during the session. The Today header showed connected
  state, profile/settings, quick actions and customization controls; battery
  ring opened Devices. No Today settings were modified.
- Used the existing Devices Disconnect action for the sensor-loss scenario;
  the registry still showed the active WHOOP entry without Live. Before the
  live-screen loss state could be verified, the phone foreground changed to
  another app. Remote navigation was paused to preserve the user's control.
  Reconnection and discarding the temporary Running session require the user
  to return to NOOP; the test session was not saved. Do not mark AC-05 or
  AC-10 fully passed yet. Populated Effort, sensor-loss/recovery presentation
  and final discard remain pending. End/save was intentionally not exercised
  on personal history; existing emulator and prior physical tracker evidence
  cover the lifecycle. Hardware and visual acceptance remain open.

### Physical Workout validation resumed and completed, 2026-12-21

The wearer returned to NOOP. Today reported connected on the same Samsung
SM-S938B / Android 17 (API 37) with the existing WHOOP 5.0/MG pairing. The
first GPS-enabled Running test no longer showed an active banner; recent
recorded history still predated the test date. No saved test session was
identified. The existing active strength draft still offered Resume and was
left untouched.

Started a separate GPS-off temporary Other workout to complete the remaining
checks. Using the established Devices actions, disconnected the active strap
and reopened the recorder; it displayed explicit unavailable HR and Effort,
GPS off and no external fitness readings. Reconnected the same paired strap
through the existing Reconnect action. Devices showed Active / Live again,
the recorder reopened in the same session, and measured HR and its zone label
returned. No bond removal or new strap command was used.

Allowed the active workout to accumulate enough HR coverage for the existing
scorer's sparse-stream gate. Read only sample count and time span from the
in-flight test snapshot in memory, without exposing personal HR values.
At 286 captured samples spanning 610 seconds the Effort card transitioned
from unavailable to a valid 0.0 on the selected 0–21 scale. The displayed
zone remained below Zone 1; a nonzero arc was not observed during this
low-intensity test. The ring showed the known scale and neutral track for
measured zero. Privacy-conscious cropped evidence is in ignored
`android/captures/007/phone-hr-loss.png`, `phone-hr-recovery-status.png`,
`phone-effort-available.png`, and `phone-workout-final-controls.png`.

Opened the End confirmation, observed its save warning, canceled it, then
opened the separate Delete confirmation and confirmed discard. Verified
Workout returned to its normal Start action, the active non-GPS snapshot key
was absent, and the most recent recorded workout rows still predated today's
test. No temporary session was saved; existing strength draft remains
available. Today again showed Connected. The wearable pairing was preserved
and restored to a connected state.

Independent Today presentation follow-up on the same paired phone: the date
header opened the calendar and was dismissed without selecting a new day;
Quick actions exposed the Workout start entry; Today customization opened
with its existing controls and was dismissed without changes. The More and
battery-to-Devices routes had already been verified during the first physical
walkthrough. No Today preference or user history mutation was made.

| Criterion | Updated result | Evidence |
|---|---|---|
| AC-03 | Pass | Real HR/zone, unavailable HR/Effort/external sensors, GPS-off and GPS distance/pace, valid Effort after the existing sample gate. |
| AC-04 | Pass | Physical pause/resume, End confirmation and cancel, confirmed discard, cleared durable test snapshot and no new saved row; prior emulator and tracker hardware save evidence retained. |
| AC-05 | Pass | Connected WHOOP 5.0/MG visual and lifecycle checks, deliberate disconnect/reconnect, observed HR recovery, restored active pairing. |
| AC-10 | Pending user visual approval | Seven dark and light 130% screenshots, connected physical recorder, zero/unavailable Effort distinction, and actual GPS/sensor states. No nonzero Effort arc was observed on the low-intensity test. Existing design deviations noted above remain visible for review. |

All authorized local and physical checks are complete. Feature acceptance
still requires the user's visual approval. No commit or push was performed.

### Feature 007 acceptance, 2026-12-21

The user approved the seven-screen Workout implementation and authorized
commit and push. All recorded local and physical verification gates passed;
AC-10 is accepted with the documented visual treatment and low-intensity
hardware observation. Feature 007 is accepted. The changes are to be committed
and pushed on the established `codex/007-workout-tracker` branch.

## 006 Android Trends redesign · 2026-12-21

The existing `codex/006-trends` worktree was fast-forwarded to the freshly fetched `origin/main`
commit `3071c62b` (PR #19). The [approved Trends frame](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-221)
and [feature spec](../specs/006-trends.md) govern the presentation. The Figma MCP Starter-plan quota
prevented design-context and screenshot calls; the actual approved frame was inspected in the browser.
The Android layout retains the existing shared palette, full metric names, and extended period entry;
these and the minimum touch targets require additional vertical scrolling compared with the illustration.

The primary selector, calendar chart, latest and selected-reading cards, and information/details row
use the existing view-model queries and calendar points. The calendar axis, line segments, isolated
points, zero markers, provenance fallback and line/bar preference remain tied to the same readings.
The information sheet uses the selected point and the existing registry; the established metric-detail,
Week in Review, Training Load, Recovery history and report routes remain available.
No database, backup, analytics formula, or BLE change was needed.

Verification used Windows, JDK 17 and `NOOP_Validation_API_34` (`emulator-5554`, 1080 × 2400,
420 dpi, English). The runtime Demo seed spans 24 August–21 December 2026 (120 days).
The first, intermediate and last readings for all five series in the seven-day window are recorded in
`android/captures/006/demo-series-check.csv`. For example, 21 December HRV is 72.2 ms (shown as 72),
and 20 December is 72.7 ms (shown as 73). The selected readout, marker and shared explanation
showed the matching 20 December reading when stepping back. The fresh Demo install presents the
first-run consent screen, so the existing instrumentation approach composes the production `AppRoot`
without writing a consent record.

The sequential local script and its persistent per-stage transcripts are in ignored
`android/captures/006/verify.ps1` and `android/captures/006/`. The focused 17 JVM tests and full
6,829-case Full JVM suite passed (six existing skips, zero failures or errors). Both debug flavors
assembled and the localization and detached-doc-comment checks passed. The initial resource-generation
race and unscoped instrumentation assertions were corrected and rerun. A standalone local fixture
captured the sparse line, real zero bar and empty period. The production-screen test exercises
all five metrics at 7/30/90 days, their selected states, longer periods, the existing detail route,
the direct information sheet, Week in Review, and the 180% period dropdown and reading controls.
All three shared `MetricExplanationSheetTest` cases also passed on API 34, including source/availability,
missing-bar chart inspection, and actual opener focus restoration on Close and Back. The final
sequential connected/regression/build/source/fixture transcript is `verification-20261221-211900.log`,
and the TalkBack diagnostic/shared sheet transcript is `verification-20261221-212344.log`.
Independent reviewer `/root/review` checked the final working diff against `3071c62b` and rechecked
all six product findings and subsequent test refinements, approving the diff for visual approval.

The TalkBack service was enabled temporarily on the validation AVD and confirmed bound with spoken
feedback. The accessibility tree traversal and focus trace show the metric selector, selected 7-day
control, coverage summary, selected date/value/unit/source, disabled Next and enabled Previous.
The Previous accessibility action changed the selected reading to 20 December, 73 ms, Demo data.
The TalkBack focus highlight reached the About heading, with the retained Week in Review and Training
Load below. The separate Compose walkthrough verifies the information sheet and metric-detail route.
Activation of the information icon and its Close/Back restoration under TalkBack itself remain
unverified; audio capture was unavailable because the active agent model lacks audio input. The emulator's previous accessibility setting was restored (disabled).
The temporary diagnostic test lived in the ignored capture directory and was removed from app test source.

| Criterion | Result | Evidence |
| --- | --- | --- |
| AC-01 | Pass | Focused calendar/axis tests, Demo seed CSV, chart captures, all five values and both Effort scales. |
| AC-02 | Pass | Calendar segments, sparse dark and bar-light captures (2 readings, 28 missing days, an actual zero), and empty selected range. |
| AC-03 | Pending full TalkBack walkthrough | Selected reading, endpoint states, explanation context and shared Close/Back focus restoration passed connected assertions. Actual TalkBack selected/disabled states and previous-reading change were verified; spoken announcements and TalkBack-specific Close/Back restoration are unverified. |
| AC-04 | Pass | Five supported metrics, normal and extended periods, selected period, existing metric-detail return and Week in Review exercised; existing chart settings/data owners retained. |
| AC-05 | Pass | Product owner visually approved the presented production dark/light captures, 180% font-scale chart/readings, and sparse and empty fixtures. Date bounds, source, axes and selected marker correspond to the seed. |

Capture evidence is in ignored `android/captures/006/`:
`006-trends-dark-7-hrv.png`, `006-trends-dark-selected.png`, `006-trends-light-7-hrv.png`,
`006-trends-light-180-chart.png`, `006-trends-light-180-reading.png`, `006-trends-explanation.png`,
`006-trends-week-review.png`, `006-sparse-dark.png`, `006-sparse-bar-light.png`, `006-empty-light.png`,
and `006-talkback-focus.txt` and `006-talkback-observed.png`. Physical strap verification is N/A for this presentation-only change.

### Visual approval and remaining accessibility verification

The product owner approved the presented screenshots and authorized committing and pushing Feature 006
and opening its pull request. AC-05 passed on visual approval. AC-03 remains pending the full TalkBack
walkthrough. The remaining observation is to hear the selected reading announcement (date, value,
unit and source), activate the information button under TalkBack, and confirm that Close and system
Back return accessibility focus to that button. Repeat on the API 34 validation AVD with TalkBack
active in both themes and enlarged text. Record the observed focus and spoken output in this log.
The shared sheet's automated Close/Back focus assertions passed, and the accessibility probe verified
reading order, selected and disabled control states, and a Previous-reading update. The spoken
announcement and TalkBack-specific dialog restoration still require direct observation. Feature 006
remains in review until that verification is recorded.


## Feature 008 Goals redesign (2026-12-22)

The `codex/008-goal-tracking` worktree starts from completed Trends revision `ed0974d8`.
The [approved Goals design](https://www.figma.com/design/hSIAbG1BxiklIV8Pg7asXc?node-id=6-294)
and shared palette guide the presentation. The implementation retains the existing GoalStore,
weekly calculation, saved goal zone, next-week target versions, history, explanation and navigation.
It groups active and paused goals, uses the shared ring for a known minimum and source-aware text,
and stacks progress at enlarged text. The ring track is neutral when there are no qualifying records.
No database, backup, analytics or BLE behavior changes are required.

The initial AC-01–AC-05 acceptance evidence remains above, and the redesign regression and AC-06 map
are in [the feature spec](../specs/008-goal-tracking.md#verification-map). The independent reviewer
`/root/review` checked the final Android diff `f0aa2029bd2829711b22c540fe4219826060e611` against
`ed0974d8` and found no remaining code blockers. The final contrast review measured the original
light accent on white at 3.55:1. The shared `Palette.accentTextOnRaised` role keeps the chosen accent
when it meets 4.5:1 on both the raised and canvas surfaces and falls back to primary text otherwise.
The token regression test verifies both appearances and the supported accent choices.

Windows/JDK 17 verification uses the sequential `android/captures/008-redesign/verify.ps1` script
with per-step timestamped logs and `status.txt`. The initial after-branch-switch run recompiled the
app and tests. The Kotlin report warning intercepted by Windows PowerShell was resolved by running
PowerShell 7; a missing Room export on the subsequent incremental KSP run was recovered with
`-Pksp.incremental=false` for local verification. The final focused run covered 27 tests, and the
full Full JVM suite passed with 6,829 tests, six existing skips, zero failures or errors. Full and
Demo debug APKs assembled and the Demo instrumentation APK installed. API 34 emulator runs used
seeded data, airplane mode and Wi-Fi off. An initial process-bind timeout and System UI ANR were
diagnosed from Android exit information and the error dialog; releasing idle build processes,
rebooting the AVD and restarting its failed System UI recovered the emulator. The existing nested
explanation Close and Back flow passed without a shared sheet implementation change.

| Criterion | Result | Final evidence |
| --- | --- | --- |
| AC-01 | Pass | Three executed Goals UI scenarios include create/validation, edit effective next week, pause/resume/delete, grouped history and explanation Close/Back. Separate stage/verify launches confirmed persistence across force-stop. |
| AC-02 | Pass | Source zone, week range, user minimum/count and explanatory counting rule verified in Demo. The same test checks 150% font scaling and the palette test covers contrast. |
| AC-03 | Pass | Existing GoalProgressTest and GoalPersistenceTest passed; the late positive-duration history write updated the open goal from no qualifying records to one. The grouped fixture exercises active and paused coverage and previous-week navigation. |
| AC-04 | Pass | Full JVM migration/schema and settings codec regressions passed. The opt-in `goalBackup=true` Demo instrumentation round trip restored targets/intervals and verified saved workout count unchanged. No new schema or backup keys. |
| AC-05 | Pass | Initial goal workflow gate remains satisfied. BottomBarTabsTest, MoreNavigationContractTest, four connected PrimaryNavigationTest cases and cold/warm notification focus test passed. |
| AC-06 | Pass | Connected dark, light and 150% workflows passed. Final production captures were inspected for active/paused groups, known-denominator arc, empty and partial states, source/zone, remaining amount and reachable controls. The product owner approved the presented captures on 2026-12-22. |

The final sequential run started at 10:23:52 local time and exited 0 at 10:38:22. Detached-doc-comment
and localization checks passed, and both dark/light and enlarged-text captures were inspected. The
emulator's original airplane mode and Wi-Fi settings were restored.

Final visual evidence in ignored `android/captures/008-redesign/`:
`008-dark-active-group.png`, `008-dark-paused-group.png`, `008-light-active-group.png`,
`008-light-paused-group.png`, `008-light-large-progress.png`, `008-light-large-paused.png`,
`008-dark-empty.png`, `008-primary-tab.png`, and `008-restarted.png`. The test targets are intentionally
varied to demonstrate a realistic weekly minimum and a large target, and recorded counts come from
retained Workout history. Physical strap verification is N/A for presentation-only changes.
The product owner approved the final presentation and authorized committing and pushing Feature 008
on 2026-12-22. AC-01–AC-06 are passed and the redesign is accepted. The implementation commit
`fd3ec451` was pushed to `origin/codex/008-goal-tracking` and the remote revision was verified.

## Final integration acceptance · 2026-12-22 (in progress)

The dedicated `codex/final-integration` checkout starts at merged `origin/main`
revision `6faa1aa32f42e518b076a209dd0b754b08992dc7`. All Features 001–010 are
present, including the earlier merged guidance and notification work. The
approved five primary screens and shared palette references are recorded above.
The Figma MCP Starter-plan quota prevented direct screenshot retrieval; the
five primary frames were visibly inspected through the Figma browser canvas.

The first Windows/JDK 17 sequential verification ran from 11:30–12:09.
The Full JVM suite completed 6,829 cases (six existing skips, zero failures or
errors); both debug APKs assembled, and detached-doc-comment and localization
audits passed. The API 34 connected report initially had two failures and four
opt-in skips. The wider Python suite exposed Windows host incompatibilities
(Python 3.10 encoding/tarfile, path separator and symlink behavior) and two
integration-specific Today source/localization failures.

The integration corrections restore four Home-facing explanation resources in
Spanish, French and European Portuguese; update the source guard for the approved
title-case, wrapping score label; and isolate Demo seeding from temporary
notification timezone changes and cleanup. The Trends readout test now anchors
its range to the actual latest stored Demo day, which can predate today's date
after a one-time seed. The notification test backs up the seeded guidance evidence
before constructing and cleaning up its temporary scenario. No acquisition,
analytics, database, backup or BLE product behavior is changed.

The 29-case Home localization guard passed on Python 3.13. The second verification
confirmed the unchanged Full JVM task was up to date and assembled refreshed
Full and Demo APKs. The API 34 run reported 36 cases, 31 passing, four intentional
opt-in skips and one initial keyboard-focus failure. Trends passed. The focus
test passed in isolation and is under targeted integration repair; it requires
the activity and keyboard input mode to be established before testing the
existing Tab traversal. The full final connected run and source checks remain
in progress. Independent reviewer `/root/review` examined the integration diff
and identified the Demo evidence cleanup issue, which was corrected and rechecked.

Evidence and per-step exit statuses are maintained in ignored
`android/captures/final-integration/` (including `status.txt`, phase logs and
the feature acceptance matrix). The validation AVD is API 34; no physical phone
was connected at the initial or resumed checks. Existing 007 physical evidence
remains applicable, including the connected Today routes, sensor loss/recovery
and recorder lifecycle. The final Today sync observation remains outstanding.
Feature 006 TalkBack-specific spoken and focus-restoration evidence and Feature
009 standalone offline walkthrough are still open. No feature or final integration
is marked accepted while required evidence remains outstanding. No commit or push.

### Final integration manual and physical follow-up

The existing AVD began producing corrupt frames and System UI ANRs during the
standalone walkthrough. The host QEMU process had accumulated approximately
28 GB private memory. A cold AVD restart with snapshot loading and saving
disabled preserved emulator data and restored responsive rendering. API 34,
1080 × 2400, 420 dpi, airplane mode on and Wi-Fi off were used. A temporary
onboarding fixture on the disposable Demo package allowed production
MainActivity cold launches without generating a consent timestamp.

Inspected newly captured five-screen sheets in dark, light and 150% light
(`five-primary-dark.png`, `five-primary-light.png`,
`five-primary-light-large.png`). The first dark Workout and Goals captures
show their transient/empty states; the settled populated Workout history and
goal ring are in `workout-dark-settled.png` and
`goal-count-after-manual.png`. The Today score row and chart, source-aware Health
rows, saved-branch tabs, Trends chart/selected reading and Goals progress
remain readable. At enlarged text, score/vital cards stack and the goal's
numeric progress is below the ring. Changed appearance and Trends chart style
in Settings and force-stopped/relaunched; light theme, bar graph and the 90-day
range remained visible. Today HRV sparkline retains its own line style.

Created a synthetic strength template (Upper, Bench Press, two sets of eight
at 40 kg), started it offline and recorded one actual set of seven at 42 kg.
The completed history had exactly one saved set and retained actual values and
the template's separate target after cold relaunch. The weekly goal retained
its target and correctly excluded the structured Lift Log session under the
approved 008 scope. Adding a separate completed two-minute manual Walking
activity starting after goal creation advanced progress from no qualifying
records to one of three with two remaining. Evidence:
`template-targets.png`, `actual-set.png`, `plan-completed.png`,
`manual-workout.png`, `goal-progress-before.png` and
`goal-count-after-manual.png`. The synthetic fixture data was archived locally
before the installed Demo package was reset for the final instrumentation run.

New guidance verification: `guidance-dark.png` and
`guidance-offline-relaunch.png` show the identical dated sleep-only advice and
limitations after offline cold launch. The Full build on the emulator displayed
calibrating rings and missing values (`full-start.png`) and explicit
"Not enough recent data for daily guidance" (`full-empty-guidance-2.png`).
The remaining controlled AC-05 scenarios have existing rule/card test evidence;
production rollover and the full accessibility scenario matrix remain open.
More > Notifications showed the optional categories off, and each could
independently be enabled while the other stayed off; both were restored off.
The default Follow sleep schedule showed the documented paused state when
no wake schedule is configured (`notifications-menu.png`,
`notifications-goal-only.png`, `notifications-guidance-only.png`).

TalkBack was temporarily bound with spoken feedback enabled. A direct input
opened the Charge explanation with its selected date, value, scale and Demo
source. The focus highlight returned to an axis label after direct Close and
Back input rather than the information action. The direct injection did not
establish accessibility focus on the opener before activation; spoken output
and a genuine TalkBack activation/focus-return walkthrough remain unverified
for Feature 006. TalkBack and the emulator text scale were restored to their
original values.

At 17:11 the previously authorized Samsung SM-S938B / API 37 was connected.
Verified matching APK signing certificates and updated only
`com.noop.whoop.debug` in place to the current Full APK, version 12.1.0-debug,
build 558. Original install time remained 2026-12-11 09:23:35. German Today
showed Verbunden, the last strap history sync under one minute and a known
battery value. The battery ring opened the existing WHOOP 5.0/MG Devices entry,
and Back returned to Today with Verbunden and sync under one minute. No new
strap commands, stored workout updates, pairing changes or record deletion were
made on the phone. The cropped device-only evidence is
`phone-connected-sync-header.png`. This closes the missing 004 physical sync
observation in conjunction with the documented 007 physical walkthrough.

The connected Gradle wrapper rejected two simultaneously connected devices
as designed; subsequent instrumentation is scoped explicitly to
`emulator-5554`. The Ubuntu broad Python retry was stopped after 19 minutes of
slow Windows-mounted repository I/O; Python 3.13 UTF-8 native rerun finished with 332 passes and six host-specific failures.

### Final integration verification result (2026-12-22)

The full Android JVM regression recorded 6,829 cases, six existing skips and
zero failures/errors. Both debug flavors built. The API 34 connected suite
reported OK (36 tests), comprising 32 executed passes and four opt-in
assumption skips (`26-all-connected-emulator-only.log`). The goal stage,
relaunch and backup phases (`27`, `28`, `30`), notification permission denied
and restored phases (`32`, `33`), and the existing local alarm retry (`38`)
passed. The alarm assertion now waits for asynchronous notification delivery.
The final instrumentation APK rebuilt (`49`) after removing the temporary
visual/accessibility probe. Product changes are limited to the four missing
metric explanation translations in Spanish, French and European Portuguese.
The other changes repair integration test fixtures and a stale source guard.

Source hygiene, localization and the 29 Home localization tests passed.
The broader Python suite had 338 cases: 332 passed on Windows Python 3.13 UTF-8,
and all six Windows path/symlink-specific failures passed on Ubuntu WSL
(`23-python-native-final.log`, `31-linux-host-only-tests.log`). The native
suite alone is red on those host assumptions. No Apple app build was possible
on this Windows host. Existing Apple and prior strap evidence remain attributed
to the original feature verification.

`android/captures/final-integration/acceptance.md` contains the final matrix
with existing versus newly run evidence, logs and screenshots. The additional
stale/calibration visual fixture passed in both themes (`46`,
`stale-calibration-states.png`). A diagnostic established accessibility focus
on the Trends information action but its accessibility click did not expose an
actionable Close node (`47`, `48`); successful spoken feedback and genuine
opener focus restoration remain unverified. Emulator accessibility, text scale,
airplane mode and Wi-Fi settings were restored. The independent reviewer
`/root/review` checked the merged source and working integration corrections,
including the notification alarm assertion, and reported no outstanding source
review findings after the fixture cleanup was corrected.

**Final acceptance: partial.** Features 001–005, 007–008 and 010 have passing
integration evidence within their approved scopes. Feature 006 AC-03 remains
open for spoken TalkBack and accessibility focus restoration. Feature 009
AC-05 remains open for controlled production rollover and the entire scenario
accessibility walkthrough; its populated and empty standalone offline checks
passed. No commits or pushes were made.

### Feature 009 acceptance continuation (2026-12-22)

The product owner waived the TalkBack walkthrough for Feature 009 and retained
all other AC-05 checks; the feature spec records this scope decision. Added
`DailyGuidanceProductionTest` to exercise the production Today screen and its
actual Room evidence watcher using fixed synthetic Demo sleep times. The final
controlled-profile test (`60`) passed sleep-only, activity-only, both signals
(sleep ranks first), stale, empty, missing need, conflicting cycle identity,
incompatible baseline source, opposing flags and complete no-match scenarios.
The latter two observed a settled production NoMatch before asserting that
Today omitted the region. Deleting and reinserting the exact synthetic sleep
row removed and restored the guidance through the live Room observer. Both
themes and 150% text were inspected; keyboard focus on Open Sleep was visible
and Enter activated the existing destination callback.

The first rollover test (`54`) correctly observed old advice disappearing but
incorrectly required an insufficient-data card while the dashboard still
carried yesterday's summary, for which the specification requires omission.
The corrected live-clock rollover test (`61`, no assumption skip) observed the
actual process-local 04:00 boundary with yesterday's card visible beforehand.
It verified expiry on the still-carried row, an explicit insufficient-data
state after the new-day summary arrived and fresh dated advice after the
new-day sleep evidence was banked. The device clock and timezone were untouched.

Separately staged sleep-only and activity-only fixtures, stopped the Demo app
process and relaunched the production dashboard while in airplane mode with
Wi-Fi disabled. All six staged/verify/cleanup invocations (`62`–`64`) passed
with no assumption skips. Screenshots confirm identical action, dates, evidence
and limitation before and after each restart. The previously documented
standalone Demo and empty Full offline checks remain part of the evidence.
The test backed up and restored the private snapshot, checked for collisions
before inserting synthetic Room rows, cleaned the exact fixture keys and
restored emulator settings. No physical phone data was accessed or changed.

Evidence is in ignored `android/captures/009/` (`guidance-profiles.png`,
`guidance-rollover.png`, `guidance-cold-restart.png`, `guidance-local-data.png`)
and numbered logs in `android/captures/final-integration/`. The independent
reviewer `/root/review` approved the revised test source after the initial
omission/rollover fixture findings were addressed. The integration acceptance
matrix has been updated. Android product logic, analytics, persistence and BLE
contracts were unchanged during this continuation.

**Feature 009 accepted under the updated scope:** AC-01–AC-05 passed; TalkBack
walkthrough waived by the product owner. The prior 006 accessibility item was
outside this continuation. No commits or pushes made.

Final connected regression on the reviewed instrumentation APK (70-final-connected-regression.log) reported OK (39 tests): 33 executed passes, 6 opt-in assumption skips and zero failures. The opt-in rollover and restart phases had passed separately with no skips. Source hygiene (73) passed, and the emulator was restored (72).
