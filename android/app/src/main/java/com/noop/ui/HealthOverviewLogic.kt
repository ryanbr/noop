package com.noop.ui

import com.noop.R
import com.noop.analytics.Baselines
import com.noop.data.WhoopRepository.ResolvedMetricPoint

internal data class HealthVitalSummary(val reading: VitalReading?, val source: String?, val stale: Boolean)

internal fun healthVitalSummary(
    readings: List<VitalReading>,
    resolved: List<ResolvedMetricPoint>,
    date: String,
): HealthVitalSummary {
    val valid = readings.filter { it.value.isFinite() }
    val latest = Baselines.freshestCarried(valid.map { it.day to it }, date)?.second
    val source = latest?.let { reading ->
        if (reading.source == SPO2_CANDIDATE_ATTRIBUTION_SOURCE) reading.source
        else resolved.lastOrNull { it.day == reading.day && it.value == reading.value }?.source
    }
    return HealthVitalSummary(latest, source, latest == null && valid.any { it.day < date })
}

internal fun healthHydrationSource(manual: Double, imported: Double): Int = when {
    manual > 0 && imported > 0 -> R.string.health_overview_mixed_water
    imported > 0 -> R.string.today_source_health_connect
    manual > 0 -> R.string.health_overview_local_log
    else -> R.string.health_overview_no_intake
}
