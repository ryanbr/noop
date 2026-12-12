package com.noop.analytics

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * One calendar day of energy balance. `net` is intake − burned: negative is a deficit.
 * Swift twin: `EnergyDay`.
 */
data class EnergyDay(val day: String, val burned: Double?, val intake: Double?) {
    val id: String get() = day
    val net: Double? get() = if (burned != null && intake != null) intake - burned else null
}

/**
 * Total net energy over a period and the body-mass change it implies (negative = loss).
 * Swift twin: `EnergySummary`.
 */
data class EnergySummary(val netKcal: Double, val countedDays: Int) {
    val kg: Double get() = netKcal / EnergyBalance.kcalPerKg
}

/**
 * Merges NOOP's daily burn with logged intake into one row per calendar day.
 * Swift twin: `EnergyBalance`.
 */
object EnergyBalance {
    /** The common rule of thumb for the energy in one kilogram of body fat. */
    const val kcalPerKg = 7_700.0

    /**
     * One [EnergyDay] per day in `from..to` (inclusive, "yyyy-MM-dd"), ascending. Intake takes the
     * primary series' value for a day and falls back to [fallbackIntake] only where the primary has none.
     * Swift twin: `EnergyBalance.days`.
     */
    fun days(
        burned: List<Pair<String, Double>>,
        intake: List<Pair<String, Double>>,
        fallbackIntake: List<Pair<String, Double>>,
        from: String,
        to: String,
    ): List<EnergyDay> {
        val burnedBy = burned.toMap()
        val intakeBy = fallbackIntake.toMap().toMutableMap()
        for ((day, value) in intake) intakeBy[day] = value
        return dayRange(from, to).map { EnergyDay(it, burnedBy[it], intakeBy[it]) }
    }

    /**
     * Net energy summed over days that have both values, leaving out [today] (still in progress).
     * Swift twin: `EnergyBalance.summary`.
     */
    fun summary(days: List<EnergyDay>, today: String): EnergySummary {
        val nets = days.filter { it.day != today }.mapNotNull { it.net }
        return EnergySummary(nets.sum(), nets.size)
    }

    /** Swift twin: `EnergyBalance.dayRange`. */
    private fun dayRange(from: String, to: String): List<String> {
        val fmt = DateTimeFormatter.ISO_LOCAL_DATE
        val (start, end) = try {
            LocalDate.parse(from, fmt) to LocalDate.parse(to, fmt)
        } catch (e: DateTimeParseException) {
            return emptyList()
        }
        val out = mutableListOf<String>()
        var cur = start
        while (!cur.isAfter(end)) {
            out.add(cur.format(fmt))
            cur = cur.plusDays(1)
        }
        return out
    }
}
