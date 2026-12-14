package com.noop.notif

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContextWrapper
import android.content.res.Resources
import android.provider.Settings
import com.noop.alarm.SmartAlarmStore
import com.noop.alarm.WindDownStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GuidanceNotificationSettingsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val manager get() = checkNotNull(app.getSystemService(NotificationManager::class.java))
    // The repo's JVM tests skip Android resources. Keep channel registration real in the
    // shadow NotificationManager and supply only the localized labels through Resources.
    private val channelContext get() = object : ContextWrapper(app) {
        private val labels = object : Resources(app.assets, app.resources.displayMetrics, app.resources.configuration) {
            override fun getString(id: Int): String = id.toString()
        }

        override fun getResources(): Resources = labels
    }

    private val goal = GuidanceCategory.GoalProgress
    private val daily = GuidanceCategory.DailyGuidance
    private val now = Instant.parse("2026-12-13T23:00:00Z")

    @Test fun categoriesAreIndependentlyOffAndRememberTheirOwnOptIn() {
        val settings = GuidanceNotificationSettings.from(app)
        assertNull(settings.optedInAt(goal))
        assertNull(settings.optedInAt(daily))
        settings.setOptedIn(goal, true, now)
        settings.setOptedIn(goal, true, now.plusSeconds(5))
        assertEquals(now, GuidanceNotificationSettings.from(app).optedInAt(goal))
        assertNull(settings.optedInAt(daily))

        settings.setOptedIn(daily, true, now.plusSeconds(10))
        settings.setOptedIn(goal, false, now.plusSeconds(15))
        val reopened = GuidanceNotificationSettings.from(app)
        assertNull(reopened.optedInAt(goal))
        assertEquals(now.plusSeconds(10), reopened.optedInAt(daily))
    }

    @Test fun savedFixedHoursPersistAcrossModesAndFeedTheSharedPolicy() {
        val settings = GuidanceNotificationSettings.from(app)
        val phone = SmartAlarmStore.from(app)
        val windDown = WindDownStore.from(app)
        val zone = ZoneId.of("UTC")
        fun preview() = GuidanceNotificationSettings.from(app)
            .quietHours(plannedSleepSchedule(phone, windDown)).resolve(now, zone)

        assertEquals(QuietHoursMode.FollowSleepSchedule, settings.mode)
        assertNull(settings.fixedHours)
        assertEquals(QuietHoursSource.Paused, preview().source)
        val fixed = FixedQuietHours(LocalTime.of(22, 30), LocalTime.of(6, 45))
        settings.fixedHours = fixed
        assertEquals(QuietHoursSource.FixedFallback, preview().source)
        assertEquals(Instant.parse("2026-12-14T06:45:00Z"), preview().interval?.end)

        phone.targetOverrides = mapOf(Calendar.MONDAY to 210)
        windDown.enabled = true
        assertEquals(QuietHoursSource.Planned, preview().source)
        assertEquals(Instant.parse("2026-12-14T03:30:00Z"), preview().interval?.end)

        settings.mode = QuietHoursMode.Fixed
        assertEquals(fixed, GuidanceNotificationSettings.from(app).fixedHours)
        assertEquals(QuietHoursSource.Fixed, preview().source)
        assertEquals(Instant.parse("2026-12-14T06:45:00Z"), preview().interval?.end)

        settings.fixedHours = null
        assertEquals(QuietHoursSource.Paused, preview().source)
        settings.mode = QuietHoursMode.FollowSleepSchedule
        assertEquals(QuietHoursSource.Planned, preview().source)
    }

    @Test fun creatingAChannelPreservesOtherChannelsAndAnExistingImportance() {
        val channels = GuidanceNotificationChannels(channelContext)
        val legacy = NotificationChannel("noop_smart_alarm", "Legacy alarm", NotificationManager.IMPORTANCE_HIGH)
        manager.createNotificationChannel(legacy)
        manager.createNotificationChannel(NotificationChannel(daily.channelId, "Blocked", NotificationManager.IMPORTANCE_NONE))

        channels.ensure(goal)
        channels.ensure(daily)
        channels.ensure(goal)

        val created = manager.getNotificationChannel(goal.channelId)
        assertEquals(NotificationManager.IMPORTANCE_LOW, created.importance)
        assertEquals(goal.titleRes.toString(), created.name.toString())
        assertEquals(goal.descriptionRes.toString(), created.description)
        assertEquals(Notification.VISIBILITY_PRIVATE, created.lockscreenVisibility)
        assertFalse(created.canShowBadge())
        assertEquals(NotificationManager.IMPORTANCE_NONE, manager.getNotificationChannel(daily.channelId).importance)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(legacy.id).importance)
        assertEquals(setOf(goal.channelId, daily.channelId, legacy.id), manager.notificationChannels.map { it.id }.toSet())
    }

    @Test fun androidPermissionAndBlockingDoNotRewriteOptIns() {
        val settings = GuidanceNotificationSettings.from(app)
        val channels = GuidanceNotificationChannels(channelContext)
        settings.setOptedIn(goal, true, now)
        channels.ensure(goal)
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(GuidanceAndroidStatus.PermissionRequired, channels.status(goal))
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, channels.settingsIntent(goal, channels.status(goal)).action)
        assertEquals(now, settings.optedInAt(goal))

        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(false)
        assertEquals(GuidanceAndroidStatus.AppBlocked, channels.status(goal))
        shadowOf(manager).setNotificationsEnabled(true)
        assertEquals(GuidanceAndroidStatus.Available, channels.status(goal))
        manager.createNotificationChannel(NotificationChannel(daily.channelId, "Blocked", NotificationManager.IMPORTANCE_NONE))
        assertEquals(GuidanceAndroidStatus.ChannelBlocked, channels.status(daily))
        val intent = channels.settingsIntent(daily, channels.status(daily))
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, intent.action)
        assertEquals(daily.channelId, intent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertEquals(app.packageName, intent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertTrue(manager.activeNotifications.isEmpty())
    }
}
