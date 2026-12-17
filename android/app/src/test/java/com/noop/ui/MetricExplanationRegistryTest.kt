package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricExplanationRegistryTest {
    @Test
    fun registryCoversStableIdsFromTheAudit() {
        val auditedKeys = setOf(
            "recovery", "readiness", "effort", "session_effort", "acute_load", "chronic_load",
            "training_balance", "rest_score", "sleep_duration", "time_in_bed", "sleep_efficiency",
            "sleep_stage", "sleep_need", "sleep_debt", "sleep_consistency", "sleep_need_coverage",
            "restorative_sleep_share", "hrv", "resting_hr",
            "respiratory_rate", "spo2", "skin_temperature", "heart_rate", "heart_rate_zone",
            "percent_max_hr", "max_hr", "average_hr", "peak_hr", "steps", "steps_average_30",
            "active_energy", "body_weight", "hydration", "stress", "daytime_stress", "vo2_max",
            "fitness_age", "vitality", "energy_intake", "protein", "carbohydrate", "fat", "mood",
            "session_duration", "session_distance", "session_active_energy", "session_hr", "session_count",
            "unrecognized_series", "session_steps",
        )
        val keys = MetricId.entries.map { it.key }
        assertEquals(auditedKeys.size, keys.size)
        assertEquals(auditedKeys, keys.toSet())
        assertEquals(keys.size, MetricId.entries.map { MetricExplanationRegistry[it].name }.distinct().size)
        MetricId.entries.map { MetricExplanationRegistry[it] }.forEach { entry ->
            assertTrue(listOf(entry.name, entry.meaning, entry.unit, entry.interpretation, entry.limitation).all { it != 0 })
        }
    }

    @Test
    fun sleepAndDailyTrendDetailsHaveSpecificExplanations() {
        val sleepMetrics = mapOf(
            "performance" to MetricId.RestScore,
            "efficiency" to MetricId.SleepEfficiency,
            "consistency" to MetricId.SleepConsistency,
            "hours_vs_needed" to MetricId.SleepNeedCoverage,
            "restorative" to MetricId.RestorativeSleepShare,
            "respiratory" to MetricId.RespiratoryRate,
            "sleep_debt" to MetricId.SleepDebt,
        )
        assertEquals(sleepMetrics, sleepMetrics.keys.associateWith(::sleepDetailMetricId))
        assertNull(sleepDetailMetricId("unknown"))
        assertEquals(
            mapOf(
                DailyTrendMetric.Charge to MetricId.Recovery,
                DailyTrendMetric.Effort to MetricId.Effort,
                DailyTrendMetric.Rest to MetricId.RestScore,
                DailyTrendMetric.Hrv to MetricId.Hrv,
                DailyTrendMetric.RestingHr to MetricId.RestingHr,
            ),
            DailyTrendMetric.entries.associateWith { vitalDetailMetricId(it.detailKey) },
        )
    }

    @Test
    fun explorerUsesMetricSpecificContentAndAnExplicitUnknownSeriesEntry() {
        assertEquals(MetricId.SleepDuration, exploreMetricId("sleep"))
        assertEquals(MetricId.Effort, exploreMetricId("strain"))
        assertEquals(MetricId.Hrv, exploreMetricId("hrv"))
        assertEquals(MetricId.PeakHr, exploreMetricId("max_hr"))
        assertEquals(MetricId.EnergyIntake, exploreMetricId("calories_in"))
        assertEquals(MetricId.Mood, exploreMetricId("mood"))
        assertEquals(MetricId.UnrecognizedSeries, exploreMetricId("unknown_custom_series"))
    }

    @Test
    fun hrvMethodFollowsRecordWhileStalenessRemainsIndependent() {
        val imported = MetricExplanationContext(
            source = DisplayText.Dynamic("Apple Health source fixture"),
            evidence = MetricMethodEvidence.AppleExportSdnn,
            stale = true,
        )
        val calculated = MetricExplanationContext(evidence = MetricMethodEvidence.SleepRmssd)
        assertEquals(MetricMethod.Imported, imported.methodFor(MetricId.Hrv))
        assertEquals(MetricMethod.Calculated, calculated.methodFor(MetricId.Hrv))
        assertEquals(MetricAvailability.Available, imported.availability)
        assertTrue(imported.stale)
        assertNull(imported.methodFor(MetricId.Spo2))
        assertNull(imported.copy(method = MetricMethod.Estimated).evidenceFor(MetricId.Hrv))
    }

    @Test
    fun estimateAndMissingContextDoNotBorrowAttribution() {
        val candidate = MetricExplanationContext(evidence = MetricMethodEvidence.UnverifiedSpo2)
        assertEquals(MetricMethod.Estimated, candidate.methodFor(MetricId.Spo2))
        val unavailable = MetricExplanationContext(availability = MetricAvailability.PermissionUnavailable)
        assertNull(unavailable.methodFor(MetricId.Spo2))
        assertNull(unavailable.source)
        assertNull(unavailable.baseline)
        listOf(MetricId.Hrv, MetricId.RestingHr, MetricId.Effort, MetricId.Spo2).forEach {
            assertEquals(MetricDirection.Context, MetricExplanationRegistry[it].direction)
        }
    }
}
