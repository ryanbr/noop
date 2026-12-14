package com.noop.notif

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.noop.NoopApplication
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A local inexact wake-up supplements deferred WorkManager jobs after device idle. */
internal object GuidanceWakeup {
    private const val PREFS = "noop_guidance_wakeups"
    const val DAILY = "daily"
    const val GOAL_PREFIX = "goal:"

    @Synchronized
    fun schedule(context: Context, key: String, at: Instant) {
        val time = at.toEpochMilli()
        if (prefs(context).edit().putLong(key, time).commit()) arm(context, key, time)
    }

    @Synchronized
    fun cancel(context: Context, key: String) {
        prefs(context).edit().remove(key).commit()
        bestEffort {
            context.getSystemService(AlarmManager::class.java)?.cancel(operation(context, key))
        }
    }

    @Synchronized
    fun restore(context: Context) {
        for ((key, time) in prefs(context).all) {
            if (time is Long) arm(context, key, time)
        }
    }

    @Synchronized
    fun takeDue(context: Context, key: String): Boolean {
        val time = prefs(context).getLong(key, Long.MAX_VALUE)
        if (time > System.currentTimeMillis()) return false
        return prefs(context).edit().remove(key).commit()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun arm(context: Context, key: String, time: Long) {
        bestEffort {
            context.getSystemService(AlarmManager::class.java)?.set(
                AlarmManager.RTC_WAKEUP, time, operation(context, key),
            )
        }
    }

    private inline fun bestEffort(action: () -> Unit) {
        try {
            action()
        } catch (_: RuntimeException) {
            Log.w("GuidanceWakeup", "Could not update the inexact alarm; WorkManager remains scheduled")
        }
    }

    private fun operation(context: Context, key: String): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, GuidanceWakeupReceiver::class.java)
            .setData(Uri.Builder().scheme("noop").authority("guidance-wakeup").appendPath(key).build()),
        PendingIntent.FLAG_IMMUTABLE,
    )
}

class GuidanceWakeupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as NoopApplication
        val key = intent.data?.lastPathSegment ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000) {
                    if (!GuidanceWakeup.takeDue(app, key)) return@withTimeoutOrNull
                    when {
                        key == GuidanceWakeup.DAILY -> DailyGuidanceAlerts.run(app)
                        key.startsWith(GuidanceWakeup.GOAL_PREFIX) ->
                            GoalProgressAlerts.run(app, key.removePrefix(GuidanceWakeup.GOAL_PREFIX))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("GuidanceWakeup", "Delivery check failed; WorkManager can retry", error)
            } finally {
                pending.finish()
            }
        }
    }
}
