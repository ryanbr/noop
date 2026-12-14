package com.noop.notif

import android.content.Context
import android.content.SharedPreferences
import com.noop.data.WorkoutRow
import org.json.JSONObject
import java.time.Instant

internal data class GoalAlertTarget(val goalId: Long, val createdAt: Long) {
    val token: String get() = "$goalId:$createdAt"

    companion object {
        fun parse(token: String?): GoalAlertTarget? {
            val parts = token?.split(':', limit = 2) ?: return null
            val id = parts.first().toLongOrNull()?.takeIf { it > 0 } ?: return null
            val created = parts.getOrNull(1)?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
            return GoalAlertTarget(id, created)
        }
    }
}

internal data class GoalWorkoutEvidence(
    val deviceId: String,
    val start: Long,
    val end: Long,
    val sport: String,
    val source: String,
) {
    constructor(row: WorkoutRow) : this(row.deviceId, row.startTs, row.endTs, row.sport, row.source)

    fun matches(row: WorkoutRow) = this == GoalWorkoutEvidence(row)
}

internal data class PendingGoalAlert(
    val target: GoalAlertTarget,
    val weekStart: Long,
    val savedAt: Instant,
    val expiry: Instant,
    val trackingStartedAt: Long,
    val minimum: Int,
    val workout: GoalWorkoutEvidence,
) {
    val id: String get() = "${target.token}:$weekStart"

    val event: GuidanceEvent get() = GuidanceEvent(
        GuidanceCategory.GoalProgress,
        setOf(GuidanceEventKey.GoalWeekKey(target.goalId, target.createdAt, Instant.ofEpochMilli(weekStart))),
        savedAt,
        expiry,
    )

    fun encode(): String = JSONObject()
        .put("goal", target.token)
        .put("week", weekStart)
        .put("saved", savedAt.toEpochMilli())
        .put("expiry", expiry.toEpochMilli())
        .put("tracking", trackingStartedAt)
        .put("minimum", minimum)
        .put("device", workout.deviceId)
        .put("start", workout.start)
        .put("end", workout.end)
        .put("sport", workout.sport)
        .put("source", workout.source)
        .toString()

    companion object {
        fun decode(encoded: String): PendingGoalAlert? = runCatching {
            val json = JSONObject(encoded)
            PendingGoalAlert(
                target = requireNotNull(GoalAlertTarget.parse(json.getString("goal"))),
                weekStart = json.getLong("week"),
                savedAt = Instant.ofEpochMilli(json.getLong("saved")),
                expiry = Instant.ofEpochMilli(json.getLong("expiry")),
                trackingStartedAt = json.getLong("tracking"),
                minimum = json.getInt("minimum"),
                workout = GoalWorkoutEvidence(
                    json.getString("device"), json.getLong("start"), json.getLong("end"),
                    json.getString("sport"), json.getString("source"),
                ),
            )
        }.getOrNull()
    }
}

/** Delivery state stays in the app sandbox and outside the app's backup format. */
internal class GoalAlertJournal(private val prefs: SharedPreferences) {
    fun pendingIds(): List<String> = prefs.all.keys.filter { it.startsWith(PENDING) }.map { it.removePrefix(PENDING) }

    fun pending(id: String): PendingGoalAlert? = prefs.getString(PENDING + id, null)?.let(PendingGoalAlert::decode)

    fun stage(candidate: PendingGoalAlert): Boolean {
        if (isConsumed(candidate)) return false
        return prefs.edit().putString(PENDING + candidate.id, candidate.encode()).commit()
    }

    fun discard(id: String) {
        prefs.edit().remove(PENDING + id).commit()
    }

    fun consumedWeek(candidate: PendingGoalAlert): Long =
        prefs.getLong(CONSUMED + candidate.target.token, Long.MIN_VALUE)

    fun restoreUnposted(candidate: PendingGoalAlert, previousWeek: Long): Boolean =
        prefs.edit().putString(PENDING + candidate.id, candidate.encode())
            .putLong(CONSUMED + candidate.target.token, previousWeek).commit()

    fun isConsumed(candidate: PendingGoalAlert): Boolean =
        consumedWeek(candidate) >= candidate.weekStart

    /** Persist the claim before posting. Ambiguous failures prefer a missed alert over a duplicate. */
    fun reserve(candidate: PendingGoalAlert): Boolean {
        if (isConsumed(candidate) || pending(candidate.id) != candidate) return false
        return prefs.edit().remove(PENDING + candidate.id)
            .putLong(CONSUMED + candidate.target.token, candidate.weekStart)
            .commit()
    }

    companion object {
        private const val PENDING = "pending."
        private const val CONSUMED = "consumed."

        fun from(context: Context) = GoalAlertJournal(
            context.applicationContext.getSharedPreferences("noop_goal_alert_delivery", Context.MODE_PRIVATE),
        )
    }
}
