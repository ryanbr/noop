package com.noop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.BuildConfig
import com.noop.R
import com.noop.analytics.Baselines
import com.noop.analytics.HydrationGoal
import com.noop.analytics.HydrationStore
import java.time.LocalDate
import kotlin.math.roundToInt

internal data class HealthSleepSummary(val day: String, val minutes: Double?, val source: String?, val score: Double?, val scoreSource: String)

@Composable
internal fun HealthOverview(vm: AppViewModel, hydrationEnabled: Boolean, onSelect: (Destination) -> Unit, onVital: (String) -> Unit) {
    val context = LocalContext.current
    val days by vm.recentDays.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val candidates by vm.spo2CandidateByDay.collectAsStateWithLifecycle()
    val hydrationSeq by HydrationStore.mutationSeq.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val date = LocalDate.now().toString()
    val strap = vm.activeStrapId
    val sex = ProfileStore.from(context).sex
    var vitalSources by remember(days, strap, date) { mutableStateOf<Map<String, List<com.noop.data.WhoopRepository.ResolvedMetricPoint>>>(emptyMap()) }
    var healthLoaded by remember(days, strap, date) { mutableStateOf(false) }
    var stressReadError by remember(days, strap, date) { mutableStateOf(false) }
    var sleepReadError by remember(days, strap, date) { mutableStateOf(false) }
    var stress by remember(days, strap, date) { mutableStateOf<StressModel?>(null) }
    var sleep by remember(days, strap, date) { mutableStateOf<HealthSleepSummary?>(null) }
    var water by remember(hydrationEnabled, hydrationSeq, date) { mutableStateOf<Pair<Double, Double>?>(null) }
    var waterLoaded by remember(hydrationEnabled, hydrationSeq, date) { mutableStateOf(false) }
    LaunchedEffect(days, strap, date) {
        vitalSources = healthRead {
            mapOf("hrv" to "hrv", "rhr" to "resting_hr", "resp" to "resp_rate", "spo2" to "spo2").mapValues { (_, key) ->
                vm.repo.resolvedSeries(key, "my-whoop", Baselines.cutoffKey(date), date, strapDeviceId = strap).points
            }
        }.orEmpty()
        stress = healthRead(onError = { stressReadError = true }) {
            val stored = vm.repo.metricSeries("my-whoop", "stress", "0000-01-01", "9999-12-31")
                .filter { it.value.isFinite() }.associate { it.day to it.value.coerceIn(0.0, 3.0) }
            StressModel.build(days, stored)?.takeIf { it.score.isFinite() }
        }
        sleep = healthRead(onError = { sleepReadError = true }) {
            val now = System.currentTimeMillis() / 1000L
            val sessions = com.noop.data.WhoopRepository.mergeSleepRichness(
                vm.repo.sleepSessionsUnion(strap, 0L, now), vm.repo.computedSleepSessionsUnion(strap, 0L, now),
            ) { localDayString(it.endTs) }
            val navDays = sessions.groupBy { localDayString(it.endTs) }.toSortedMap(reverseOrder())
                .values.map { it.sortedBy { block -> block.effectiveStartTs } }
            val night = selectNight(navDays, days, 0, vm.repo.habitualMidsleepSec(strap), vm.repo.sessionMotions(strap, sessions))
            val imported = ImportedSleepSeries(performance = vm.repo.metricSeries("my-whoop", "sleep_performance", "0000-01-01", "9999-12-31").associate { it.day to it.value })
            night?.let {
                val model = buildSleepModel(days, it.session, imported, selectedDay = it.dayKey, heroStages = it.groupStages, heroSegments = it.groupSegments, sessions = sessions)
                val source = it.heroGroup.ifEmpty { listOf(it.session) }
                    .map { block -> block.deviceId }.distinct().singleOrNull()
                    ?.takeIf { night.groupStages != null || night.realSegments != null }
                HealthSleepSummary(
                    it.dayKey, model?.stages?.asleep?.takeIf { value -> value.isFinite() && value > 0 },
                    source, heroPerformanceScore(it, days, imported)?.takeIf { value -> value.isFinite() && value in 0.0..100.0 },
                    restHeroSource(imported, it.dayKey, com.noop.data.DeviceBrandCatalog.isOura(strap)),
                )
            } ?: days.lastOrNull { (it.deepMin ?: 0.0) + (it.remMin ?: 0.0) + (it.lightMin ?: 0.0) > 0.0 }?.let { row ->
                val model = buildSleepModel(days, null, imported, selectedDay = row.day, sessions = sessions)
                val score = imported.performance[row.day] ?: com.noop.analytics.RestScorer.restFromDaily(row)
                HealthSleepSummary(row.day, model?.stages?.asleep?.takeIf { it.isFinite() && it > 0 }, null, score?.takeIf { it.isFinite() && it in 0.0..100.0 }, restHeroSource(imported, row.day, com.noop.data.DeviceBrandCatalog.isOura(strap)))
            }
        }
        healthLoaded = true
    }
    LaunchedEffect(hydrationEnabled, hydrationSeq, date) {
        water = if (hydrationEnabled) healthRead {
            val timestamp = System.currentTimeMillis() / 1000L
            val manual = HydrationStore.manualTotal(vm.repo, timestamp)
            val imported = HydrationStore.importedTotal(vm.repo, timestamp)
            (manual to imported).takeIf { manual.isFinite() && imported.isFinite() && manual >= 0 && imported >= 0 }
        } else null
        waterLoaded = true
    }
    val goal = HydrationGoal.dailyGoalMl(sex, today?.strain)
    val explanation = rememberMetricExplanationState()
    ScreenScaffold(title = stringResource(R.string.nav_health), subtitle = date, topPadding = Metrics.space12) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space10)) {
            Text(listOfNotNull(stringResource(R.string.trends_demo_source).takeIf { BuildConfig.ENABLE_DEMO }, stringResource(if (live.connected) R.string.health_overview_connected else R.string.health_overview_offline)).joinToString(" · "), style = NoopType.caption, color = Palette.textSecondary)
            NoopCard(Modifier.clickable { onSelect(Destination.Sleep) }, padding = Metrics.space12) {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.nav_sleep), style = NoopType.headline, color = Palette.textPrimary)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.health_overview_details), style = NoopType.caption, color = Palette.restColor)
                            MetricExplanationAction(MetricId.SleepDuration, vitalDetailExplanation(sleep?.minutes?.roundToInt()?.toString(), sleep?.day, "min", null, sleep?.source, strap), explanation)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                        val reading = sleep
                        val score = reading?.score
                        if (score != null && androidx.compose.ui.platform.LocalDensity.current.fontScale < 1.5f) {
                            GlowRing((score / 100).toFloat(), score, Palette.restColor, Metrics.todayGaugeDiameter, Metrics.space6, format = { "${it.roundToInt()}%" })
                        }
                        Column(Modifier.weight(1f)) {
                            val minutes = sleep?.minutes?.roundToInt()
                            Text(minutes?.let { stringResource(R.string.health_overview_duration, it / 60, it % 60) } ?: "—", style = NoopType.title1, color = Palette.textPrimary)
                            Text(sleep?.day ?: stringResource(when { sleepReadError -> R.string.health_overview_read_error; !healthLoaded -> R.string.l10n_health_screen_loading_33ce4174; else -> R.string.today_no_data }), style = NoopType.caption, color = Palette.textSecondary)
                            if (reading != null) {
                                Text(stringResource(R.string.health_overview_asleep, if (BuildConfig.ENABLE_DEMO) stringResource(R.string.trends_demo_source) else reading.source?.let { healthSource(it, strap) } ?: stringResource(R.string.health_overview_unknown_source)), style = NoopType.caption, color = Palette.textSecondary)
                                if (score != null) Text(stringResource(R.string.health_overview_rest_source, listOfNotNull(stringResource(R.string.l10n_sleep_screen_score_roundtoint_a2d1cc99, score.roundToInt()).takeIf { androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f }, if (BuildConfig.ENABLE_DEMO) stringResource(R.string.trends_demo_source) else reading.scoreSource).joinToString(" · ")), style = NoopType.caption, color = Palette.textSecondary)
                            }
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                Row(Modifier.fillMaxWidth().clickable { onSelect(Destination.VitalSigns) }.heightIn(min = Metrics.minTouchTarget), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(Destination.VitalSigns.titleRes), style = NoopType.headline, color = Palette.textPrimary)
                    Text(stringResource(R.string.health_overview_view_all), style = NoopType.caption, color = Palette.textSecondary)
                }
                val keys = listOf("hrv", "rhr", "resp", "spo2")
                val columns = if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) 1 else 2
                for (row in keys.chunked(columns)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                        for (key in row) {
                            val model = buildVitalDetail(days, key, TemperatureUnit.CELSIUS, spo2CandidateByDay = if (NoopPrefs.spo2CandidateDisplay(context)) candidates else emptyMap()) ?: continue
                            val summary = healthVitalSummary(model.readings, vitalSources[key].orEmpty(), date)
                            val latest = summary.reading
                            NoopCard(Modifier.weight(1f).clickable { onVital(key) }, padding = Metrics.space12) {
                                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                                    Text(when (key) { "hrv" -> stringResource(R.string.health_overview_hrv); "rhr" -> stringResource(R.string.health_overview_rhr); else -> model.title }, style = NoopType.caption, color = Palette.textSecondary)
                                    Text(latest?.let { model.format(it.value) } ?: "—", style = NoopType.title1, color = Palette.textPrimary)
                                    Text(latest?.let { listOf(model.unit, it.day).joinToString(" · ") } ?: if (summary.stale) stringResource(R.string.health_overview_stale) else stringResource(R.string.today_no_data), style = NoopType.caption, color = Palette.textSecondary)
                                    if (latest != null) Text(if (latest.source == SPO2_CANDIDATE_ATTRIBUTION_SOURCE) healthSource(latest.source, strap) else if (BuildConfig.ENABLE_DEMO) stringResource(R.string.trends_demo_source) else summary.source?.let { healthSource(it, strap) } ?: stringResource(R.string.health_overview_unknown_source), style = NoopType.caption, color = Palette.textSecondary)
                                }
                            }
                        }
                    }
                }
            }
            val stressReading = stress
            val stressCaption = if (stressReading != null) {
                val band = stringResource(when (stressReading.band) {
                    StressBand.Low -> R.string.health_overview_stress_low
                    StressBand.Medium -> R.string.health_overview_stress_medium
                    StressBand.High -> R.string.health_overview_stress_high
                })
                val source = stringResource(when {
                    BuildConfig.ENABLE_DEMO -> R.string.trends_demo_source
                    stressReading.usingStored -> R.string.health_overview_stored
                    else -> R.string.health_overview_proxy
                })
                "${stressReading.scoredDay} · $band · $source"
            } else stringResource(when { stressReadError -> R.string.health_overview_read_error; healthLoaded -> R.string.today_no_data; else -> R.string.l10n_health_screen_loading_33ce4174 })
            HealthOverviewRow(stringResource(R.string.nav_stress), stressReading?.let { "%.1f / 3".format(it.score) }, stressCaption) {
                onSelect(Destination.Stress)
            }
            val hydration = water
            val hydrationCaption = when {
                !hydrationEnabled -> stringResource(R.string.nav_hydration_enable_in_settings)
                !waterLoaded -> stringResource(R.string.l10n_health_screen_loading_33ce4174)
                hydration == null -> stringResource(R.string.health_overview_read_error)
                else -> {
                    val source = stringResource(healthHydrationSource(hydration.first, hydration.second))
                    stringResource(R.string.health_overview_water_goal, source, goal / 1000.0)
                }
            }
            HealthOverviewRow(stringResource(R.string.nav_hydration), hydration?.let { "%.1f L".format((it.first + it.second) / 1000) }, hydrationCaption) {
                onSelect(if (hydrationEnabled) Destination.Hydration else Destination.Settings)
            }
            HealthOverviewRow(stringResource(R.string.l10n_health_screen_health_monitor_c4abc3fc), null, stringResource(R.string.health_overview_monitor_caption)) { onSelect(Destination.Health) }
        }
    }
    MetricExplanationSheet(explanation)
}

@Composable
private fun healthSource(source: String, strap: String): String = when (val label = provenanceDisplayLabel(source, strap)) {
    is DisplayText.Dynamic -> label.value
    is DisplayText.Resource -> stringResource(label.id, *label.args.toTypedArray())
}

@Composable
private fun HealthOverviewRow(title: String, value: String?, caption: String, action: () -> Unit) {
    NoopCard(Modifier.clickable(onClick = action), padding = Metrics.space12) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                Text(title, style = NoopType.headline, color = Palette.textPrimary)
                Text(caption, style = NoopType.caption, color = Palette.textSecondary)
            }
            if (value != null) Text(value, style = NoopType.title2, color = Palette.textPrimary)
            Text("›", style = NoopType.title2, color = Palette.textSecondary)
        }
    }
}

private suspend fun <T> healthRead(onError: () -> Unit = {}, block: suspend () -> T): T? = try {
    block()
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (_: Exception) {
    onError()
    null
}