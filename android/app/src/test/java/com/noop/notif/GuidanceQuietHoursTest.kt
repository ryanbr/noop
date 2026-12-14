package com.noop.notif

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Calendar

class GuidanceQuietHoursTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val fixed = FixedQuietHours(LocalTime.of(23, 0), LocalTime.of(7, 0))
    private fun policy(wind: Boolean, alarm: Boolean, fallback: FixedQuietHours? = null) =
        QuietHoursPolicy(
            QuietHoursMode.FollowSleepSchedule,
            fallback,
            PlannedSleepSchedule(480, wind, alarm, setOf(Calendar.MONDAY)) { weekday ->
                if (weekday == Calendar.MONDAY) 210 else 390
            },
        )

    @Test fun mondayOverrideStartsSundayAndUsesExclusiveWakeBoundary() {
        val rules = policy(wind = true, alarm = false)
        val start = Instant.parse("2026-12-13T18:30:00Z")
        val end = Instant.parse("2026-12-14T02:30:00Z")
        val before = rules.resolve(start.minusSeconds(1), berlin)
        assertEquals(QuietInterval(start, end), before.interval)
        assertFalse(start.minusSeconds(1) in checkNotNull(before.interval))
        assertTrue(start in checkNotNull(rules.resolve(start, berlin).interval))
        assertEquals(QuietInterval(start, end), rules.resolve(Instant.parse("2026-12-14T00:00:00Z"), berlin).interval)
        assertFalse(end in checkNotNull(rules.resolve(end, berlin).interval))
    }

    @Test fun phoneWeekdaysUseFallbackOrPauseAndFixedModeWorksIndependently() {
        val tuesday = Instant.parse("2026-12-15T02:00:00Z")
        assertEquals(QuietHoursSource.Paused, policy(false, true).resolve(tuesday, berlin).source)
        val follow = policy(false, true, fixed)
        assertEquals(QuietHoursSource.FixedFallback, follow.resolve(tuesday, berlin).source)
        val monday = Instant.parse("2026-12-14T02:00:00Z")
        assertEquals(QuietHoursSource.Planned, follow.resolve(monday, berlin).source)
        assertEquals(QuietHoursSource.Fixed, follow.copy(mode = QuietHoursMode.Fixed).resolve(monday, berlin).source)
        assertEquals(QuietHoursSource.Paused, policy(false, false).resolve(monday, berlin).source)
        assertEquals(QuietHoursSource.Paused, follow.copy(
            mode = QuietHoursMode.Fixed,
            fixed = FixedQuietHours(LocalTime.NOON, LocalTime.NOON),
        ).resolve(monday, berlin).source)
    }

    @Test fun scheduleAndZoneAreResolvedAgainUsingCurrentInputs() {
        val now = Instant.parse("2026-12-13T19:00:00Z")
        val rules = policy(true, false)
        assertTrue(now in checkNotNull(rules.resolve(now, berlin).interval))
        val moved = rules.copy(sleep = rules.sleep.copy(wakeMinuteFor = { 450 }))
        assertFalse(now in checkNotNull(moved.resolve(now, berlin).interval))
        assertFalse(now in checkNotNull(rules.resolve(now, ZoneId.of("UTC")).interval))
    }

    @Test fun overlappingPlannedAndFallbackIntervalsHaveOnePreviewAcrossMidnight() {
        val rules = policy(false, true, FixedQuietHours(LocalTime.of(18, 0), LocalTime.of(23, 0)))
        val plannedEnd = Instant.parse("2026-12-14T02:30:00Z")
        val expected = QuietInterval(Instant.parse("2026-12-13T17:00:00Z"), plannedEnd)
        for (instant in listOf("2026-12-13T18:00:00Z", "2026-12-14T01:00:00Z")) {
            val effective = rules.resolve(Instant.parse(instant), berlin)
            assertEquals(QuietHoursSource.PlannedWithFixedFallback, effective.source)
            assertEquals(expected, effective.interval)
            assertEquals(plannedEnd, effective.recheckAt)
        }
    }

    @Test fun phoneOnlyUsesTheDeadlineWeekdayWhenTheWakeWindowStartsTheNightBefore() {
        val phone = PlannedSleepSchedule(480, false, true, setOf(Calendar.MONDAY), 30) { 23 * 60 + 50 }
        val rules = QuietHoursPolicy(QuietHoursMode.FollowSleepSchedule, null, phone)
        val effective = rules.resolve(Instant.parse("2026-12-13T21:00:00Z"), berlin)
        assertEquals(QuietHoursSource.Planned, effective.source)
        assertEquals(
            QuietInterval(Instant.parse("2026-12-13T14:50:00Z"), Instant.parse("2026-12-13T22:50:00Z")),
            effective.interval,
        )
    }

    @Test fun sameDayFixedHoursCoverBothOccurrencesOfAnAmbiguousTime() {
        val rules = policy(false, false).copy(
            mode = QuietHoursMode.Fixed,
            fixed = FixedQuietHours(LocalTime.of(2, 15), LocalTime.of(2, 45)),
        )
        val now = Instant.parse("2026-10-25T01:20:00Z")
        assertEquals(
            QuietInterval(Instant.parse("2026-10-25T00:15:00Z"), Instant.parse("2026-10-25T01:45:00Z")),
            rules.resolve(now, berlin).interval,
        )
        val spring = Instant.parse("2026-03-29T01:20:00Z")
        assertTrue(spring in checkNotNull(rules.resolve(spring, berlin).interval))
    }
}
