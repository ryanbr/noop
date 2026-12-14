package com.noop.notif

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import com.noop.NoopApplication
import com.noop.R
import com.noop.alarm.SmartAlarmStore
import com.noop.alarm.WindDownStore
import com.noop.data.RecommendationSnapshot
import com.noop.data.WhoopRepository
import com.noop.data.guidanceEvidence
import com.noop.ui.AppLanguagePrefs
import com.noop.ui.MainActivity
import com.noop.ui.logicalDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

internal class DailyGuidanceJournal(private val prefs: android.content.SharedPreferences) {
    private fun key(night: GuidanceEventKey.Night) = "night." + night.sourceId
    fun consumed(day: GuidanceEventKey.Day, night: GuidanceEventKey.Night): Boolean =
        day.date.toEpochDay() <= prefs.getLong("date", Long.MIN_VALUE) ||
            night.start.epochSecond <= prefs.getLong(key(night), Long.MIN_VALUE)

    data class Claim(val day: Long, val night: Long)

    fun previousClaim(night: GuidanceEventKey.Night) =
        Claim(prefs.getLong("date", Long.MIN_VALUE), prefs.getLong(key(night), Long.MIN_VALUE))

    fun restoreUnposted(night: GuidanceEventKey.Night, previous: Claim): Boolean =
        prefs.edit().putLong("date", previous.day).putLong(key(night), previous.night).commit()

    fun reserve(day: GuidanceEventKey.Day, night: GuidanceEventKey.Night): Boolean {
        if (consumed(day, night)) return false
        return prefs.edit().putLong("date", day.date.toEpochDay())
            .putLong(key(night), night.start.epochSecond).commit()
    }

    fun discardNight(night: GuidanceEventKey.Night) {
        if (night.start.epochSecond > prefs.getLong(key(night), Long.MIN_VALUE)) {
            prefs.edit().putLong(key(night), night.start.epochSecond).commit()
        }
    }
}

internal object DailyGuidanceAlerts {
    private const val WORK = "noop.daily-guidance"
    private const val ACTION_OPEN = "com.noop.action.OPEN_DAILY_GUIDANCE"
    private const val ID = 1
    private val category = GuidanceCategory.DailyGuidance
    private val gate = Mutex()

    fun allowedAtAcceptance(context: Context): Boolean = runCatching {
        GuidanceNotificationSettings.from(context).optedInAt(category) != null &&
            GuidanceNotificationChannels(context).status(category) == GuidanceAndroidStatus.Available
    }.getOrDefault(false)

    fun recheck(context: Context) {
        if (GuidanceNotificationSettings.from(context).optedInAt(category) == null) return
        runCatching { enqueue(context, ExistingWorkPolicy.REPLACE) }
            .onFailure { Log.w("DailyGuidanceAlerts", "Could not queue daily guidance") }
    }

    fun cancel(context: Context) {
        GuidanceWakeup.cancel(context, GuidanceWakeup.DAILY)
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        context.getSystemService(NotificationManager::class.java)?.cancel(WORK, ID)
    }

