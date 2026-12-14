package com.noop.notif

import com.noop.analytics.recommendation.DailyRecommendations.Night
import com.noop.analytics.recommendation.DailyRecommendations.Result
import com.noop.data.GoalProgress
import com.noop.data.GoalResult
import com.noop.data.TrackedWorkoutGoal
import com.noop.data.WorkoutGoal
import com.noop.data.WorkoutGoalInterval
import com.noop.data.weekAt
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

class GuidanceNotificationPolicyTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-14T08:30:00Z")
    private val week = weekAt(now, zone)
    private val enrolled = week.start
    private val night = Night("source", now.atZone(zone).toLocalDate(), week.start, now.minusSeconds(3600),
        420.0, 480.0, null, null)
    private val quiet = QuietHoursPolicy(
        QuietHoursMode.Fixed,
        FixedQuietHours(LocalTime.of(23, 0), LocalTime.of(9, 0)),
        PlannedSleepSchedule(480, false, false, emptySet()) { 390 },
    )

    @Test fun goalEligibilityUsesCrossingAndExpiresAtTheEarlierBound() {
        val goal = TrackedWorkoutGoal(
            WorkoutGoal(1, week.start.toEpochMilli(), zone.id), emptyList(),
            listOf(WorkoutGoalInterval(1, week.start.toEpochMilli(), null)),
        )
        val before = GoalProgress(2, 1, GoalResult.Open, false, true, true)
        val after = before.copy(observed = 2)
        val ended = now.minusSeconds(120)
        val event = checkNotNull(goalCrossingEvent(goal, week, before, after, ended, now, now))
        assertEquals(ended.plusSeconds(86400), event.expiresAt)
        assertNull(goalCrossingEvent(goal, week, after, after, ended, now, now))
        assertNull(goalCrossingEvent(goal.copy(intervals = emptyList()), week, before, after, ended, now, now))
        assertNull(goalCrossingEvent(goal, week, before, after, ended, now, now.plusSeconds(86400)))
        val lastMinute = week.end.minusSeconds(60)
        assertEquals(week.end, goalCrossingEvent(goal, week, before, after, lastMinute, lastMinute, lastMinute)?.expiresAt)
    }

    @Test fun guidanceDefersUntilWakeAndRechecksOptInPermissionAndStableKeys() {
        val event = checkNotNull(dailyGuidanceEvent(Result.SleepOpportunity(night), now, now, zone))
        val wake = Instant.parse("2026-12-14T09:00:00Z")
        assertEquals(GuidanceDelivery.Recheck(wake), guidanceDelivery(event, true, enrolled, emptySet(), quiet, now, zone))
        assertEquals(GuidanceDelivery.Post, guidanceDelivery(event, true, enrolled, emptySet(), quiet, wake, zone))
        assertEquals(GuidanceDelivery.Skip, guidanceDelivery(event, false, enrolled, emptySet(), quiet, wake, zone))
        assertEquals(GuidanceDelivery.Skip, guidanceDelivery(event, true, now, emptySet(), quiet, wake, zone))
        for (key in event.keys) {
            assertEquals(GuidanceDelivery.Skip, guidanceDelivery(event, true, enrolled, setOf(key), quiet, wake, zone))
        }
        assertEquals(GuidanceDelivery.Skip, guidanceDelivery(event, true, enrolled, emptySet(), quiet,
            Instant.parse("2026-12-14T13:00:00Z"), zone))
    }

    @Test fun missingStaleAndFutureGuidanceAreIneligible() {
        assertNull(dailyGuidanceEvent(Result.Insufficient, now, now, zone))
        assertNull(dailyGuidanceEvent(Result.NoMatch, now, now, zone))
        assertNull(dailyGuidanceEvent(Result.SleepOpportunity(night), now, now.plusSeconds(86400), zone))
        assertNull(dailyGuidanceEvent(Result.SleepOpportunity(night.copy(endedAt = now.plusSeconds(1))), now, now, zone))
    }
}
