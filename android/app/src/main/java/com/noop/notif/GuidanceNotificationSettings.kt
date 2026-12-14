package com.noop.notif

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import com.noop.R
import java.time.Instant
import java.time.LocalTime

internal class GuidanceNotificationSettings(private val prefs: SharedPreferences) {
    fun optedInAt(category: GuidanceCategory): Instant? {
        val key = "opted_in." + category.channelId
        return if (prefs.contains(key)) Instant.ofEpochMilli(prefs.getLong(key, 0L)) else null
    }

    fun setOptedIn(
        category: GuidanceCategory,
        enabled: Boolean,
        now: Instant,
        dailyBaseline: Set<String> = emptySet(),
    ) {
        val key = "opted_in." + category.channelId
        if (enabled == prefs.contains(key)) return
        prefs.edit().apply {
            if (enabled) putLong(key, now.toEpochMilli()) else remove(key)
            if (category == GuidanceCategory.DailyGuidance) putStringSet("daily_baseline", dailyBaseline)
        }.apply()
    }

    fun isDailyBaselineNight(night: GuidanceEventKey.Night): Boolean =
        dailyNightToken(night.sourceId, night.start) in prefs.getStringSet("daily_baseline", emptySet()).orEmpty()

    var mode: QuietHoursMode
        get() = QuietHoursMode.entries.firstOrNull { it.name == prefs.getString("quiet_mode", null) }
            ?: QuietHoursMode.FollowSleepSchedule
        set(value) = prefs.edit().putString("quiet_mode", value.name).apply()

    var fixedHours: FixedQuietHours?
        get() {
            val start = prefs.getInt("fixed_start", -1)
            val end = prefs.getInt("fixed_end", -1)
            if (start !in 0 until 1440 || end !in 0 until 1440 || start == end) return null
            return FixedQuietHours(LocalTime.ofSecondOfDay(start * 60L), LocalTime.ofSecondOfDay(end * 60L))
        }
        set(value) {
            val editor = prefs.edit()
            if (value == null) {
                editor.remove("fixed_start").remove("fixed_end")
            } else {
                val start = value.start.toSecondOfDay() / 60
                val end = value.end.toSecondOfDay() / 60
                require(start != end)
                editor.putInt("fixed_start", start).putInt("fixed_end", end)
            }
            editor.apply()
        }

    var requestedPermission: Boolean
        get() = prefs.getBoolean("requested_permission", false)
        set(value) = prefs.edit().putBoolean("requested_permission", value).apply()

    fun quietHours(sleep: PlannedSleepSchedule): QuietHoursPolicy = QuietHoursPolicy(mode, fixedHours, sleep)

    companion object {
        fun from(context: Context) = GuidanceNotificationSettings(
            context.applicationContext.getSharedPreferences("noop_guidance_notifications", Context.MODE_PRIVATE),
        )
    }
}

internal fun dailyNightToken(source: String, start: Instant): String = "$source|${start.epochSecond}"

internal val GuidanceCategory.channelId: String
    get() = when (this) {
        GuidanceCategory.GoalProgress -> "noop_goal_progress"
        GuidanceCategory.DailyGuidance -> "noop_daily_guidance"
    }

@get:StringRes
internal val GuidanceCategory.titleRes: Int
    get() = when (this) {
        GuidanceCategory.GoalProgress -> R.string.guidance_notifications_goal
        GuidanceCategory.DailyGuidance -> R.string.guidance_notifications_daily
    }

@get:StringRes
internal val GuidanceCategory.descriptionRes: Int
    get() = when (this) {
        GuidanceCategory.GoalProgress -> R.string.guidance_notifications_goal_detail
        GuidanceCategory.DailyGuidance -> R.string.guidance_notifications_daily_detail
    }

internal enum class GuidanceAndroidStatus { PermissionRequired, AppBlocked, ChannelBlocked, Available }

internal class GuidanceNotificationChannels(private val context: Context) {
    private val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))

    fun ensure(category: GuidanceCategory) {
        if (manager.getNotificationChannel(category.channelId) != null) return
        val channel = NotificationChannel(
            category.channelId,
            context.getString(category.titleRes),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(category.descriptionRes)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    fun status(category: GuidanceCategory): GuidanceAndroidStatus = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED -> GuidanceAndroidStatus.PermissionRequired
        !manager.areNotificationsEnabled() -> GuidanceAndroidStatus.AppBlocked
        manager.getNotificationChannel(category.channelId)?.importance == NotificationManager.IMPORTANCE_NONE ->
            GuidanceAndroidStatus.ChannelBlocked
        else -> GuidanceAndroidStatus.Available
    }

    fun settingsIntent(category: GuidanceCategory, status: GuidanceAndroidStatus): Intent {
        val channelSettings = status == GuidanceAndroidStatus.Available || status == GuidanceAndroidStatus.ChannelBlocked
        return Intent(
            if (channelSettings) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS,
        ).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).apply {
            if (channelSettings) putExtra(Settings.EXTRA_CHANNEL_ID, category.channelId)
        }
    }
}
