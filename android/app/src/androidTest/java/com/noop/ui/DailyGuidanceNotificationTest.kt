package com.noop.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.BuildConfig
import com.noop.R
import com.noop.analytics.recommendation.DailyRecommendations.Night
import com.noop.data.DemoSeeder
import com.noop.data.RecommendationSnapshot
import com.noop.data.SleepSession
import com.noop.data.WhoopRepository
import com.noop.notif.DailyGuidanceAlerts
import com.noop.notif.FixedQuietHours
import com.noop.notif.GuidanceCategory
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
import java.io.File
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class DailyGuidanceNotificationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun acceptedEvidencePostsOnePrivateAlertAndOpensTheCurrentGuidanceCard() {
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
        // Seed the shared Demo fixture using the device calendar before changing the test clock.
        runBlocking { DemoSeeder.seedIfEmpty(repository, app) }
        val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))
        val settings = GuidanceNotificationSettings.from(app)
        val category = GuidanceCategory.DailyGuidance
        val oldMode = settings.mode
        val oldFixed = settings.fixedHours
        val oldOptIn = settings.optedInAt(category)
        val oldZone = TimeZone.getDefault()
        val now = Instant.now()
        val offset = ZoneOffset.ofHours(9 - now.atZone(ZoneOffset.UTC).hour)
        val snapshot = File(app.noBackupFilesDir, "daily-recommendation-evidence.json")
        val backup = snapshot.takeIf(File::exists)?.readBytes()
        val onboarding = NoopPrefs.of(app)
        val oldOnboarded = onboarding.getBoolean(NoopPrefs.KEY_ONBOARDED, false)
        val oldTerms = onboarding.getString(NoopPrefs.KEY_ACCEPTED_TERMS_VERSION, null)
        val oldChangelog = onboarding.getString(NoopPrefs.KEY_LAST_SEEN_CHANGELOG, null)
        val delivery = app.getSharedPreferences("noop_daily_guidance_delivery", 0)
        val oldDelivery = delivery.all
        var syntheticSession: SleepSession? = null

        try {
            TimeZone.setDefault(TimeZone.getTimeZone(if (offset == ZoneOffset.UTC) "GMT" else "GMT${offset.id}"))
            onboarding.edit().putBoolean(NoopPrefs.KEY_ONBOARDED, true)
                .putString(NoopPrefs.KEY_ACCEPTED_TERMS_VERSION, Terms.CURRENT_VERSION)
                .putString(NoopPrefs.KEY_LAST_SEEN_CHANGELOG, AppChangelog.CURRENT_VERSION).apply()
            settings.setOptedIn(category, false, now)
            delivery.edit().clear().commit()
            val actualNow = Instant.now()
            val day = actualNow.atZone(ZoneId.systemDefault()).toLocalDate()
            val source = WhoopRepository.WHOOP_SOURCE
            val start = Instant.ofEpochSecond(actualNow.epochSecond - 28_800)
            val end = Instant.ofEpochSecond(actualNow.epochSecond - 3_600)
            val night = Night(source, day, start, end, 390.0, 480.0, null, null)
            val posted = runBlocking {
                val session = SleepSession(source, start.epochSecond, end.epochSecond)
                syntheticSession = session
                repository.upsertSleepSessions(listOf(session))
                settings.mode = QuietHoursMode.Fixed
                settings.fixedHours = FixedQuietHours(LocalTime.of(1, 0), LocalTime.of(2, 0))
                settings.setOptedIn(category, true, Instant.now().minusSeconds(1))
                RecommendationSnapshot.withMutation { RecommendationSnapshot.replace(app, listOf(night)) }
                withTimeout(25_000) {
                    var found = manager.activeNotifications.firstOrNull { it.notification.channelId == category.channelId }
                    while (found == null) {
                        delay(100)
                        found = manager.activeNotifications.firstOrNull { it.notification.channelId == category.channelId }
                    }
                    found
                }
            }
            assertEquals(Notification.VISIBILITY_PRIVATE, posted.notification.visibility)
            assertEquals(app.getString(R.string.guidance_notifications_public_title),
                posted.notification.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertTrue(posted.notification.contentIntent.isImmutable)
            ActivityScenario.launch<MainActivity>(DailyGuidanceAlerts.tapIntent(app)).use { scenario ->
                val action = app.getString(R.string.daily_guidance_sleep_action)
                compose.waitUntil(20_000) { compose.onAllNodesWithText(action).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(action).assertIsDisplayed()

                runBlocking {
                    RecommendationSnapshot.withMutation { RecommendationSnapshot.clear(app) }
                }
                compose.onNodeWithText(app.getString(R.string.nav_health)).performClick()
                compose.waitUntil(20_000) { compose.onAllNodesWithText(action).fetchSemanticsNodes().isEmpty() }
                scenario.onActivity { posted.notification.contentIntent.send() }
                val unavailable = app.getString(R.string.daily_guidance_insufficient)
                compose.waitUntil(20_000) { compose.onAllNodesWithText(unavailable).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(unavailable).assertIsDisplayed()
            }
        } finally {
            settings.setOptedIn(category, false, now)
            delivery.edit().clear().commit()
            DailyGuidanceAlerts.cancel(app)
            runBlocking {
                RecommendationSnapshot.withMutation {
                    syntheticSession?.let { repository.deleteSleepSessionRowOnly(it) }
                    RecommendationSnapshot.clear(app)
                    if (backup != null) snapshot.writeBytes(backup)
                }
            }
            oldOptIn?.let { settings.setOptedIn(category, true, it) }
            settings.mode = oldMode
            settings.fixedHours = oldFixed
            delivery.edit().clear().apply {
                oldDelivery.forEach { (key, value) -> if (value is Long) putLong(key, value) }
            }.commit()
            onboarding.edit().putBoolean(NoopPrefs.KEY_ONBOARDED, oldOnboarded)
                .putString(NoopPrefs.KEY_ACCEPTED_TERMS_VERSION, oldTerms)
                .putString(NoopPrefs.KEY_LAST_SEEN_CHANGELOG, oldChangelog).apply()
            TimeZone.setDefault(oldZone)
        }
    }
}