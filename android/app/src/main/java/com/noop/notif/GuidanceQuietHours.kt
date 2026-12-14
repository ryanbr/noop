package com.noop.notif

import com.noop.alarm.SmartAlarmScheduler
import com.noop.alarm.SmartAlarmStore
import com.noop.alarm.WindDownStore
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Calendar
import java.util.TimeZone

internal enum class QuietHoursMode { Fixed, FollowSleepSchedule }

internal data class FixedQuietHours(val start: LocalTime, val end: LocalTime) {
    fun onWakeDate(date: LocalDate, zone: ZoneId): QuietInterval? {
        if (start == end) return null
        val startDate = if (start > end) date.minusDays(1) else date
        return quietInterval(startDate.atTime(start), date.atTime(end), zone)
    }
}

internal data class PlannedSleepSchedule(
    val sleepNeedMinutes: Int,
    val windDownEnabled: Boolean,
    val phoneAlarmEnabled: Boolean,
    val phoneWakeDays: Set<Int>,
    val phoneWindowMinutes: Int = 0,
    val wakeMinuteFor: (Int) -> Int,
) {
    fun wakeOn(date: LocalDate): LocalDateTime {
        val weekday = date.dayOfWeek.value % 7 + Calendar.SUNDAY
        return date.atStartOfDay().plusMinutes(wakeMinuteFor(weekday).toLong())
    }

    fun intervalOn(date: LocalDate, zone: ZoneId): QuietInterval? {
        val weekday = date.dayOfWeek.value % 7 + Calendar.SUNDAY
        val hasPlan = windDownEnabled || phoneAlarmEnabled &&
            (phoneWakeDays.isEmpty() || weekday in phoneWakeDays)
        if (!hasPlan) return null
        if (!windDownEnabled) {
            val deadline = Calendar.getInstance(TimeZone.getTimeZone(zone.id)).apply {
                clear()
                set(date.year, date.monthValue - 1, date.dayOfMonth, 12, 0)
            }
            SmartAlarmScheduler.setDeadlineOn(deadline, wakeMinuteFor(weekday), phoneWindowMinutes)
            val end = Instant.ofEpochMilli(deadline.timeInMillis).minusSeconds(phoneWindowMinutes * 60L)
            val bedtime = end.atZone(zone).toLocalDateTime().minusMinutes(sleepNeedMinutes.toLong())
                .atZone(zone).withEarlierOffsetAtOverlap().toInstant()
            return QuietInterval(bedtime, end).takeIf { bedtime < end }
        }
        val wake = wakeOn(date)
        return quietInterval(wake.minusMinutes(sleepNeedMinutes.toLong()), wake, zone)
    }
}

/** Read the existing stores at each reconciliation. Keeping a snapshot also pins the preview. */
internal fun plannedSleepSchedule(alarm: SmartAlarmStore, windDown: WindDownStore): PlannedSleepSchedule {
    val wakeMinutes = (Calendar.SUNDAY..Calendar.SATURDAY).associateWith(alarm::targetFor)
    return PlannedSleepSchedule(
        windDown.sleepNeedMinutes,
        windDown.enabled,
        alarm.enabled,
        alarm.weekdays,
        alarm.windowMinutes,
        wakeMinutes::getValue,
    )
}

internal data class QuietInterval(val start: Instant, val end: Instant) {
    operator fun contains(now: Instant): Boolean = now >= start && now < end
}

private fun quietInterval(start: LocalDateTime, end: LocalDateTime, zone: ZoneId): QuietInterval? {
    // Shift nonexistent wall times through the DST gap. Cover both occurrences of an ambiguous time.
    val startInstant = start.atZone(zone).withEarlierOffsetAtOverlap().toInstant()
    val endInstant = end.atZone(zone).withLaterOffsetAtOverlap().toInstant()
    return if (startInstant < endInstant) QuietInterval(startInstant, endInstant) else null
}

internal enum class QuietHoursSource { Fixed, Planned, FixedFallback, PlannedWithFixedFallback, Paused }

internal data class EffectiveQuietHours(
    val source: QuietHoursSource,
    val interval: QuietInterval?,
    val recheckAt: Instant? = null,
)

internal data class QuietHoursPolicy(
    val mode: QuietHoursMode,
    val fixed: FixedQuietHours?,
    val sleep: PlannedSleepSchedule,
) {
    /** One result supplies the dated preview, the delivery gate and its next boundary. */
    fun resolve(now: Instant, zone: ZoneId): EffectiveQuietHours {
        val today = now.atZone(zone).toLocalDate()
        val windows = (-1L..2L).map { offset -> onWakeDate(today.plusDays(offset), zone) }
        val merged = mergeIntervals(windows)
        val active = merged.firstOrNull { it.interval?.contains(now) == true }
        if (active != null) return active.copy(recheckAt = active.interval?.end)

        // A missing plan still owns the time before its nominal wake, so an unavailable night
        // cannot silently become an open delivery window just because the next night has a plan.
        val next = windows.firstOrNull { entry ->
            val end = entry.interval?.end ?: entry.recheckAt
            end != null && now < end
        }
        val nextInterval = next?.interval
        if (nextInterval != null) {
            return merged.first { nextInterval.start in checkNotNull(it.interval) }
        }
        return next ?: EffectiveQuietHours(QuietHoursSource.Paused, null)
    }

    private fun mergeIntervals(windows: List<EffectiveQuietHours>): List<EffectiveQuietHours> = buildList {
        for (window in windows.filter { it.interval != null }.sortedBy { it.interval?.start }) {
            val interval = checkNotNull(window.interval)
            val previous = lastOrNull()
            val previousInterval = previous?.interval
            if (previousInterval == null || interval.start > previousInterval.end) {
                add(window)
            } else {
                val source = if (previous.source == window.source) window.source
                    else QuietHoursSource.PlannedWithFixedFallback
                val combined = QuietInterval(previousInterval.start, maxOf(previousInterval.end, interval.end))
                this[lastIndex] = EffectiveQuietHours(source, combined, combined.start)
            }
        }
    }

    private fun onWakeDate(date: LocalDate, zone: ZoneId): EffectiveQuietHours {
        val fixedInterval = fixed?.onWakeDate(date, zone)
        if (mode == QuietHoursMode.Fixed) {
            return if (fixedInterval == null) EffectiveQuietHours(QuietHoursSource.Paused, null)
            else EffectiveQuietHours(QuietHoursSource.Fixed, fixedInterval, fixedInterval.start)
        }

        val planned = sleep.intervalOn(date, zone)
        if (planned != null) return EffectiveQuietHours(QuietHoursSource.Planned, planned, planned.start)
        if (fixedInterval != null) {
            return EffectiveQuietHours(QuietHoursSource.FixedFallback, fixedInterval, fixedInterval.start)
        }
        val wake = sleep.wakeOn(date).atZone(zone).withLaterOffsetAtOverlap().toInstant()
        return EffectiveQuietHours(QuietHoursSource.Paused, null, wake)
    }
}
