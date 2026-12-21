package com.noop.ui

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class ExploreWindowTest {
    private val today = LocalDate.of(2026, 12, 17)

    @Test
    fun sparseWeekWidensOnlyToSmallestCalendarWindowContainingAReading() {
        val older = SeriesPoint("2026-10-10", 20.0, "apple-health")
        val recent = SeriesPoint("2026-12-04", 40.0, "health-connect")
        val series = listOf(older, recent)
        val result = resolveExploreWindow(series, ExploreRange.Week, today)
        assertEquals(ExploreRange.Month, result.range)
        assertEquals(listOf(recent), result.readings)
        assertEquals(ExploreWindow(ExploreRange.Month, listOf(recent)), resolveExploreWindow(series, ExploreRange.Month, today))
    }

    @Test
    fun oneReadingKeepsRequestedWindowAndPriorPeriodIsCalendarBounded() {
        val recent = SeriesPoint("2026-12-11", 40.0)
        val previous = SeriesPoint("2026-12-08", 30.0)
        val outside = SeriesPoint("2026-11-20", 20.0)
        val series = listOf(outside, previous, recent)
        assertEquals(ExploreWindow(ExploreRange.Week, listOf(recent)), resolveExploreWindow(series, ExploreRange.Week, today))
        assertEquals(listOf(previous), previousExploreWindow(series, ExploreRange.Week, today))
        assertEquals(emptyList<SeriesPoint>(), previousExploreWindow(series, ExploreRange.All, today))
    }

    @Test
    fun emptySeriesKeepsRequestedWindowAndOldHistoryFallsBackToAll() {
        assertEquals(ExploreWindow(ExploreRange.Week, emptyList()), resolveExploreWindow(emptyList(), ExploreRange.Week, today))
        val old = SeriesPoint("2024-12-01", 20.0)
        assertEquals(ExploreWindow(ExploreRange.All, listOf(old)), resolveExploreWindow(listOf(old), ExploreRange.Week, today))
        val future = SeriesPoint("2026-12-18", 30.0)
        assertEquals(ExploreWindow(ExploreRange.Week, emptyList()), resolveExploreWindow(listOf(future), ExploreRange.Week, today))
        assertEquals(listOf(old), resolveExploreWindow(listOf(old, future), ExploreRange.All, today).readings)
    }

    @Test
    fun gapsBreakSegmentsWithoutDiscardingReadingsOrProvenance() {
        val series = listOf(
            SeriesPoint("2026-12-01", 20.0, "apple-health"),
            SeriesPoint("2026-12-02", 30.0, "health-connect"),
            SeriesPoint("2026-12-05", 40.0, "apple-health"),
        )
        assertEquals(listOf("0", "0", "1"), exploreGapSegments(series))
        assertEquals(listOf(86_400L, 3 * 86_400L), exploreTimestamps(series)!!.zipWithNext { a, b -> b - a })
    }

    @Test
    fun calendarDomainLeavesBlankDaysAtBothEdges() {
        val series = listOf(SeriesPoint("2026-12-12", 20.0), SeriesPoint("2026-12-15", 30.0))
        val domain = exploreChartDomain(ExploreRange.Week, series, today)
        assertEquals(listOf(1f / 6f, 4f / 6f), xFractions(series.size, exploreTimestamps(series), domain))
    }
}
