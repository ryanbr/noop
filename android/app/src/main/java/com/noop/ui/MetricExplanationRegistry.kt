package com.noop.ui

import androidx.annotation.StringRes
import com.noop.R
import com.noop.analytics.WeeklyMetric

internal enum class MetricId(val key: String) {
    Recovery("recovery"),
    Readiness("readiness"),
    Effort("effort"),
    SessionEffort("session_effort"),
    AcuteLoad("acute_load"),
    ChronicLoad("chronic_load"),
    TrainingBalance("training_balance"),
    RestScore("rest_score"),
    SleepDuration("sleep_duration"),
    TimeInBed("time_in_bed"),
    SleepEfficiency("sleep_efficiency"),
    SleepStage("sleep_stage"),
    SleepNeed("sleep_need"),
    SleepDebt("sleep_debt"),
    SleepConsistency("sleep_consistency"),
    SleepNeedCoverage("sleep_need_coverage"),
    RestorativeSleepShare("restorative_sleep_share"),
    Hrv("hrv"),
    RestingHr("resting_hr"),
    RespiratoryRate("respiratory_rate"),
    Spo2("spo2"),
    SkinTemperature("skin_temperature"),
    HeartRate("heart_rate"),
    HeartRateZone("heart_rate_zone"),
    PercentMaxHr("percent_max_hr"),
    MaxHr("max_hr"),
    AverageHr("average_hr"),
    PeakHr("peak_hr"),
    Steps("steps"),
    StepsAverage30("steps_average_30"),
    ActiveEnergy("active_energy"),
    BodyWeight("body_weight"),
    Hydration("hydration"),
    Stress("stress"),
    DaytimeStress("daytime_stress"),
    Vo2Max("vo2_max"),
    FitnessAge("fitness_age"),
    Vitality("vitality"),
    EnergyIntake("energy_intake"),
    Protein("protein"),
    Carbohydrate("carbohydrate"),
    Fat("fat"),
    Mood("mood"),
    SessionDuration("session_duration"),
    SessionDistance("session_distance"),
    SessionActiveEnergy("session_active_energy"),
    SessionHr("session_hr"),
    SessionSteps("session_steps"),
    SessionCount("session_count"),
    UnrecognizedSeries("unrecognized_series"),
}

internal fun exploreMetricId(key: String): MetricId = when (key) {
    "sleep" -> MetricId.SleepDuration
    "efficiency" -> MetricId.SleepEfficiency
    "avg_hr" -> MetricId.AverageHr
    "max_hr" -> MetricId.PeakHr
    "calories_in" -> MetricId.EnergyIntake
    "protein_g" -> MetricId.Protein
    "carbs_g" -> MetricId.Carbohydrate
    "fat_g" -> MetricId.Fat
    "mood" -> MetricId.Mood
    else -> vitalDetailMetricId(key) ?: MetricId.UnrecognizedSeries
}

internal fun weeklyExplanationMetric(metric: WeeklyMetric): MetricId = when (metric) {
    WeeklyMetric.CHARGE -> MetricId.Recovery
    WeeklyMetric.EFFORT -> MetricId.Effort
    WeeklyMetric.REST -> MetricId.RestScore
    WeeklyMetric.HRV -> MetricId.Hrv
    WeeklyMetric.RHR -> MetricId.RestingHr
}

internal enum class MetricDirection(@StringRes val label: Int) {
    Higher(R.string.metric_explanation_higher),
    Lower(R.string.metric_explanation_lower),
    Target(R.string.metric_explanation_target),
    Context(R.string.metric_explanation_context),
}

internal enum class MetricMethod(@StringRes val label: Int) {
    Measured(R.string.metric_explanation_measured),
    Imported(R.string.metric_explanation_imported),
    Calculated(R.string.metric_explanation_calculated),
    Estimated(R.string.metric_explanation_estimated),
}

internal enum class MetricAvailability(@StringRes val label: Int?) {
    Available(null),
    Missing(R.string.metric_explanation_missing),
    Calibrating(R.string.metric_explanation_calibrating),
    PermissionUnavailable(R.string.metric_explanation_permission),
}