    private fun enqueue(context: Context, policy: ExistingWorkPolicy, delay: Long = 0) =
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK, policy,
            OneTimeWorkRequestBuilder<DailyGuidanceWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS).build(),
        )

    suspend fun run(app: NoopApplication) = withContext(Dispatchers.IO) {
        gate.withLock {
            RecommendationSnapshot.withMutation { evaluate(app) }
        }
    }

    private suspend fun evaluate(app: NoopApplication) {
        val prefs = GuidanceNotificationSettings.from(app)
        val optIn = prefs.optedInAt(category) ?: return
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val local = now.atZone(zone)
        if (local.toLocalTime() >= category.closes) return
        val source = app.deviceRegistry.activeDeviceId() ?: WhoopRepository.WHOOP_SOURCE
        val evidence = guidanceEvidence(app, app.repository, source).first()
        val acceptedAt = evidence.eligibleAcceptance(optIn, now) ?: return
        val day = logicalDay(local)
        if (day != local.toLocalDate()) {
            if (evidence.nights.any { it.wakeDay == local.toLocalDate() }) {
                defer(app, local.toLocalDate().atTime(category.opens).atZone(zone).toInstant())
            }
            return
        }
        val event = dailyGuidanceEvent(evidence.evaluate(now, zone, day), acceptedAt, now, zone) ?: return
        val night = event.keys.filterIsInstance<GuidanceEventKey.Night>().single()
        val date = GuidanceEventKey.Day(day)
        if (prefs.isDailyBaselineNight(night)) return
        val journal = DailyGuidanceJournal(app.getSharedPreferences("noop_daily_guidance_delivery", Context.MODE_PRIVATE))
        if (journal.consumed(date, night)) return

        val localized = AppLanguagePrefs.wrap(app)
        val channels = GuidanceNotificationChannels(localized)
        channels.ensure(category)
        if (channels.status(category) != GuidanceAndroidStatus.Available) {
            journal.discardNight(night)
            return
        }
        when (val decision = decision(app, prefs, event)) {
            is GuidanceDelivery.Recheck -> defer(app, decision.at)
            GuidanceDelivery.Skip -> Unit
            GuidanceDelivery.Post -> {
                val currentSource = app.deviceRegistry.activeDeviceId() ?: WhoopRepository.WHOOP_SOURCE
                if (currentSource != source || ZoneId.systemDefault() != zone) return
                val latest = guidanceEvidence(app, app.repository, source).first()
                val checkedAt = Instant.now()
                val latestEvent = dailyGuidanceEvent(latest.evaluate(checkedAt, zone, day), acceptedAt, checkedAt, zone)
                if (latestEvent != event) return
                GuidanceWakeup.cancel(app, GuidanceWakeup.DAILY)
                val previous = journal.previousClaim(night)
                if (!journal.reserve(date, night)) return
                withContext(NonCancellable) {
                    val pending = withContext(Dispatchers.Main.immediate) {
                        if (channels.status(category) != GuidanceAndroidStatus.Available ||
                            prefs.optedInAt(category) != optIn
                        ) null
                        else if (ZoneId.systemDefault() != zone) GuidanceDelivery.Recheck(Instant.now())
                        else when (val final = decision(app, prefs, event)) {
                            GuidanceDelivery.Post -> {
                                postGuidanceNotification(
                                    app, category, WORK, ID, category.titleRes,
                                    R.string.guidance_notifications_open_today, tapIntent(app),
                                    minOf(event.expiresAt, day.atTime(category.closes).atZone(zone).toInstant()),
                                )
                                null
                            }
                            else -> final
                        }
                    }
                    if (pending != null && journal.restoreUnposted(night, previous) && pending is GuidanceDelivery.Recheck) {
                        defer(app, pending.at)
                    }
                }
            }
        }
    }

    private fun decision(context: Context, prefs: GuidanceNotificationSettings, event: GuidanceEvent) =
        guidanceDelivery(
            event, true, prefs.optedInAt(category), emptySet(),
            prefs.quietHours(plannedSleepSchedule(SmartAlarmStore.from(context), WindDownStore.from(context))),
            Instant.now(), ZoneId.systemDefault(),
        )

    private suspend fun defer(context: Context, at: Instant) {
        val delay = Duration.between(Instant.now(), at).toMillis().coerceAtLeast(1L)
        GuidanceWakeup.schedule(context, GuidanceWakeup.DAILY, at)
        enqueue(context, ExistingWorkPolicy.APPEND_OR_REPLACE, delay).await()
    }

    fun tapIntent(context: Context) = Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN)
        .setData(Uri.parse("noop://daily-guidance"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun isTap(intent: Intent?): Boolean =
        intent?.action == ACTION_OPEN && intent.dataString == "noop://daily-guidance"
}

class DailyGuidanceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        DailyGuidanceAlerts.run(applicationContext as NoopApplication)
        Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        if (runAttemptCount < 3) Result.retry() else Result.success()
    }
}