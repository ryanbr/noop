package com.noop.notif

import android.content.Context
import android.content.Intent
import com.noop.data.TrackedWorkoutGoal
import com.noop.data.WorkoutGoal
import com.noop.data.WorkoutGoalInterval
import com.noop.data.WorkoutGoalTarget
import com.noop.data.WhoopRepository
import com.noop.data.WorkoutRow
import com.noop.data.weekAt
import com.noop.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GoalProgressDeliveryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val now = Instant.parse("2026-12-15T10:00:00Z")
    private val week = weekAt(now, ZoneId.of("Europe/Berlin"))
    private val start = week.start.toEpochMilli()
    private val first = workout(7_200)
    private val second = workout(3_600)
    private val goal = TrackedWorkoutGoal(
        WorkoutGoal(42, start, week.zone.id),
        listOf(WorkoutGoalTarget(42, start, 2)),
        listOf(WorkoutGoalInterval(42, start, null)),
    )

    @Test fun onlyARealNewRetainedContributionCanCrossTheTarget() {
        val candidate = crossing()
        assertEquals(GoalAlertTarget(42, start), candidate.target)
        assertEquals(start, candidate.weekStart)
        assertEquals(now.minusSeconds(1_800).plusSeconds(86_400), candidate.expiry)
        assertNull(GoalProgressAlerts.crossing(goal, listOf(first, second), listOf(first, second), GoalWorkoutEvidence(second), now))
        assertNull(GoalProgressAlerts.crossing(goal, listOf(first), listOf(first, second), GoalWorkoutEvidence(workout(600)), now))
        val next = goal.copy(targets = goal.targets + WorkoutGoalTarget(42, week.end.toEpochMilli(), 4))
        assertEquals(candidate, GoalProgressAlerts.crossing(next, listOf(first), listOf(first, second), GoalWorkoutEvidence(second), now))
    }

    @Test fun persistedCandidateSurvivesReopenAndReservationSuppressesAnotherPost() {
        val candidate = crossing()
        val prefs = app.getSharedPreferences("journal-test", Context.MODE_PRIVATE)
        val journal = GoalAlertJournal(prefs)
        assertTrue(journal.stage(candidate))
        val reopened = GoalAlertJournal(prefs)
        assertEquals(listOf(candidate.id), reopened.pendingIds())
        assertEquals(candidate, reopened.pending(candidate.id))
        assertTrue(reopened.reserve(candidate))
        val disk = File(app.applicationInfo.dataDir, "shared_prefs/journal-test.xml").readText()
        assertTrue(disk.contains("consumed.${candidate.target.token}"))
        assertFalse(disk.contains("pending.${candidate.id}"))

        val afterRestart = GoalAlertJournal(app.getSharedPreferences("journal-test", Context.MODE_PRIVATE))
        assertTrue(afterRestart.pendingIds().isEmpty())
        assertFalse(afterRestart.stage(candidate))
        assertFalse(afterRestart.reserve(candidate))
        assertFalse(afterRestart.stage(candidate.copy(weekStart = start - 604_800_000L)))
        assertTrue(afterRestart.stage(candidate.copy(weekStart = start + 604_800_000L)))
        assertTrue(afterRestart.stage(candidate.copy(target = candidate.target.copy(createdAt = start + 1))))
    }

    @Test fun rejectsRolledBackOrDeletedEvidenceAndPausedOrSupersededGoals() {
        val candidate = crossing()
        val isValid = GoalProgressAlerts::candidateHasRetainedEvidence
        assertTrue(isValid(candidate, goal, listOf(first, second), now))
        assertFalse(isValid(candidate, goal, listOf(first), now))
        assertFalse(isValid(candidate, goal, listOf(second), now))
        assertFalse(isValid(candidate, goal, listOf(first, second.copy(endTs = second.endTs + 1)), now))
        val paused = goal.copy(intervals = goal.intervals.map { it.copy(endedAt = now.toEpochMilli()) })
        val resumed = paused.copy(intervals = paused.intervals + WorkoutGoalInterval(42, now.toEpochMilli() + 1, null))
        assertFalse(isValid(candidate, paused, listOf(first, second), now))
        assertFalse(isValid(candidate, resumed, listOf(first, second), now.plusSeconds(60)))
        assertFalse(isValid(candidate, goal.copy(goal = goal.goal.copy(createdAt = start + 1)), listOf(first, second), now))
        assertFalse(isValid(candidate, goal, listOf(first, second), candidate.expiry))
    }

    @Test fun notificationTapIsExplicitAndIdentifiesOnlyTheCurrentGoalInstance() {
        val candidate = crossing()
        val tap = GoalProgressAlerts.tapIntent(app, candidate.target)
        assertEquals(MainActivity::class.java.name, tap.component?.className)
        assertTrue(tap.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertEquals(candidate.target, GoalProgressAlerts.readTap(tap))
        assertNull(tap.extras)
        assertNotEquals(tap.data, GoalProgressAlerts.tapIntent(app, candidate.target.copy(goalId = 43)).data)
        assertNull(GoalProgressAlerts.readTap(Intent(tap).setAction(Intent.ACTION_MAIN)))
        assertNull(GoalProgressAlerts.readTap(Intent(tap).setData(null)))
    }

    private fun crossing() = checkNotNull(
        GoalProgressAlerts.crossing(goal, listOf(first), listOf(first, second), GoalWorkoutEvidence(second), now),
    )

    private fun workout(ageSeconds: Long) = WorkoutRow(
        WhoopRepository.WHOOP_SOURCE, now.epochSecond - ageSeconds,
        now.epochSecond - ageSeconds + 1_800, "Running", "manual",
    )

}
