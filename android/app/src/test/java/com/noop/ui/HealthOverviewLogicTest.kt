package com.noop.ui

import com.noop.R
import com.noop.data.WhoopRepository.ResolvedMetricPoint
import org.junit.Assert.*
import org.junit.Test

class HealthOverviewLogicTest {
    private val date = "2026-12-20"
    private val reading = VitalReading("2026-12-19", 42.0, "merged-row")

    @Test fun matchingFieldSourceMustMatchDayAndValue() {
        val correct = ResolvedMetricPoint(reading.day, reading.value, "actual-field", "hrv")
        assertEquals("actual-field", healthVitalSummary(listOf(reading), listOf(correct), date).source)
        assertNull(healthVitalSummary(listOf(reading), listOf(correct.copy(value = 43.0)), date).source)
        assertNull(healthVitalSummary(listOf(reading), listOf(correct.copy(day = date)), date).source)
        assertNull(healthVitalSummary(listOf(reading), emptyList(), date).source)
    }

    @Test fun statesSeparateFreshStaleAndMissing() {
        assertEquals(reading, healthVitalSummary(listOf(reading), emptyList(), date).reading)
        val stale = healthVitalSummary(listOf(reading.copy(day = "2026-11-01")), emptyList(), date)
        assertTrue(stale.stale)
        assertNull(stale.reading)
        assertFalse(healthVitalSummary(emptyList(), emptyList(), date).stale)
        assertFalse(healthVitalSummary(listOf(reading.copy(value = Double.NaN)), emptyList(), date).stale)
    }

    @Test fun candidateKeepsItsUnverifiedAttribution() {
        val candidate = reading.copy(source = SPO2_CANDIDATE_ATTRIBUTION_SOURCE)
        assertEquals(SPO2_CANDIDATE_ATTRIBUTION_SOURCE, healthVitalSummary(listOf(candidate), emptyList(), date).source)
    }

    @Test fun hydrationSourceSeparatesEmptyManualImportedAndMixed() {
        assertEquals(R.string.health_overview_no_intake, healthHydrationSource(0.0, 0.0))
        assertEquals(R.string.health_overview_local_log, healthHydrationSource(250.0, 0.0))
        assertEquals(R.string.today_source_health_connect, healthHydrationSource(0.0, 250.0))
        assertEquals(R.string.health_overview_mixed_water, healthHydrationSource(250.0, 250.0))
    }
}
