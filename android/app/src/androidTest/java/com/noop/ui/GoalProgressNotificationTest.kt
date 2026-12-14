package com.noop.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.BuildConfig
import com.noop.R
import com.noop.data.DemoSeeder
import com.noop.data.GoalStore
import com.noop.data.WhoopDatabase
import com.noop.data.WhoopRepository
import com.noop.data.WorkoutRow
import com.noop.notif.FixedQuietHours
import com.noop.notif.GoalAlertTarget
import com.noop.notif.GoalProgressAlerts
import com.noop.notif.GuidanceCategory
import com.noop.notif.GuidanceNotificationChannels
import com.noop.notif.GuidanceNotificationSettings
import com.noop.notif.QuietHoursMode
import com.noop.notif.channelId
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class GoalProgressNotificationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun savedWorkoutPostsPrivateGoalAlertAndOpensItsGoalOnColdAndWarmLaunch() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        for (permission in listOf(
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        )) {
            instrumentation.uiAutomation.grantRuntimePermission(app.packageName, permission)
        }
        val repository = WhoopRepository.from(app)
        val db = WhoopDatabase.get(app)
        val store = GoalStore(db)
        val settings = GuidanceNotificationSettings.from(app)
        val category = GuidanceCategory.GoalProgress
        val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))
        val originalOptIn = settings.optedInAt(category)
        val originalMode = settings.mode
        val originalFixed = settings.fixedHours
        val originalZone = TimeZone.getDefault()
        val onboarding = NoopPrefs.of(app)
        val originalOnboarded = onboarding.getBoolean(NoopPrefs.KEY_ONBOARDED, false)
        val originalTerms = onboarding.getString(NoopPrefs.KEY_ACCEPTED_TERMS_VERSION, null)
        val originalChangelog = onboarding.getString(NoopPrefs.KEY_LAST_SEEN_CHANGELOG, null)
        val before = Instant.now()
        val offset = ZoneOffset.ofHours(12 - before.atZone(ZoneOffset.UTC).hour)
        val clockZone = if (offset == ZoneOffset.UTC) "GMT" else "GMT${offset.id}"
        var target: GoalAlertTarget? = null
        var other: GoalAlertTarget? = null
        var row: WorkoutRow? = null

        try {
            TimeZone.setDefault(TimeZone.getTimeZone(clockZone))
            onboarding.edit().putBoolean(NoopPrefs.KEY_ONBOARDED, true)
                .putString(NoopPrefs.KEY_ACCEPTED_TERMS_VERSION, Terms.CURRENT_VERSION)
                .putString(NoopPrefs.KEY_LAST_SEEN_CHANGELOG, AppChangelog.CURRENT_VERSION).apply()
            settings.setOptedIn(category, false, before)
            settings.setOptedIn(category, true, before.minusSeconds(1))
            settings.mode = QuietHoursMode.Fixed
            settings.fixedHours = FixedQuietHours(LocalTime.of(1, 0), LocalTime.of(2, 0))
            GuidanceNotificationChannels(app).ensure(category)

            val posted = runBlocking {
                DemoSeeder.seedIfEmpty(repository, app)
                val now = Instant.now()
                val created = now.minusSeconds(30)
                store.create(1, created, ZoneId.systemDefault())
                target = db.workoutGoalDao().snapshot().first { it.goal.createdAt == created.toEpochMilli() }
                    .goal.let { GoalAlertTarget(it.id, it.createdAt) }
                val otherCreated = now.minusSeconds(29)
                store.create(99, otherCreated, ZoneId.systemDefault())
                other = db.workoutGoalDao().snapshot().first { it.goal.createdAt == otherCreated.toEpochMilli() }
                    .goal.let { GoalAlertTarget(it.id, it.createdAt) }
                val workout = WorkoutRow(
                    WhoopRepository.WHOOP_SOURCE, now.epochSecond - 20, now.epochSecond - 10,
                    "Running", "manual",
                )
                row = workout
                GoalProgressAlerts.saveNewWorkout(app, repository, workout.deviceId, workout) {
                    repository.saveManualWorkout(workout)
                }
                withTimeout(25_000) {
                    var found = manager.activeNotifications.firstOrNull {
                        it.notification.channelId == category.channelId && it.tag.contains(checkNotNull(target).token)
                    }
                    while (found == null) {
                        delay(100)
                        found = manager.activeNotifications.firstOrNull {
                            it.notification.channelId == category.channelId && it.tag.contains(checkNotNull(target).token)
                        }
                    }
                    found
                }
            }

            val notification = posted.notification
            assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
            assertEquals(app.getString(R.string.guidance_notifications_public_title),
                notification.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertTrue(notification.contentIntent.isImmutable)

            val intent = GoalProgressAlerts.tapIntent(app, checkNotNull(target))
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                val create = app.getString(R.string.goal_create)
                val targetLabel = app.resources.getQuantityString(R.plurals.goal_target, 1, 1)
                compose.waitUntil(20_000) {
                    compose.onAllNodesWithText(create).fetchSemanticsNodes().isNotEmpty() &&
                        compose.onAllNodesWithText(targetLabel).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText(targetLabel).assertIsDisplayed()
                compose.onNodeWithText(app.getString(R.string.nav_today), substring = false).performClick()
                compose.waitUntil(20_000) {
                    compose.onAllNodesWithText(create).fetchSemanticsNodes().isEmpty()
                }
                scenario.onActivity { notification.contentIntent.send() }
                compose.waitUntil(20_000) {
                    compose.onAllNodesWithText(create).fetchSemanticsNodes().isNotEmpty() &&
                        compose.onAllNodesWithText(targetLabel).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText(targetLabel).assertIsDisplayed()
            }
        } finally {
            runBlocking {
                row?.let { repository.deleteWorkout(it) }
                target?.let { store.delete(it.goalId) }
                other?.let { store.delete(it.goalId) }
            }
            manager.activeNotifications.filter { notification ->
                notification.notification.channelId == category.channelId &&
                    target?.let { notification.tag?.contains(it.token) } == true
            }.forEach { manager.cancel(it.tag, it.id) }
            settings.setOptedIn(category, false, before)
            originalOptIn?.let { settings.setOptedIn(category, true, it) }
            settings.mode = originalMode
            settings.fixedHours = originalFixed
            onboarding.edit().putBoolean(NoopPrefs.KEY_ONBOARDED, originalOnboarded)
                .putString(NoopPrefs.KEY_ACCEPTED_TERMS_VERSION, originalTerms)
                .putString(NoopPrefs.KEY_LAST_SEEN_CHANGELOG, originalChangelog).apply()
            TimeZone.setDefault(originalZone)
        }
    }
}
