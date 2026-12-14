package com.noop.notif

import com.noop.analytics.recommendation.DailyRecommendations.Result
import com.noop.data.GoalProgress
import com.noop.data.GoalWeek
import com.noop.data.TrackedWorkoutGoal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

internal enum class GuidanceCategory(internal val opens: LocalTime, internal val closes: LocalTime) {
    GoalProgress(LocalTime.of(8, 0), LocalTime.of(21, 0)),
    DailyGuidance(LocalTime.of(7, 0), LocalTime.of(13, 0)),
}

internal sealed interface GuidanceEventKey {
    data class GoalWeekKey(val goalId: Long, val createdAt: Long, val weekStart: Instant) : GuidanceEventKey
    data class Day(val date: LocalDate) : GuidanceEventKey
    data class Night(val sourceId: String, val start: Instant) : GuidanceEventKey
}

internal data class GuidanceEvent(
    val category: GuidanceCategory,
    val keys: Set<GuidanceEventKey>,
    val occurredAt: Instant,
    val expiresAt: Instant,
)

internal fun goalCrossingEvent(
    goal: TrackedWorkoutGoal,
    week: GoalWeek,
    before: GoalProgress,
    after: GoalProgress,
    workoutEndedAt: Instant,
    savedAt: Instant,
    now: Instant,
): GuidanceEvent? {
    // The producer supplies before/after progress for one committed, qualifying new save.
    if (goal.paused || !after.open || !after.tracked || now < week.start || now >= week.end ||
        before.minimum != after.minimum || before.observed >= after.minimum ||
        after.observed < after.minimum || workoutEndedAt < week.start || workoutEndedAt > savedAt || savedAt > now
    ) return null
    val expiry = minOf(week.end, workoutEndedAt.plus(Duration.ofHours(24)))
    if (now >= expiry) return null
    return GuidanceEvent(
        GuidanceCategory.GoalProgress,
        setOf(GuidanceEventKey.GoalWeekKey(goal.goal.id, goal.goal.createdAt, week.start)),
        savedAt,
        expiry,
    )
}

internal fun dailyGuidanceEvent(
    result: Result,
    acceptedAt: Instant,
    now: Instant,
    zone: ZoneId,
): GuidanceEvent? {
    val night = when (result) {
        is Result.SleepOpportunity -> result.night
        is Result.ActivityCheckIn -> result.night
        Result.Insufficient, Result.NoMatch -> return null
    }
    val date = now.atZone(zone).toLocalDate()
    if (night.wakeDay != date || night.endedAt.atZone(zone).toLocalDate() != date ||
        night.endedAt > acceptedAt || acceptedAt > now || night.startedAt >= night.endedAt
    ) return null
    return GuidanceEvent(
        GuidanceCategory.DailyGuidance,
        setOf(GuidanceEventKey.Day(date), GuidanceEventKey.Night(night.sourceId, night.startedAt)),
        acceptedAt,
        date.plusDays(1).atStartOfDay(zone).toInstant(),
    )
}

internal sealed interface GuidanceDelivery {
    data object Skip : GuidanceDelivery
    data object Post : GuidanceDelivery
    data class Recheck(val at: Instant) : GuidanceDelivery
}

/** Pass a currently valid candidate, the category's delivery gate and the durable consumed keys. */
internal fun guidanceDelivery(
    event: GuidanceEvent?,
    enabledAndAllowed: Boolean,
    optedInSince: Instant?,
    consumed: Set<GuidanceEventKey>,
    quietHours: QuietHoursPolicy,
    now: Instant,
    zone: ZoneId,
): GuidanceDelivery {
    if (event == null || !enabledAndAllowed || optedInSince == null ||
        event.occurredAt <= optedInSince || event.occurredAt > now || event.expiresAt <= now ||
        event.keys.any { it in consumed }
    ) return GuidanceDelivery.Skip

    val local = now.atZone(zone)
    val today = local.toLocalDate()
    val end = today.atTime(event.category.closes).atZone(zone).toInstant()
    val deliveryDay = if (now >= end) today.plusDays(1) else today
    if (event.category == GuidanceCategory.DailyGuidance && GuidanceEventKey.Day(today) !in event.keys) {
        return GuidanceDelivery.Skip
    }

    val opening = deliveryDay.atTime(event.category.opens).atZone(zone).toInstant()
    var candidate = maxOf(now, opening)
    while (candidate < event.expiresAt) {
        val date = candidate.atZone(zone).toLocalDate()
        val close = date.atTime(event.category.closes).atZone(zone).toInstant()
        if (candidate >= close) {
            candidate = date.plusDays(1).atTime(event.category.opens).atZone(zone).toInstant()
            continue
        }
        val effective = quietHours.resolve(candidate, zone)
        val interval = effective.interval
        if (interval != null && candidate !in interval) {
            return if (candidate == now) GuidanceDelivery.Post else GuidanceDelivery.Recheck(candidate)
        }
        val boundary = effective.recheckAt ?: return GuidanceDelivery.Skip
        if (boundary <= candidate) return GuidanceDelivery.Skip
        val boundaryDate = boundary.atZone(zone).toLocalDate()
        candidate = maxOf(boundary, boundaryDate.atTime(event.category.opens).atZone(zone).toInstant())
    }
    return GuidanceDelivery.Skip
}
