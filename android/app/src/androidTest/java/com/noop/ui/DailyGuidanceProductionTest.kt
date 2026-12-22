package com.noop.ui

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.BuildConfig
import com.noop.R
import com.noop.analytics.recommendation.DailyRecommendations.Night
import com.noop.analytics.recommendation.DailyRecommendations.Result
import com.noop.data.DailyMetric
import com.noop.data.DemoSeeder
import com.noop.data.RecommendationSnapshot
import com.noop.data.SleepSession
import com.noop.data.WhoopRepository
import com.noop.notif.GuidanceCategory
import com.noop.notif.GuidanceNotificationSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicReference

/** Fixed synthetic nights exercise the real Today screen and its Room evidence observer. */
@RunWith(AndroidJUnit4::class)
class DailyGuidanceProductionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val repo by lazy { WhoopRepository.from(app) }
    private val source = WhoopRepository.WHOOP_SOURCE
    private val snapshot = File(app.noBackupFilesDir, "daily-recommendation-evidence.json")
    private val sleepAction get() = app.getString(R.string.daily_guidance_sleep_action)
    private val activityAction get() = app.getString(R.string.daily_guidance_activity_action)
    private val insufficient get() = app.getString(R.string.daily_guidance_insufficient)

    @Test
    fun controlledProfilesAndLocalChanges() = withFixture {
        setLocalMinute(12 * 60)
        val day = logicalDayNow()
        val current = night(day)
        val baseline = baseline(day)
        val rows = baseline + current
        insert(rows)
        replace(listOf(current.copy(hrv = null, restingHr = null)))
        val mode = mutableStateOf(AppearanceMode.DARK)
        val scale = mutableStateOf(1f)
        val observed = AtomicReference<Result?>()
        var sleepOpened = 0
        compose.setContent {
            NoopTheme(mode.value) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                    val model: AppViewModel = viewModel()
                    // Await the production lifecycle observer before asserting an omitted lazy-list item.
                    val result = todayGuidance(model, true, logicalDayKeyNow())
                    SideEffect { observed.set(result) }
                    TodayScreen(viewModel = model, onOpenSleep = { sleepOpened++ })
                }
            }
        }
        awaitCard(sleepAction)
        compose.onNodeWithText("Both are estimates.", substring = true).assertExists()
        capture("sleep-only-dark")

        replace(baseline + current.copy(asleepMinutes = 480.0))
        awaitCard(activityAction)
        compose.onNodeWithText("Wearable readings can vary.", substring = true).assertExists()
        compose.onNodeWithText("HRV 32 ms", substring = true).assertExists()
        capture("activity-only-dark")

        replace(rows)
        awaitCard(sleepAction)
        compose.onNodeWithText(activityAction).assertDoesNotExist()
        capture("both-sleep-wins-dark")

        compose.runOnIdle { mode.value = AppearanceMode.LIGHT; scale.value = 1.5f }
        awaitCard(sleepAction)
        capture("both-sleep-wins-light-large")
        val sleepLink = app.getString(R.string.daily_guidance_open_sleep)
        awaitCard(sleepLink)
        instrumentation.setInTouchMode(false)
        try {
            compose.waitUntil(5_000) { compose.activity.hasWindowFocus() }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
            compose.waitUntil(5_000) { !compose.activity.window.decorView.isInTouchMode }
            compose.onNodeWithText(sleepLink).performSemanticsAction(SemanticsActions.RequestFocus)
            compose.onNodeWithText(sleepLink).assertIsFocused()
            capture("keyboard-focus-light-large")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
            compose.runOnIdle { assertEquals(1, sleepOpened) }
        } finally {
            instrumentation.setInTouchMode(true)
        }

        replace(baseline)
        awaitCard(insufficient)
        capture("stale-light-large")
        replace(rows)
        awaitCard(sleepAction)
        replace(emptyList())
        awaitCard(insufficient)
        capture("empty-light-large")
        replace(rows)
        awaitCard(sleepAction)
        replace(listOf(current.copy(needMinutes = null, hrv = null, restingHr = null)))
        awaitCard(insufficient)
        capture("missing-need-light-large")
        replace(rows)
        awaitCard(sleepAction)
        replace(rows + current.copy(needMinutes = 420.0))
        awaitCard(insufficient)
        capture("conflicting-cycle-light-large")
        replace(baseline + current.copy(asleepMinutes = 480.0))
        awaitCard(activityAction)
        awaitCard(app.getString(R.string.daily_guidance_open_readiness))
        compose.onNodeWithText("Wearable readings can vary.", substring = true).assertExists()
        capture("activity-only-light-large")
        replace(baseline.map { it.copy(sourceId = "incompatible-source") } + current.copy(asleepMinutes = 480.0))
        awaitCard(insufficient)
        capture("conflicting-source-light-large")
        replace(rows)
        awaitCard(sleepAction)
        replace(baseline + current.copy(asleepMinutes = 480.0, hrv = 100.0))
        awaitOmission(observed)
        capture("opposing-flags-no-match-light-large")

        replace(rows)
        awaitCard(sleepAction)
        replace(baseline + current.copy(asleepMinutes = 480.0, hrv = 61.0, restingHr = 51))
        awaitOmission(observed)
        capture("complete-no-match-light-large")

        replace(rows)
        awaitCard(sleepAction)
        runBlocking { repo.deleteSleepSessionRowOnly(session(current)) }
        awaitCard(insufficient)
        capture("local-row-removed-light-large")
        runBlocking { repo.upsertSleepSessions(listOf(session(current))) }
        awaitCard(sleepAction)
        capture("local-row-restored-light-large")
    }

    @Test
    fun activeDashboardExpiresYesterdayAtLiveRollover() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("guidanceRollover") == "true")
        withFixture { verifyLiveRollover() }
    }

    private fun verifyLiveRollover() {
        // Offset the process-local zone so the real clock reaches 04:00 in at most two minutes.
        // This leaves the emulator's date and timezone settings untouched.
        setLocalMinute(3 * 60 + 58)
        val oldDay = logicalDayNow()
        val newDay = oldDay.plusDays(1)
        // A banked new-calendar-day row deliberately suppresses yesterday's guidance before 04:00.
        // Use an unoccupied Demo day so this test can observe the old card, then bank a new row.
        assumeTrue("Rollover requires an unoccupied new-calendar-day Demo row", runBlocking {
            repo.days(source).none { it.day == newDay.toString() }
        })
        val previousNight = night(oldDay)
        insert(listOf(previousNight))
        replace(listOf(previousNight))
        compose.setContent { NoopTheme { TodayScreen(viewModel = viewModel()) } }
        awaitCard(sleepAction)
        capture("rollover-before")
        val deadline = System.currentTimeMillis() + 130_000
        while (logicalDayNow() == oldDay && System.currentTimeMillis() < deadline) {
            Thread.sleep(500)
        }
        assertEquals(newDay, logicalDayNow())
        compose.waitUntil(70_000) {
            compose.onAllNodes(hasText(sleepAction)).fetchSemanticsNodes().isEmpty()
        }
        capture("rollover-old-advice-omitted")

        // Today may still carry the previous overnight summary until the next Room emission.
        // Guidance must stay absent during that mismatch, then explain the missing current evidence.
        val key = newDay.toString()
        try {
            runBlocking { repo.upsertDailyMetrics(listOf(DailyMetric(source, key, totalSleepMin = 400.0))) }
            awaitCard(insufficient)
            capture("rollover-new-day-insufficient")
            val newNight = night(newDay)
            insert(listOf(newNight))
            replace(listOf(newNight))
            awaitCard(sleepAction)
            compose.onNodeWithText("Sleep ending $newDay", substring = true).assertExists()
            capture("rollover-fresh-night")
        } finally {
            runBlocking { repo.deleteComputedDailyInRange(source, key, key) }
        }
    }

    /** Opt-in phases keep a private fixture across a real process stop on a disposable Demo install. */
    @Test
    fun coldRestartRetainsEligibleGuidance() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val phase = InstrumentationRegistry.getArguments().getString("guidanceRestart")
        assumeTrue(phase in listOf("stage-sleep", "stage-activity", "verify", "cleanup"))
        val directory = File(app.noBackupFilesDir, "009-restart-fixture")
        val marker = File(directory, "sessions.tsv")
        val original = File(directory, "original-evidence.json")
        if (phase == "cleanup") {
            if (marker.exists()) {
                val sessions = marker.readLines().drop(1).map { line ->
                    val (start, end) = line.split('\t')
                    SleepSession(source, start.toLong(), end.toLong())
                }
                runBlocking {
                    RecommendationSnapshot.withMutation {
                        sessions.forEach { repo.deleteSleepSessionRowOnly(it) }
                        RecommendationSnapshot.clear(app)
                        if (original.exists()) original.copyTo(snapshot, overwrite = true)
                    }
                }
                marker.delete()
                original.delete()
                directory.delete()
            }
            return
        }

        val profile = if (phase == "verify") marker.readLines().first() else phase!!.removePrefix("stage-")
        if (phase != "verify") {
            runBlocking { DemoSeeder.seedIfEmpty(repo, app) }
            check(!directory.exists()) { "Clean up the previous restart fixture before staging another" }
            val day = logicalDayNow()
            val current = night(day)
            val nights = if (profile == "sleep") {
                listOf(current.copy(hrv = null, restingHr = null))
            } else {
                baseline(day) + current.copy(asleepMinutes = 480.0)
            }
            val sessions = nights.map(::session)
            val starts = sessions.map { it.startTs }.toSet()
            val existing = runBlocking { repo.observeRecommendationSessions(source, starts.min(), starts.max()).first() }
            assertTrue("Synthetic fixture must not overwrite an existing sleep", existing.none { it.startTs in starts })
            check(directory.mkdir())
            if (snapshot.exists()) snapshot.copyTo(original)
            marker.writeText((listOf(profile) + sessions.map { "${it.startTs}\t${it.endTs}" }).joinToString("\n"))
            val settings = GuidanceNotificationSettings.from(app)
            val category = GuidanceCategory.DailyGuidance
            val optIn = settings.optedInAt(category)
            settings.setOptedIn(category, false, Instant.now())
            try {
                runBlocking { repo.upsertSleepSessions(sessions) }
                replace(nights)
            } finally {
                optIn?.let { settings.setOptedIn(category, true, it) }
            }
        }

        compose.setContent { NoopTheme(AppearanceMode.DARK) { TodayScreen(viewModel = viewModel()) } }
        val action = if (profile == "sleep") sleepAction else activityAction
        awaitCard(action)
        val evidence = if (profile == "sleep") "6h 40m asleep" else "HRV 32 ms"
        compose.onNodeWithText(evidence, substring = true).assertExists()
        capture("cold-$profile-${if (phase == "verify") "after" else "before"}")
    }

    private fun setLocalMinute(minute: Int) {
        val utc = Instant.now().atZone(ZoneOffset.UTC)
        val utcMinute = utc.hour * 60 + utc.minute
        val difference = Math.floorMod(minute - utcMinute + 720, 1440) - 720
        val offset = ZoneOffset.ofTotalSeconds(difference * 60)
        TimeZone.setDefault(TimeZone.getTimeZone(if (offset == ZoneOffset.UTC) "GMT" else "GMT${offset.id}"))
    }

    private fun night(day: LocalDate): Night {
        val end = day.atTime(2, 31, 37).atZone(ZoneId.systemDefault()).toInstant()
        return Night(source, day, end.minusSeconds(8 * 3600), end, 400.0, 480.0, 32.0, 72)
    }

    private fun baseline(day: LocalDate) = (1L..14L).map { offset ->
        night(day.minusDays(offset)).copy(hrv = 60.0 + offset % 3, restingHr = 50 + (offset % 3).toInt())
    }

    private fun session(night: Night) = SleepSession(source, night.startedAt.epochSecond, night.endedAt.epochSecond)

    private val inserted = mutableListOf<SleepSession>()

    private fun insert(nights: List<Night>) = runBlocking {
        val sessions = nights.map(::session)
        val starts = sessions.map { it.startTs }.toSet()
        val existing = repo.observeRecommendationSessions(source, starts.min(), starts.max()).first()
        assertTrue("Synthetic fixture must not overwrite an existing sleep", existing.none { it.startTs in starts })
        inserted += sessions
        repo.upsertSleepSessions(sessions)
    }

    private fun replace(nights: List<Night>) = runBlocking {
        RecommendationSnapshot.withMutation { RecommendationSnapshot.replace(app, nights) }
    }

    private fun awaitCard(text: String) {
        compose.waitUntil(25_000) {
            runCatching {
                compose.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(text))
                compose.onNodeWithText(text).assertIsDisplayed()
            }.isSuccess
        }
    }

    private fun awaitOmission(observed: AtomicReference<Result?>) {
        compose.waitUntil(20_000) { observed.get() == Result.NoMatch }
        compose.waitUntil(20_000) {
            listOf(sleepAction, activityAction, insufficient).all { text ->
                compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty()
            }
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(app.filesDir, "009-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun withFixture(block: () -> Unit) {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        runBlocking { DemoSeeder.seedIfEmpty(repo, app) }
        val backup = snapshot.takeIf(File::exists)?.readBytes()
        val oldZone = TimeZone.getDefault()
        val settings = GuidanceNotificationSettings.from(app)
        val category = GuidanceCategory.DailyGuidance
        val optIn = settings.optedInAt(category)
        val prefs = NoopPrefs.of(app)
        val keys = listOf("today.sectionOrder", "today.hiddenSections")
        val previous = keys.associateWith { prefs.getString(it, null) }
        settings.setOptedIn(category, false, Instant.now())
        TodayLayoutPrefs.setOrder(app, TodaySection.defaultOrder)
        TodayLayoutPrefs.setHidden(app, emptyList())
        try {
            block()
        } finally {
            runBlocking {
                RecommendationSnapshot.withMutation {
                    inserted.forEach { repo.deleteSleepSessionRowOnly(it) }
                    RecommendationSnapshot.clear(app)
                    if (backup != null) snapshot.writeBytes(backup)
                }
            }
            TimeZone.setDefault(oldZone)
            optIn?.let { settings.setOptedIn(category, true, it) }
            prefs.edit().apply {
                previous.forEach { (key, value) -> if (value == null) remove(key) else putString(key, value) }
            }.commit()
        }
    }
}
