package com.noop.ui

import com.noop.data.WorkoutRow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class VitalDetailExplanationTest {
    @Test
    fun permissionRequiresAnOptedInAndPreviouslyAskedSourceWithConfirmedDenial() {
        val permission = healthConnectMetricPermission(MetricId.Hrv)!!
        val selected = setOf(permission)
        val asked = setOf(permission)
        assertEquals(true, metricSourceAccessUnavailable(permission, selected, asked, emptySet()))
        assertFalse(metricSourceAccessUnavailable(permission, emptySet(), asked, emptySet()))
        assertFalse(metricSourceAccessUnavailable(permission, selected, emptySet(), emptySet()))
        assertFalse(metricSourceAccessUnavailable(permission, selected, asked, selected))
        assertFalse(metricSourceAccessUnavailable(permission, selected, asked, null))
        assertNull(healthConnectMetricPermission(MetricId.FitnessAge))
    }
    @Test
    fun workoutSourceStaysWithTheStoredSession() {
        val row = WorkoutRow("my-whoop", 1_700_000_000, 1_700_001_800, "Running", "health-connect")
        val imported = workoutExplanationContext(row, "30m")
        assertEquals(DisplayText.Resource(com.noop.R.string.today_source_health_connect), imported.source)
        assertEquals(MetricMethod.Imported, imported.method)
        assertEquals(MetricAvailability.Available, imported.availability)

        val manual = workoutExplanationContext(row.copy(source = "manual"), null)
        assertEquals(DisplayText.Resource(com.noop.R.string.metric_explanation_workout_manual), manual.source)
        assertEquals(MetricAvailability.Missing, manual.availability)
        assertEquals(null, manual.method)
        assertEquals(null, workoutExplanationContext(row.copy(source = "unknown"), "30m").source)
    }
    @Test
    fun usesTheReadingDateAndFormatterWithoutBorrowingRowProvenance() {
        val result = vitalDetailExplanation("43", "2026-12-01", "ms", "50")
        assertEquals(DisplayText.Dynamic("43"), result.value)
        assertEquals(DisplayText.Dynamic("2026-12-01"), result.period)
        assertEquals(DisplayText.Dynamic("50"), result.baseline)
        assertNull(result.source)
        assertNull(result.methodFor(MetricId.Hrv))
        assertFalse(result.stale)
    }

    @Test
    fun missingReadingStillHasAnExplanation() {
        val result = vitalDetailExplanation(null, null, null, null)
        assertEquals(MetricAvailability.Missing, result.availability)
        assertNull(result.value)
        assertNull(result.period)
    }

    @Test
    fun allSupportedDetailRoutesHaveDistinctMetricIds() {
        val keys = listOf(
            "recovery", "strain", "rest", "hrv", "rhr", "resp", "spo2", "skin",
            "fitness_age", "vitality", "vo2max_est", "steps_est", "active_kcal",
        )
        val metrics = keys.mapNotNull(::vitalDetailMetricId)
        assertEquals(keys.size, metrics.toSet().size)
        assertEquals(MetricId.Effort, vitalDetailMetricId("strain"))
        assertEquals(MetricId.RestScore, vitalDetailMetricId("rest"))
        assertNull(vitalDetailMetricId("unrecognized"))
    }

    @Test
    fun distinguishesCandidateOxygenFromConfirmedImport() {
        val candidate = vitalDetailExplanation("96", "2026-12-01", "%", null, SPO2_CANDIDATE_ATTRIBUTION_SOURCE)
        val imported = vitalDetailExplanation("96", "2026-12-01", "%", null, "health-connect")
        assertEquals(MetricMethodEvidence.UnverifiedSpo2, candidate.evidenceFor(MetricId.Spo2))
        assertEquals(MetricMethod.Estimated, candidate.methodFor(MetricId.Spo2))
        assertNull(imported.evidenceFor(MetricId.Spo2))
        assertEquals(MetricMethod.Imported, imported.methodFor(MetricId.Spo2))
    }

    @Test
    fun labelsKnownEstimatesWithoutAssigningOneMethodToAnAggregate() {
        val estimated = vitalDetailExplanation("4000", "2026-12-01", null, null, estimated = true)
        val aggregate = vitalDetailExplanation("4000", "2026-12-01", null, null)
        assertEquals(MetricMethod.Estimated, estimated.methodFor(MetricId.Steps))
        assertNull(aggregate.methodFor(MetricId.Steps))
    }
}
