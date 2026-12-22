package com.noop.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.AlarmManager
import android.app.KeyguardManager
import android.content.Context
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.noop.BuildConfig
import com.noop.R
import com.noop.alarm.SmartAlarmScheduler
import com.noop.alarm.SmartAlarmStore
import com.noop.alarm.WindDownScheduler
import com.noop.notif.PendingGoalAlert
import com.noop.analytics.recommendation.DailyRecommendations.Night
import com.noop.data.DemoSeeder
import com.noop.data.GoalStore
import com.noop.data.RecommendationSnapshot
import com.noop.data.SleepSession
import com.noop.data.WhoopDatabase
import com.noop.data.WhoopRepository
import com.noop.data.WorkoutRow
import com.noop.notif.DailyGuidanceAlerts
import com.noop.notif.DailyGuidanceWorker
import com.noop.notif.FixedQuietHours
import com.noop.notif.GoalAlertJournal
import com.noop.notif.GoalProgressAlerts
import com.noop.notif.GoalProgressWorker
import com.noop.notif.GuidanceAndroidStatus
import com.noop.notif.GuidanceCategory
import com.noop.notif.GuidanceNotificationChannels
import com.noop.notif.GuidanceNotificationSettings
import com.noop.notif.QuietHoursMode
import com.noop.notif.channelId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Run on a disposable Demo install. Shell-driven phases leave the Android scheduler in charge. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class NotificationRecoveryDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext
    private val settings get() = GuidanceNotificationSettings.from(app)
    private val manager get() = checkNotNull(app.getSystemService(NotificationManager::class.java))
    private val work get() = WorkManager.getInstance(app)
    private val repo get() = WhoopRepository.from(app)
    private val markers get() = app.getSharedPreferences("noop_notification_recovery_test", Context.MODE_PRIVATE)

    @Test fun shellDrivenRecovery() {
        val phase = InstrumentationRegistry.getArguments().getString("phase")
        assumeTrue(BuildConfig.ENABLE_DEMO && phase != null)
        runBlocking {
            when (phase) {
                "acceptedWhileDenied" -> denied()
                "permissionRestored" -> restored()
                "prepare" -> prepare()
                "posted" -> verifyPosts()
                "noRepeat" -> noRepeat()
                "channelBlocked" -> verifyChannelBlocked()
                "alarm" -> verifyExistingAlarms()
                "lockGuard" -> assertFalse(checkNotNull(app.getSystemService(KeyguardManager::class.java)).isDeviceSecure)
                else -> error("Unknown recovery phase")
            }
        }
    }

    private suspend fun denied() {
        DemoSeeder.seedIfEmpty(repo, app)
        val now = Instant.now()
        settings.mode = QuietHoursMode.Fixed
        val local = now.atZone(ZoneId.systemDefault()).toLocalTime().truncatedTo(ChronoUnit.MINUTES)
        settings.fixedHours = FixedQuietHours(local.plusHours(2), local.plusHours(3))
        assertEquals(GuidanceAndroidStatus.PermissionRequired, channels().status(GuidanceCategory.DailyGuidance))
        settings.setOptedIn(GuidanceCategory.DailyGuidance, true, now.minusSeconds(2))
        val previous = dailyJobs()
        acceptNight(now.minusSeconds(120))
        assertFalse(RecommendationSnapshot.document(app).dailyDeliveryAllowed)
        awaitDailyWorker(previous)
        assertTrue(alerts().isEmpty())
    }

    private suspend fun restored() {
        assertEquals(GuidanceAndroidStatus.Available, channels().status(GuidanceCategory.DailyGuidance))
        val previous = dailyJobs()
        DailyGuidanceAlerts.recheck(app)
        awaitDailyWorker(previous)
        assertTrue(alerts().isEmpty())
    }

    private suspend fun prepare() {
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val local = now.atZone(zone)
        require(local.hour in 8..12) { "Run the fixture during the shared morning delivery window" }
        val minutes = InstrumentationRegistry.getArguments().getString("quietMinutes")?.toLongOrNull() ?: 5L
        val wake = local.truncatedTo(ChronoUnit.MINUTES).plusMinutes(minutes)
        require(wake.hour < 13)
        settings.mode = QuietHoursMode.Fixed
        settings.fixedHours = FixedQuietHours(local.toLocalTime().minusMinutes(1), wake.toLocalTime())
        for (category in GuidanceCategory.entries) {
            settings.setOptedIn(category, false, now)
            settings.setOptedIn(category, true, now.minusSeconds(2))
            channels().ensure(category)
            assertEquals(GuidanceAndroidStatus.Available, channels().status(category))
        }
        acceptNight(now)
        saveGoalWorkout(now, 1)
        val due = wake.toInstant().toEpochMilli()
        for (tag in listOf(DailyGuidanceWorker::class.java.name, GoalProgressWorker::class.java.name)) {
            withTimeout(25_000) {
                work.getWorkInfosByTagFlow(tag).first { jobs ->
                    jobs.any { it.state == WorkInfo.State.ENQUEUED && it.nextScheduleTimeMillis >= due - 2_000 }
                }
            }
        }
        val journal = GoalAlertJournal.from(app)
        val candidate = checkNotNull(journal.pending(journal.pendingIds().single()))
        assertTrue(markers.edit().putString("goalCandidate", candidate.encode()).commit())
        assertTrue(alerts().isEmpty())
        assertTrue(markers.edit().putLong("wake", due).commit())
        instrumentation.sendStatus(2, Bundle().apply { putLong("wakeEpochMs", due) })
    }

    private suspend fun verifyPosts() {
        assertTrue(System.currentTimeMillis() >= markers.getLong("wake", Long.MAX_VALUE))
        withTimeout(30_000) { while (alerts().size < 2) delay(100) }
        val posted = alerts()
        assertEquals(GuidanceCategory.entries.map { it.channelId }.toSet(), posted.map { it.notification.channelId }.toSet())
        for (alert in posted) {
            assertEquals(Notification.VISIBILITY_PRIVATE, alert.notification.visibility)
            assertEquals(app.getString(R.string.guidance_notifications_public_title),
                alert.notification.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertTrue(alert.notification.contentIntent.isImmutable)
        }
        assertTrue(GoalAlertJournal.from(app).pendingIds().isEmpty())
        posted.forEach { manager.cancel(it.tag, it.id) }
    }

    private suspend fun noRepeat() {
        val candidate = checkNotNull(PendingGoalAlert.decode(checkNotNull(markers.getString("goalCandidate", null))))
        val journal = GoalAlertJournal.from(app)
        assertTrue(journal.isConsumed(candidate))
        assertFalse(journal.stage(candidate))
        GoalProgressAlerts.recheck(app)
        val previous = dailyJobs()
        DailyGuidanceAlerts.recheck(app)
        awaitDailyWorker(previous)
        assertTrue(alerts().isEmpty())
    }

    private suspend fun verifyChannelBlocked() {
        val goals = GuidanceCategory.GoalProgress
        assertEquals(GuidanceAndroidStatus.ChannelBlocked, channels().status(goals))
        assertEquals(GuidanceAndroidStatus.Available, channels().status(GuidanceCategory.DailyGuidance))
        saveGoalWorkout(Instant.now(), 2)
        assertTrue(GoalAlertJournal.from(app).pendingIds().isEmpty())
        assertTrue(alerts().isEmpty())
    }

    private suspend fun verifyExistingAlarms() {
        val store = SmartAlarmStore.from(app)
        val alarm = checkNotNull(app.getSystemService(AlarmManager::class.java))
        val now = Instant.now().atZone(ZoneId.systemDefault())
        store.windowMinutes = 30
        store.targetMinutes = (now.hour * 60 + now.minute + 5) % 1440
        store.enabled = true
        try {
            val deadline = checkNotNull(SmartAlarmScheduler.arm(app, store))
            assertEquals(deadline, alarm.nextAlarmClock?.triggerTime)
            // NotificationManager posts asynchronously. Clear any notice left by a previous
            // run, then wait for the fresh reminder before asserting its channel.
            manager.activeNotifications.filter { it.notification.channelId == WindDownScheduler.CHANNEL_ID }
                .forEach { manager.cancel(it.tag, it.id) }
            withTimeout(5_000) {
                while (manager.activeNotifications.any { it.notification.channelId == WindDownScheduler.CHANNEL_ID }) delay(50)
            }
            WindDownScheduler.fireNotification(app)
            val notice = withTimeout(5_000) {
                while (manager.activeNotifications.none { it.notification.channelId == WindDownScheduler.CHANNEL_ID }) delay(50)
                manager.activeNotifications.single { it.notification.channelId == WindDownScheduler.CHANNEL_ID }
            }
            manager.cancel(notice.tag, notice.id)
        } finally {
            SmartAlarmScheduler.cancel(app, store)
            store.enabled = false
        }
    }

    private suspend fun dailyJobs(): Set<java.util.UUID> =
        work.getWorkInfosByTagFlow(DailyGuidanceWorker::class.java.name).first().map { it.id }.toSet()

    private suspend fun awaitDailyWorker(previous: Set<java.util.UUID>) {
        withTimeout(20_000) {
            work.getWorkInfosByTagFlow(DailyGuidanceWorker::class.java.name).first { jobs ->
                jobs.any { it.id !in previous && it.state == WorkInfo.State.SUCCEEDED }
            }
        }
    }

    private suspend fun acceptNight(now: Instant) {
        val zone = ZoneId.systemDefault()
        val end = now.minusSeconds(300).truncatedTo(ChronoUnit.SECONDS)
        val start = end.minusSeconds(25_200)
        val source = WhoopRepository.WHOOP_SOURCE
        repo.upsertSleepSessions(listOf(SleepSession(source, start.epochSecond, end.epochSecond)))
        val night = Night(source, end.atZone(zone).toLocalDate(), start, end, 385.0, 480.0, null, null)
        RecommendationSnapshot.withMutation { RecommendationSnapshot.replace(app, listOf(night)) }
    }

    private suspend fun saveGoalWorkout(now: Instant, variant: Int) {
        GoalStore(WhoopDatabase.get(app)).create(1, now.minusSeconds(30), ZoneId.systemDefault())
        val row = WorkoutRow(
            WhoopRepository.WHOOP_SOURCE, now.epochSecond - 20, now.epochSecond - 10,
            if (variant == 1) "Running" else "Walking", "manual",
        )
        GoalProgressAlerts.saveNewWorkout(app, repo, row.deviceId, row) { repo.saveManualWorkout(row) }
    }

    private fun channels() = GuidanceNotificationChannels(app)
    private fun alerts() = manager.activeNotifications.filter { item ->
        item.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            GuidanceCategory.entries.any { it.channelId == item.notification.channelId }
    }
}