internal enum class MetricMethodEvidence(val metric: MetricId, val method: MetricMethod, @StringRes val detail: Int) {
    AppleExportSdnn(MetricId.Hrv, MetricMethod.Imported, R.string.metric_explanation_hrv_sdnn),
    SleepRmssd(MetricId.Hrv, MetricMethod.Calculated, R.string.metric_explanation_hrv_rmssd),
    UnverifiedSpo2(MetricId.Spo2, MetricMethod.Estimated, R.string.metric_explanation_spo2_candidate),
    LocalRecovery(MetricId.Recovery, MetricMethod.Calculated, R.string.metric_explanation_local_recovery),
    LocalRespiration(MetricId.RespiratoryRate, MetricMethod.Estimated, R.string.metric_explanation_local_respiration),
    DeviceHeartRate(MetricId.HeartRate, MetricMethod.Measured, R.string.metric_explanation_reported_hr),
}

internal data class MetricExplanationContext(
    // The existing screen owns formatting of the visible reading and its units.
    val value: DisplayText? = null,
    val unit: DisplayText? = null,
    val period: DisplayText? = null,
    val source: DisplayText? = null,
    val method: MetricMethod? = null,
    val evidence: MetricMethodEvidence? = null,
    val baseline: DisplayText? = null,
    val limitation: DisplayText? = null,
    val availability: MetricAvailability = MetricAvailability.Available,
    val stale: Boolean = false,
    val demo: Boolean = false,
    val title: DisplayText? = null,
    val methodDetail: DisplayText? = null,
    val sourceAccessNote: DisplayText? = null,
) {
    fun evidenceFor(metric: MetricId): MetricMethodEvidence? =
        evidence?.takeIf { it.metric == metric && (method == null || it.method == method) }

    fun methodFor(metric: MetricId): MetricMethod? = evidenceFor(metric)?.method ?: method
}

internal data class MetricExplanation(
    @StringRes val name: Int,
    @StringRes val unit: Int,
    @StringRes val meaning: Int,
    @StringRes val interpretation: Int,
    val direction: MetricDirection = MetricDirection.Context,
    @StringRes val limitation: Int = R.string.metric_explanation_unknown_limits,
)

