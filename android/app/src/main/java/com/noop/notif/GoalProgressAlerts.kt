package com.noop.notif

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import com.noop.NoopApplication
import com.noop.R
import com.noop.alarm.SmartAlarmStore
import com.noop.alarm.WindDownStore
import com.noop.data.TrackedWorkoutGoal
import com.noop.data.WhoopDatabase
import com.noop.data.WhoopRepository
import com.noop.data.WorkoutRow
import com.noop.data.progress
import com.noop.data.weekAt
import com.noop.ui.AppLanguagePrefs
import com.noop.ui.MainActivity
import com.noop.ui.readSavedWorkoutHistory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

internal object GoalProgressAlerts {
    private val category = GuidanceCategory.GoalProgress
    private val gate = Mutex()
    private const val WORK_PREFIX = "noop.goal-progress."
    private const val NOTIFICATION_ID = 1
    internal const val INPUT_ID = "goal_alert_id"
    private const val ACTION_OPEN = "com.noop.action.OPEN_ALERT_GOAL"

    /** Only explicit new manual or tracked saves enter here. Edits and imports keep their own paths. */
    suspend fun saveNewWorkout(
        context: Context,
        repository: WhoopRepository,
        deviceId: String,
        row: WorkoutRow,
        write: suspend () -> Unit,
    ) {
        val prefs = GuidanceNotificationSettings.from(context)
        val optIn = prefs.optedInAt(category)
        if (optIn == null) {
            write()
            return
        }

        withContext(Dispatchers.IO) {
            gate.withLock {
                val db = WhoopDatabase.get(context)
                db.withTransaction {
                    val savedAt = Instant.ofEpochMilli(System.currentTimeMillis())
                    val evidence = GoalWorkoutEvidence(row)
                    val goals = attempt {
                        if (savedAt <= optIn || row.endTs <= row.startTs || row.endTs > savedAt.epochSecond ||
                            savedAt.epochSecond - row.endTs >= 86_400 ||
                            GuidanceNotificationChannels(context).status(category) != GuidanceAndroidStatus.Available ||
                            db.whoopDao().hasWorkoutKey(row.deviceId, row.startTs, row.sport)
                        ) emptyList() else db.workoutGoalDao().snapshot().filter { !it.paused }
                    }.orEmpty()
                    val before = if (goals.isEmpty()) null else attempt {
                        readSavedWorkoutHistory(repository, context, deviceId, savedAt.epochSecond)
                    }
                    write()
                    if (before != null) attempt {
                        val after = readSavedWorkoutHistory(repository, context, deviceId, savedAt.epochSecond)
                        val journal = GoalAlertJournal.from(context)
                        for (goal in goals) {
                            val candidate = crossing(goal, before, after, evidence, savedAt) ?: continue
                            // Hand off before the DB commits. An uncommitted/rolled-back row fails
                            // the worker's evidence check. The worker shares this process mutex.
                            if (journal.stage(candidate)) {
                                attempt {
                                    enqueue(context, candidate.id, ExistingWorkPolicy.REPLACE).await()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    internal fun crossing(
        goal: TrackedWorkoutGoal,
        before: List<WorkoutRow>,
        after: List<WorkoutRow>,
        workout: GoalWorkoutEvidence,
        savedAt: Instant,
    ): PendingGoalAlert? {
        if (after.none(workout::matches)) return null
        val week = weekAt(savedAt, ZoneId.of(goal.goal.zoneId))
        if (goal.targets.none { it.effectiveAt <= week.start.toEpochMilli() }) return null
        val active = goal.intervals.singleOrNull { it.endedAt == null } ?: return null
        val beforeProgress = goal.progress(week, savedAt, before)
        val afterProgress = goal.progress(week, savedAt, after)
        val event = goalCrossingEvent(goal, week, beforeProgress, afterProgress, Instant.ofEpochSecond(workout.end), savedAt, savedAt)
            ?: return null
        return PendingGoalAlert(
            GoalAlertTarget(goal.goal.id, goal.goal.createdAt), week.start.toEpochMilli(),
            savedAt, event.expiresAt, active.startedAt, afterProgress.minimum, workout,
        )
    }

    fun recheck(context: Context) {
        attempt {
            GoalAlertJournal.from(context).pendingIds().forEach {
                enqueue(context, it, ExistingWorkPolicy.REPLACE)
            }
        }
    }

    fun cancelDisplayed(context: Context) {
        attempt {
            val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
            manager.activeNotifications.filter { it.tag?.startsWith(WORK_PREFIX) == true }.forEach {
                manager.cancel(it.tag, it.id)
            }
        }
    }

    private fun enqueue(
        context: Context,
        id: String,
        policy: ExistingWorkPolicy,
        delayMs: Long = 0,
    ) = WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
        WORK_PREFIX + id,
        policy,
        OneTimeWorkRequestBuilder<GoalProgressWorker>()
            .setInputData(workDataOf(INPUT_ID to id))
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .build(),
    )

    suspend fun run(context: Context, id: String) = withContext(Dispatchers.IO) {
        gate.withLock {
            val journal = GoalAlertJournal.from(context)
            val candidate = journal.pending(id) ?: return@withLock
            val prefs = GuidanceNotificationSettings.from(context)
            val channels = GuidanceNotificationChannels(AppLanguagePrefs.wrap(context))
            if (prefs.optedInAt(category) != null) channels.ensure(category)
            val now = Instant.now()
            if (!mayDeliver(candidate, prefs, channels, now) || journal.isConsumed(candidate) ||
                !stillValid(context as NoopApplication, candidate, now)
            ) {
                GuidanceWakeup.cancel(context, GuidanceWakeup.GOAL_PREFIX + id)
                journal.discard(id)
                return@withLock
            }

            val decision = delivery(context, candidate, prefs)
            if (decision is GuidanceDelivery.Post) {
                GuidanceWakeup.cancel(context, GuidanceWakeup.GOAL_PREFIX + id)
                val previous = journal.consumedWeek(candidate)
                if (journal.reserve(candidate)) withContext(NonCancellable) {
                    val retryAt = withContext(Dispatchers.Main.immediate) {
                        // Only restore a claim when no notification call was attempted.
                        if (!mayDeliver(candidate, prefs, channels, Instant.now())) null
                        else when (val final = delivery(context, candidate, prefs)) {
                            GuidanceDelivery.Post -> {
                                post(context, candidate)
                                null
                            }
                            is GuidanceDelivery.Recheck -> final.at
                            GuidanceDelivery.Skip -> candidate.expiry
                        }
                    }
                    if (retryAt != null && journal.restoreUnposted(candidate, previous)) {
                        val delay = Duration.between(Instant.now(), retryAt).toMillis().coerceAtLeast(1L)
                        GuidanceWakeup.schedule(context, GuidanceWakeup.GOAL_PREFIX + id, retryAt)
                        enqueue(context, id, ExistingWorkPolicy.APPEND_OR_REPLACE, delay).await()
                    }
                }
            } else {
                // In the paused state, Settings/clock changes can reopen the delivery window.
                // Keep the candidate only until its existing expiry and wake once to clean it up.
                val recheck = (decision as? GuidanceDelivery.Recheck)?.at
                val delayMs = Duration.between(Instant.now(), recheck ?: candidate.expiry).toMillis().coerceAtLeast(1L)
                if (recheck == null) GuidanceWakeup.cancel(context, GuidanceWakeup.GOAL_PREFIX + id)
                else GuidanceWakeup.schedule(context, GuidanceWakeup.GOAL_PREFIX + id, recheck)
                enqueue(context, id, ExistingWorkPolicy.APPEND_OR_REPLACE, delayMs).await()
            }
        }
    }

    private fun mayDeliver(
        candidate: PendingGoalAlert,
        prefs: GuidanceNotificationSettings,
        channels: GuidanceNotificationChannels,
        now: Instant,
    ): Boolean {
        val optedInAt = prefs.optedInAt(category) ?: return false
        return candidate.savedAt > optedInAt && candidate.savedAt <= now && now < candidate.expiry &&
            channels.status(category) == GuidanceAndroidStatus.Available
    }

    private fun delivery(
        context: Context,
        candidate: PendingGoalAlert,
        prefs: GuidanceNotificationSettings,
    ): GuidanceDelivery = guidanceDelivery(
        candidate.event, true, prefs.optedInAt(category), emptySet(),
        prefs.quietHours(plannedSleepSchedule(SmartAlarmStore.from(context), WindDownStore.from(context))),
        Instant.now(), ZoneId.systemDefault(),
    )

    private suspend fun stillValid(app: NoopApplication, candidate: PendingGoalAlert, now: Instant): Boolean {
        val db = WhoopDatabase.get(app)
        return db.withTransaction {
            val goal = db.workoutGoalDao().tracked(candidate.target.goalId) ?: return@withTransaction false
            if (goal.goal.createdAt != candidate.target.createdAt || goal.paused) return@withTransaction false
            val device = app.deviceRegistry.activeDeviceId() ?: WhoopRepository.WHOOP_SOURCE
            val rows = readSavedWorkoutHistory(app.repository, app, device, now.epochSecond)
            candidateHasRetainedEvidence(candidate, goal, rows, now)
        }
    }

    internal fun candidateHasRetainedEvidence(
        candidate: PendingGoalAlert,
        goal: TrackedWorkoutGoal,
        rows: List<WorkoutRow>,
        now: Instant,
    ): Boolean {
        val week = weekAt(now, ZoneId.of(goal.goal.zoneId))
        if (now >= candidate.expiry || week.start.toEpochMilli() != candidate.weekStart ||
            goal.goal.id != candidate.target.goalId || goal.goal.createdAt != candidate.target.createdAt ||
            goal.intervals.none { it.endedAt == null && it.startedAt == candidate.trackingStartedAt } ||
            goal.targets.none { it.effectiveAt <= candidate.weekStart } || rows.none(candidate.workout::matches)
        ) return false
        val progress = goal.progress(week, now, rows)
        return progress.minimum == candidate.minimum && progress.observed >= progress.minimum
    }

    internal fun tapIntent(context: Context, target: GoalAlertTarget): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN)
            .setData(Uri.Builder().scheme("noop").authority("goal-alert").appendPath(target.token).build())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    internal fun readTap(intent: Intent?): GoalAlertTarget? {
        val uri = intent?.data ?: return null
        if (intent.action != ACTION_OPEN || uri.scheme != "noop" || uri.authority != "goal-alert" ||
            uri.pathSegments.size != 1
        ) return null
        return GoalAlertTarget.parse(uri.lastPathSegment)
    }

    private fun post(context: Context, candidate: PendingGoalAlert) {
        attempt {
            postGuidanceNotification(
                context, category, WORK_PREFIX + candidate.id, NOTIFICATION_ID,
                R.string.guidance_notifications_goal_reached, R.string.guidance_notifications_open_goal,
                tapIntent(context, candidate.target), candidate.expiry,
            )
        }
    }

    private inline fun <T> attempt(action: () -> T): T? = try {
        action()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Log.w("GoalProgressAlerts", "Could not reconcile a local goal alert")
        null
    }
}

class GoalProgressWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(GoalProgressAlerts.INPUT_ID) ?: return Result.success()
        return try {
            GoalProgressAlerts.run(applicationContext, id)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.success()
        }
    }
}

class GoalProgressClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                GuidanceWakeup.restore(context)
                GoalProgressAlerts.recheck(context)
                DailyGuidanceAlerts.recheck(context)
            }
        }
    }
}
