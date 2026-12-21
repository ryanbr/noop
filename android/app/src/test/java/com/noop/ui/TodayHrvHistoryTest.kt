package com.noop.ui

import com.noop.data.WhoopRepository
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TodayHrvHistoryTest {
    @Test
    fun calendarWindowRetainsMissingDaysAndExcludesOutsideValues() {
        fun reading(day: String, value: Double) = WhoopRepository.ResolvedMetricPoint(day, value, "my-whoop", "hrv")
        val first = reading("2026-12-11", 55.0)
        val last = reading("2026-12-17", 76.0)
        val history = hrvCalendarPoints(LocalDate.parse("2026-12-17"), listOf(
            last, reading("2026-12-10", 99.0), first, reading("2026-12-18", 88.0),
            reading("2026-12-13", Double.NaN), reading("2026-12-14", Double.POSITIVE_INFINITY),
        ))
        assertEquals(7, history.size)
        assertEquals(first, history.first())
        assertEquals(last, history.last())
        for (index in 1..5) assertNull(history[index])
    }

    @Test
    fun emptyWindowHasNoInventedObservations() {
        assertEquals(List(7) { null }, hrvCalendarPoints(LocalDate.parse("2026-12-17"), emptyList()))
    }
}