internal object MetricExplanationRegistry {
    operator fun get(id: MetricId): MetricExplanation = when (id) {
        MetricId.UnrecognizedSeries -> MetricExplanation(
            R.string.metric_explanation_series_name,
            R.string.metric_explanation_series_unit,
            R.string.metric_explanation_series_meaning,
            R.string.metric_explanation_series_interpretation,
        )
        MetricId.Recovery -> MetricExplanation(
            R.string.metric_explanation_recovery_name,
            R.string.metric_explanation_unit_score_100,
            R.string.metric_explanation_recovery_meaning,
            R.string.metric_explanation_recovery_interpretation,
            MetricDirection.Higher,
        )
        MetricId.Readiness -> MetricExplanation(
            R.string.metric_explanation_readiness_name,
            R.string.metric_explanation_unit_category,
            R.string.metric_explanation_readiness_meaning,
            R.string.metric_explanation_readiness_interpretation,
        )
        MetricId.Effort -> MetricExplanation(
            R.string.metric_explanation_effort_name,
            R.string.metric_explanation_unit_effort,
            R.string.metric_explanation_effort_meaning,
            R.string.metric_explanation_effort_interpretation,
        )
        MetricId.SessionEffort -> MetricExplanation(
            R.string.metric_explanation_session_effort_name,
            R.string.metric_explanation_unit_effort,
            R.string.metric_explanation_session_effort_meaning,
            R.string.metric_explanation_session_effort_interpretation,
        )
        MetricId.AcuteLoad -> MetricExplanation(
            R.string.metric_explanation_acute_load_name,
            R.string.metric_explanation_unit_load,
            R.string.metric_explanation_acute_load_meaning,
            R.string.metric_explanation_acute_load_interpretation,
        )
        MetricId.ChronicLoad -> MetricExplanation(
            R.string.metric_explanation_chronic_load_name,
            R.string.metric_explanation_unit_load,
            R.string.metric_explanation_chronic_load_meaning,
            R.string.metric_explanation_chronic_load_interpretation,
        )
        MetricId.TrainingBalance -> MetricExplanation(
            R.string.metric_explanation_training_balance_name,
            R.string.metric_explanation_unit_load,
            R.string.metric_explanation_training_balance_meaning,
            R.string.metric_explanation_training_balance_interpretation,
        )
        MetricId.RestScore -> MetricExplanation(
            R.string.metric_explanation_rest_score_name,
            R.string.metric_explanation_unit_score_100,
            R.string.metric_explanation_rest_score_meaning,
            R.string.metric_explanation_rest_score_interpretation,
            MetricDirection.Higher,
        )
        MetricId.SleepDuration -> MetricExplanation(
            R.string.metric_explanation_sleep_duration_name,
            R.string.metric_explanation_unit_duration,
            R.string.metric_explanation_sleep_duration_meaning,
            R.string.metric_explanation_sleep_duration_interpretation,
        )
        MetricId.TimeInBed -> MetricExplanation(
            R.string.metric_explanation_time_in_bed_name,
            R.string.metric_explanation_unit_duration,
            R.string.metric_explanation_time_in_bed_meaning,
            R.string.metric_explanation_time_in_bed_interpretation,
        )
        MetricId.SleepEfficiency -> MetricExplanation(
            R.string.metric_explanation_sleep_efficiency_name,
            R.string.metric_explanation_unit_percent,
            R.string.metric_explanation_sleep_efficiency_meaning,
            R.string.metric_explanation_sleep_efficiency_interpretation,
        )
        MetricId.SleepStage -> MetricExplanation(
            R.string.metric_explanation_sleep_stage_name,
            R.string.metric_explanation_unit_stage,
            R.string.metric_explanation_sleep_stage_meaning,
            R.string.metric_explanation_sleep_stage_interpretation,
            limitation = R.string.metric_explanation_sleep_stage_limit,
        )
        MetricId.SleepNeed -> MetricExplanation(
            R.string.metric_explanation_sleep_need_name,
            R.string.metric_explanation_unit_duration,
            R.string.metric_explanation_sleep_need_meaning,
            R.string.metric_explanation_sleep_need_interpretation,
            MetricDirection.Target,
        )
        MetricId.SleepDebt -> MetricExplanation(
            R.string.metric_explanation_sleep_debt_name,
            R.string.metric_explanation_unit_duration,
            R.string.metric_explanation_sleep_debt_meaning,
            R.string.metric_explanation_sleep_debt_interpretation,
        )
        MetricId.SleepConsistency -> MetricExplanation(
            R.string.metric_explanation_sleep_consistency_name,
            R.string.metric_explanation_unit_percent,
            R.string.metric_explanation_sleep_consistency_meaning,
            R.string.metric_explanation_sleep_consistency_interpretation,
        )
        MetricId.SleepNeedCoverage -> MetricExplanation(
            R.string.metric_explanation_sleep_coverage_name,
            R.string.metric_explanation_unit_percent,
            R.string.metric_explanation_sleep_coverage_meaning,
            R.string.metric_explanation_sleep_coverage_interpretation,
        )
        MetricId.RestorativeSleepShare -> MetricExplanation(
            R.string.metric_explanation_restorative_share_name,
            R.string.metric_explanation_unit_percent,
            R.string.metric_explanation_restorative_share_meaning,
            R.string.metric_explanation_restorative_share_interpretation,
        )
        MetricId.Hrv -> MetricExplanation(
            R.string.metric_explanation_hrv_name,
            R.string.metric_explanation_unit_ms,
            R.string.metric_explanation_hrv_meaning,
            R.string.metric_explanation_hrv_interpretation,
            limitation = R.string.metric_explanation_hrv_limit,
        )
        MetricId.RestingHr -> MetricExplanation(
            R.string.metric_explanation_resting_hr_name,
            R.string.metric_explanation_unit_bpm,
            R.string.metric_explanation_resting_hr_meaning,
            R.string.metric_explanation_resting_hr_interpretation,
        )
        MetricId.RespiratoryRate -> MetricExplanation(
            R.string.metric_explanation_respiratory_rate_name,
            R.string.metric_explanation_unit_breaths,
            R.string.metric_explanation_respiratory_rate_meaning,
            R.string.metric_explanation_respiratory_rate_interpretation,
        )
        MetricId.Spo2 -> MetricExplanation(
            R.string.metric_explanation_spo2_name,
            R.string.metric_explanation_unit_percent,
            R.string.metric_explanation_spo2_meaning,
            R.string.metric_explanation_spo2_interpretation,
        )
        MetricId.SkinTemperature -> MetricExplanation(
            R.string.metric_explanation_skin_temperature_name,
            R.string.metric_explanation_unit_temperature,
            R.string.metric_explanation_skin_temperature_meaning,
            R.string.metric_explanation_skin_temperature_interpretation,
        )
        MetricId.HeartRate -> MetricExplanation(
            R.string.metric_explanation_heart_rate_name,
            R.string.metric_explanation_unit_bpm,
            R.string.metric_explanation_heart_rate_meaning,
            R.string.metric_explanation_heart_rate_interpretation,
        )
        MetricId.HeartRateZone -> MetricExplanation(
            R.string.metric_explanation_heart_rate_zone_name,
            R.string.metric_explanation_unit_category,
            R.string.metric_explanation_heart_rate_zone_meaning,
            R.string.metric_explanation_heart_rate_zone_interpretation,
        )
        MetricId.PercentMaxHr -> MetricExplanation(
            R.string.metric_explanation_percent_max_hr_name,
            R.string.metric_explanation_unit_percent,
            R.string.metric_explanation_percent_max_hr_meaning,
            R.string.metric_explanation_percent_max_hr_interpretation,
        )
        MetricId.MaxHr -> MetricExplanation(
            R.string.metric_explanation_max_hr_name,
            R.string.metric_explanation_unit_bpm,
            R.string.metric_explanation_max_hr_meaning,
            R.string.metric_explanation_max_hr_interpretation,
        )
        MetricId.AverageHr -> MetricExplanation(
            R.string.metric_explanation_average_hr_name,
            R.string.metric_explanation_unit_bpm,
            R.string.metric_explanation_average_hr_meaning,
            R.string.metric_explanation_average_hr_interpretation,
        )
        MetricId.PeakHr -> MetricExplanation(
            R.string.metric_explanation_peak_hr_name,
            R.string.metric_explanation_unit_bpm,
            R.string.metric_explanation_peak_hr_meaning,
            R.string.metric_explanation_peak_hr_interpretation,
        )
        MetricId.Steps -> MetricExplanation(
            R.string.metric_explanation_steps_name,
            R.string.metric_explanation_unit_count,
            R.string.metric_explanation_steps_meaning,
            R.string.metric_explanation_steps_interpretation,
        )
        MetricId.StepsAverage30 -> MetricExplanation(
            R.string.metric_explanation_steps_average30_name,
            R.string.metric_explanation_unit_count,
            R.string.metric_explanation_steps_average30_meaning,
            R.string.metric_explanation_steps_average30_interpretation,
        )
        MetricId.ActiveEnergy -> MetricExplanation(
            R.string.metric_explanation_active_energy_name,
            R.string.metric_explanation_unit_kcal,
            R.string.metric_explanation_active_energy_meaning,
            R.string.metric_explanation_active_energy_interpretation,
        )
        MetricId.BodyWeight -> MetricExplanation(
            R.string.metric_explanation_body_weight_name,
            R.string.metric_explanation_unit_weight,
            R.string.metric_explanation_body_weight_meaning,
            R.string.metric_explanation_body_weight_interpretation,
        )
        MetricId.Hydration -> MetricExplanation(
            R.string.metric_explanation_hydration_name,
            R.string.metric_explanation_unit_volume,
            R.string.metric_explanation_hydration_meaning,
            R.string.metric_explanation_hydration_interpretation,
            MetricDirection.Target,
        )
        MetricId.Stress -> MetricExplanation(
            R.string.metric_explanation_stress_name,
            R.string.metric_explanation_unit_score,
            R.string.metric_explanation_stress_meaning,
            R.string.metric_explanation_stress_interpretation,
        )
        MetricId.DaytimeStress -> MetricExplanation(
            R.string.metric_explanation_daytime_stress_name,
            R.string.metric_explanation_unit_stress,
            R.string.metric_explanation_daytime_stress_meaning,
            R.string.metric_explanation_daytime_stress_interpretation,
        )
        MetricId.Vo2Max -> MetricExplanation(
            R.string.metric_explanation_vo2_max_name,
            R.string.metric_explanation_unit_vo2,
            R.string.metric_explanation_vo2_max_meaning,
            R.string.metric_explanation_vo2_max_interpretation,
        )
        MetricId.FitnessAge -> MetricExplanation(
            R.string.metric_explanation_fitness_age_name,
            R.string.metric_explanation_unit_years,
            R.string.metric_explanation_fitness_age_meaning,
            R.string.metric_explanation_fitness_age_interpretation,
        )
        MetricId.Vitality -> MetricExplanation(
            R.string.metric_explanation_vitality_name,
            R.string.metric_explanation_unit_score_100,
            R.string.metric_explanation_vitality_meaning,
            R.string.metric_explanation_vitality_interpretation,
            MetricDirection.Higher,
            limitation = R.string.metric_explanation_vitality_limit,
        )
        MetricId.EnergyIntake -> MetricExplanation(
            R.string.metric_explanation_energy_intake_name,
            R.string.metric_explanation_unit_kcal,
            R.string.metric_explanation_energy_intake_meaning,
            R.string.metric_explanation_energy_intake_interpretation,
        )
        MetricId.Protein -> MetricExplanation(
            R.string.metric_explanation_protein_name,
            R.string.metric_explanation_unit_grams,
            R.string.metric_explanation_protein_meaning,
            R.string.metric_explanation_protein_interpretation,
        )
        MetricId.Carbohydrate -> MetricExplanation(
            R.string.metric_explanation_carbohydrate_name,
            R.string.metric_explanation_unit_grams,
            R.string.metric_explanation_carbohydrate_meaning,
            R.string.metric_explanation_carbohydrate_interpretation,
        )
        MetricId.Fat -> MetricExplanation(
            R.string.metric_explanation_fat_name,
            R.string.metric_explanation_unit_grams,
            R.string.metric_explanation_fat_meaning,
            R.string.metric_explanation_fat_interpretation,
        )
        MetricId.Mood -> MetricExplanation(
            R.string.metric_explanation_mood_name,
            R.string.metric_explanation_unit_mood,
            R.string.metric_explanation_mood_meaning,
            R.string.metric_explanation_mood_interpretation,
        )
        MetricId.SessionDuration -> MetricExplanation(
            R.string.metric_explanation_session_duration_name,
            R.string.metric_explanation_unit_duration,
            R.string.metric_explanation_session_duration_meaning,
            R.string.metric_explanation_session_duration_interpretation,
        )
        MetricId.SessionDistance -> MetricExplanation(
            R.string.metric_explanation_session_distance_name,
            R.string.metric_explanation_unit_distance,
            R.string.metric_explanation_session_distance_meaning,
            R.string.metric_explanation_session_distance_interpretation,
        )
        MetricId.SessionActiveEnergy -> MetricExplanation(
            R.string.metric_explanation_session_active_energy_name,
            R.string.metric_explanation_unit_kcal,
            R.string.metric_explanation_session_active_energy_meaning,
            R.string.metric_explanation_session_active_energy_interpretation,
        )
        MetricId.SessionHr -> MetricExplanation(
            R.string.metric_explanation_session_hr_name,
            R.string.metric_explanation_unit_bpm,
            R.string.metric_explanation_session_hr_meaning,
            R.string.metric_explanation_session_hr_interpretation,
        )
        MetricId.SessionSteps -> MetricExplanation(
            R.string.metric_explanation_session_steps_name,
            R.string.metric_explanation_unit_count,
            R.string.metric_explanation_session_steps_meaning,
            R.string.metric_explanation_session_steps_interpretation,
        )
        MetricId.SessionCount -> MetricExplanation(
            R.string.metric_explanation_session_count_name,
            R.string.metric_explanation_unit_count,
            R.string.metric_explanation_session_count_meaning,
            R.string.metric_explanation_session_count_interpretation,
            MetricDirection.Target,
        )
    }
}
