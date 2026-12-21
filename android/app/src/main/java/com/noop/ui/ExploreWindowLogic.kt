package com.noop.ui

import java.time.LocalDate
import java.time.ZoneOffset

internal enum class ExploreRange(val days: Int?, val label: String, val windowName: String) {
    Week(7, "W", "week"),
    Month(30, "M", "month"),
    Quarter(90, "3M", "quarter"),
    Half(180, "6M", "6 months"),
    Year(365, "1Y", "year"),
    All(null, "ALL", "all time");

    val widening: List<ExploreRange> get() = entries.dropWhile { it != this }
}

internal data class SeriesPoint(val day: String, val value: Double, val source: String? = null)

internal data class ExploreWindow(val range: ExploreRange, val readings: List<SeriesPoint>)

internal fun List<SeriesPoint>.windowFor(range: ExploreRange, end: LocalDate): List<SeriesPoint> {
    val days = range.days ?: return filter { it.day <= end.toString() }
    val start = end.minusDays(days.toLong() - 1).toString()
    val through = end.toString()
    return filter { it.day in start..through }
}

internal fun resolveExploreWindow(series: List<SeriesPoint>, requested: ExploreRange, today: LocalDate): ExploreWindow {
    if (series.none { it.day <= today.toString() }) return ExploreWindow(requested, emptyList())
    for (range in requested.widening) {
        val readings = series.windowFor(range, today)
        if (readings.isNotEmpty()) return ExploreWindow(range, readings)
    }
    return ExploreWindow(ExploreRange.All, emptyList())
}

internal fun previousExploreWindow(series: List<SeriesPoint>, range: ExploreRange, today: LocalDate): List<SeriesPoint> {
    val days = range.days ?: return emptyList()
    return series.windowFor(range, today.minusDays(days.toLong()))
}

internal fun exploreTimestamps(readings: List<SeriesPoint>): List<Long>? =
    readings.map { reading ->
        runCatching { LocalDate.parse(reading.day).atStartOfDay().toEpochSecond(ZoneOffset.UTC) }.getOrNull()
            ?: return null
    }

internal fun exploreGapSegments(readings: List<SeriesPoint>): List<String>? {
    val times = exploreTimestamps(readings) ?: return null
    var segment = 0
    return times.mapIndexed { index, time ->
        if (index > 0 && time - times[index - 1] > 86_400L) segment++
        segment.toString()
    }
}

internal fun exploreChartDomain(range: ExploreRange, readings: List<SeriesPoint>, today: LocalDate): LongRange? {
    val days = range.days
    if (days != null) {
        return today.minusDays(days.toLong() - 1).toEpochDay() * 86_400L..today.toEpochDay() * 86_400L
    }
    val timestamps = exploreTimestamps(readings) ?: return null
    return if (timestamps.isEmpty()) null else timestamps.first()..timestamps.last()
}
