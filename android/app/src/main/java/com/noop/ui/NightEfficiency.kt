package com.noop.ui

import com.noop.data.DailyMetric

/** Display-only efficiency: session, matching day, then reconstructed stages. Swift: nightEfficiencyPct. */
internal fun nightEfficiencyPct(
    sessionEfficiency: Double?, dayEfficiency: Double?, asleep: Double, timeInBed: Double,
): Double? {
    val stored = sessionEfficiency ?: dayEfficiency
    if (stored != null) return if (stored <= 1.0) stored * 100.0 else stored
    if (timeInBed <= 0.0) return null
    return minOf(100.0, asleep / timeInBed * 100.0)
}

/**
 * The selected night's matching wake-day efficiency from [days], resolved on the same local wake day
 * key Swift uses in `Night.efficiencyPct(days:)`. Null when there is no night or no matching row.
 */
internal fun wakeDayEfficiency(night: HeroNight?, days: List<DailyMetric>): Double? {
    val n = night ?: return null
    val wakeDay = localDayString(n.session.endTs)
    return days.lastOrNull { it.day == wakeDay }?.efficiency
}
