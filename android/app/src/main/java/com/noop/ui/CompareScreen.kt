package com.noop.ui

import com.noop.R
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.data.DailyMetric
import com.noop.data.MoodStore
import com.noop.ingest.NutritionCsvImporter
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

// MARK: - Compare
//
// The "overlay metrics & draw conclusions" screen, ported from
// Strand/Screens/CompareView.swift. Pick 2–4 metrics from the catalog, choose a time
// window, and read them on a single normalized overlay chart (each metric min–max
// scaled to 0–1 within the window so different units share an axis). Below, every pair
// of selected metrics gets a live Pearson-r correlation read-out with a plain-English
// conclusion.
//
// Data sourcing on Android: macOS reads every metric from the generic `metricSeries`
// long-format store via repo.series(key, source). We mirror that exactly — and, for
// the core daily metrics that also live as columns on the cached `DailyMetric` rows
// (recovery, strain, HRV, RHR, sleep splits, SpO₂, respiration, skin-temp), we fall
// back to deriving the series from repo.days(deviceId) when metricSeries is empty. That
// keeps the screen showing REAL on-device data rather than an empty state when only the
// daily cache (not the generic importer) has populated. Apple-Health body metrics
// (weight/body-fat/etc.) come from metricSeries only — when no importer has run they
// auto-widen to ALL and then show the macOS "no data, widen the range" contract.

// MARK: - Metric catalog (ported from Strand/Data/MetricCatalog.swift)

/** One interrogable metric: how to fetch it (key+source), how to label/format it. */
data class CompareMetric(
    val key: String,
    @StringRes val titleRes: Int,
    @StringRes val categoryRes: Int,
    val unit: String,
    val source: String,      // "my-whoop" or "apple-health"
    val decimals: Int,
    // Optional honesty note shown in the metric picker (e.g. BMI is derived from the profile height
    // when it comes from Health Connect, since Health Connect carries no measured BMI record). The
    // parity-locked title stays identical to the iOS MetricCatalog; the caveat lives here instead.
    @StringRes val noteRes: Int? = null,
) {
    val id: String get() = "$source:$key"

    fun format(v: Double): String {
        val n = if (decimals == 0) {
            Math.round(v).toString()
        } else {
            java.lang.String.format(Locale.US, "%.${decimals}f", v)
        }
        return if (unit.isEmpty()) n else "$n $unit"
    }

    /** Unit-aware format (D#103): weight/lean_mass (kg) and skin_temp (°C / Δ°C) convert + relabel via
     *  [UnitFormatter] / [SkinTempDisplay]; everything else falls through. */
    fun format(v: Double, system: UnitSystem, temperature: TemperatureUnit): String = when (unit) {
        "kg" -> UnitFormatter.massFromKilograms(v, system)
        "°C" -> if (key == "skin_temp") {
            // #622: absolute vs baseline-deviation share the same key — label Δ°C when deviation.
            com.noop.analytics.SkinTempDisplay.format(
                v,
                fahrenheit = temperature == TemperatureUnit.FAHRENHEIT,
                decimals = decimals,
            )
        } else {
            UnitFormatter.temperatureFromCelsius(v, temperature, decimals)
        }
        else -> format(v)
    }

    /** Compose-localized unit-aware format for UI labels (localizing word units such as yrs / min / steps). */
    @Composable
    fun formatDisplay(v: Double, system: UnitSystem, temperature: TemperatureUnit): String = when (unit) {
        "yrs" -> {
            val n = if (decimals == 0) Math.round(v).toString() else java.lang.String.format(Locale.US, "%.${decimals}f", v)
            "$n ${stringResource(R.string.onboarding_years)}"
        }
        "min" -> {
            val n = if (decimals == 0) Math.round(v).toString() else java.lang.String.format(Locale.US, "%.${decimals}f", v)
            "$n ${stringResource(R.string.ja_ext_g05_unit_min)}"
        }
        "steps" -> {
            val n = if (decimals == 0) Math.round(v).toString() else java.lang.String.format(Locale.US, "%.${decimals}f", v)
            "$n ${stringResource(R.string.ja_ext_g05_unit_steps)}"
        }
        else -> format(v, system, temperature)
    }

    /** Like [format] but for a DIFFERENCE: a temperature delta omits the +32 offset. */
    fun formatDelta(v: Double, system: UnitSystem, temperature: TemperatureUnit): String = when (unit) {
        "kg" -> UnitFormatter.massFromKilograms(v, system)
        "°C" -> UnitFormatter.temperatureDeltaFromCelsius(v, temperature, decimals)
        else -> format(v)
    }

    /** Displayed unit LABEL mapped to the active system (kg→lb, °C→°F); others unchanged. */
    fun displayUnit(system: UnitSystem, temperature: TemperatureUnit): String = when (unit) {
        "kg" -> UnitFormatter.massUnit(system)
        "°C" -> UnitFormatter.temperatureUnit(temperature)
        else -> unit
    }
}

/**
 * Canonical catalog — mirrors MetricCatalog.swift. Keys match exactly what the importers
 * write into metricSeries; [dailyPick], when non-null, is the matching column on
 * [DailyMetric] so a my-whoop metric can be derived from the daily cache as a fallback.
 */
private object CompareCatalog {
    val categories = listOf(
        R.string.explore_category_heart,
        R.string.explore_category_charge,
        R.string.explore_category_rest,
        R.string.explore_category_effort,
        R.string.explore_category_health,
        R.string.explore_category_nutrition,
        R.string.explore_category_mind,
    )

    val all: List<CompareMetric> = listOf(
        // Heart
        CompareMetric("avg_hr", R.string.explore_metric_average_heart_rate, R.string.explore_category_heart, "bpm", "my-whoop", 0),
        CompareMetric("max_hr", R.string.explore_metric_max_heart_rate, R.string.explore_category_heart, "bpm", "my-whoop", 0),
        CompareMetric("energy_kcal", R.string.today_card_calories, R.string.explore_category_heart, "kcal", "my-whoop", 0),
        CompareMetric("vo2max", R.string.today_card_vo2max, R.string.explore_category_heart, "", "apple-health", 1),
        CompareMetric("fitness_age", R.string.today_card_fitness_age, R.string.explore_category_heart, "yrs", "my-whoop", 0),
        CompareMetric("vo2max_est", R.string.ja_ext_g05_compare_metric_vo2max_est, R.string.explore_category_heart, "", "my-whoop", 1),
        CompareMetric("vitality", R.string.today_card_vitality, R.string.explore_category_heart, "", "my-whoop", 0),
        CompareMetric("body_age", R.string.ja_ext_g05_compare_metric_body_age, R.string.explore_category_heart, "yrs", "my-whoop", 0),
        // Charge (was Recovery)
        CompareMetric("recovery", R.string.trends_charge, R.string.explore_category_charge, "%", "my-whoop", 0),
        CompareMetric("hrv", R.string.l10n_health_screen_heart_rate_variability_20f0069e, R.string.explore_category_charge, "ms", "my-whoop", 0),
        CompareMetric("rhr", R.string.l10n_health_screen_resting_heart_rate_9700f4d8, R.string.explore_category_charge, "bpm", "my-whoop", 0),
        CompareMetric("resp_rate", R.string.l10n_health_screen_respiratory_rate_3fbb532f, R.string.explore_category_charge, "rpm", "my-whoop", 1),
        CompareMetric("spo2", R.string.today_card_blood_oxygen, R.string.explore_category_charge, "%", "my-whoop", 0),
        CompareMetric("skin_temp", R.string.l10n_health_screen_skin_temperature_f59127f6, R.string.explore_category_charge, "°C", "my-whoop", 1),
        // Rest (was Sleep)
        CompareMetric("sleep_performance", R.string.trends_rest, R.string.explore_category_rest, "%", "my-whoop", 0),
        CompareMetric("sleep_total_min", R.string.ja_ext_g05_compare_metric_asleep_time, R.string.explore_category_rest, "min", "my-whoop", 0),
        CompareMetric("sleep_efficiency", R.string.l10n_trends_explore_screen_sleep_efficiency_b4b5c293, R.string.explore_category_rest, "%", "my-whoop", 0),
        CompareMetric("sleep_deep_min", R.string.ja_ext_g05_compare_metric_deep_sleep, R.string.explore_category_rest, "min", "my-whoop", 0),
        CompareMetric("sleep_rem_min", R.string.ja_ext_g05_compare_metric_rem_sleep, R.string.explore_category_rest, "min", "my-whoop", 0),
        CompareMetric("sleep_light_min", R.string.ja_ext_g05_compare_metric_light_sleep, R.string.explore_category_rest, "min", "my-whoop", 0),
        // Effort (was Strain)
        CompareMetric("strain", R.string.trends_effort, R.string.explore_category_effort, "/100", "my-whoop", 1),
        CompareMetric("steps", R.string.today_card_steps, R.string.explore_category_effort, "", "apple-health", 0),
        // On-device steps ESTIMATE for a WHOOP 4.0 (no real step count over BLE): the strap's daily
        // motion volume scaled by a personal calibration, stored under the computed "-noop" source.
        // Distinct from the real "steps" above — labelled "(estimated)" so it never reads as measured.
        CompareMetric("steps_est", R.string.ja_ext_g05_compare_metric_steps_est, R.string.explore_category_effort, "steps", "my-whoop", 0),
        CompareMetric("active_kcal", R.string.l10n_health_screen_active_energy_2d3288f9, R.string.explore_category_effort, "kcal", "apple-health", 0),
        // Health / Body
        CompareMetric("weight", R.string.today_metric_weight, R.string.explore_category_health, "kg", "apple-health", 1),
        CompareMetric("body_fat", R.string.ja_ext_g05_compare_metric_body_fat, R.string.explore_category_health, "%", "apple-health", 1),
        CompareMetric("lean_mass", R.string.ja_ext_g05_compare_metric_lean_mass, R.string.explore_category_health, "kg", "apple-health", 1),
        CompareMetric(
            "bmi",
            R.string.ja_ext_g05_compare_metric_bmi,
            R.string.explore_category_health,
            "",
            "apple-health",
            1,
            noteRes = R.string.ja_ext_g05_compare_metric_bmi_note,
        ),
        // Nutrition (imported from a food-tracker CSV — calories-in next to calories-out).
        // Mirrors the macOS MetricCatalog entries exactly (same keys + sources, v2.2.0 parity).
        CompareMetric("calories_in", R.string.explore_metric_calories_in, R.string.explore_category_nutrition, "kcal", NutritionCsvImporter.SOURCE_ID, 0),
        CompareMetric("protein_g", R.string.explore_metric_protein, R.string.explore_category_nutrition, "g", NutritionCsvImporter.SOURCE_ID, 0),
        CompareMetric("carbs_g", R.string.explore_metric_carbs, R.string.explore_category_nutrition, "g", NutritionCsvImporter.SOURCE_ID, 0),
        CompareMetric("fat_g", R.string.explore_metric_fat, R.string.explore_category_nutrition, "g", NutritionCsvImporter.SOURCE_ID, 0),
        // Mind (daily mood check-in, 1–5; non-clinical self-tracking).
        CompareMetric("mood", R.string.explore_metric_mood, R.string.explore_category_mind, "/5", MoodStore.MOOD_DEVICE_ID, 0),
    )

    fun inCategory(@StringRes categoryRes: Int): List<CompareMetric> = all.filter { it.categoryRes == categoryRes }

    fun byKey(key: String): CompareMetric? = all.firstOrNull { it.key == key }

    fun byId(id: String): CompareMetric? = all.firstOrNull { it.id == id }

    /** Map a my-whoop metric key to the matching DailyMetric column accessor, if any. */
    fun dailyPick(key: String): ((DailyMetric) -> Double?)? = when (key) {
        "recovery" -> { d -> d.recovery }
        "strain" -> { d -> d.strain }
        "hrv" -> { d -> d.avgHrv }
        "rhr" -> { d -> d.restingHr?.toDouble() }
        "resp_rate" -> { d -> d.respRateBpm }
        "spo2" -> { d -> d.spo2Pct }
        "skin_temp" -> { d -> d.skinTempDevC }
        "sleep_total_min" -> { d -> d.totalSleepMin }
        "sleep_efficiency" -> { d -> d.efficiency }
        "sleep_deep_min" -> { d -> d.deepMin }
        "sleep_rem_min" -> { d -> d.remMin }
        "sleep_light_min" -> { d -> d.lightMin }
        else -> null
    }
}

// MARK: - Range control (shared spec — W / M / 3M / 6M / 1Y / ALL)

/** The canonical Strand range window. [days] == null means ALL of history. */
private enum class CompareRange(
    @StringRes val labelRes: Int,
    val days: Int?,
    @StringRes val phraseRes: Int,
) {
    Week(R.string.ja_ext_g05_range_short_week, 7, R.string.ja_ext_g05_compare_phrase_7d),
    Month(R.string.ja_ext_g05_range_short_month, 30, R.string.ja_ext_g05_compare_phrase_30d),
    Quarter(R.string.ja_ext_g05_range_short_3m, 90, R.string.ja_ext_g05_range_long_3m),
    Half(R.string.ja_ext_g05_range_short_6m, 180, R.string.ja_ext_g05_range_long_6m),
    Year(R.string.ja_ext_g05_range_short_1y, 365, R.string.ja_ext_g05_compare_phrase_1y),
    All(R.string.ja_ext_g05_range_short_all, null, R.string.explore_all_history);

    /** This range plus every LARGER range, ascending — the auto-expand search order. */
    val widening: List<CompareRange>
        get() = entries.subList(ordinal, entries.size)
}

private val defaultCompareMetricKeys = listOf("recovery", "sleep_performance", "weight")

internal fun parseCompareSelection(raw: String?, minSelection: Int, maxSelection: Int): List<CompareMetric>? {
    if (raw == null) return null

    val tokens = raw.split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    val parsed = tokens
        .mapNotNull { CompareCatalog.byId(it) }
        .distinctBy { it.id }
        .take(maxSelection)

    return if (parsed.size == tokens.distinct().size || parsed.size >= minSelection) {
        parsed
    } else {
        null
    }
}

private object ComparePrefs {
    private const val KEY_RANGE = "compare.range"
    private const val KEY_SELECTED = "compare.selectedMetrics"

    fun readRange(context: Context): CompareRange {
        val raw = NoopPrefs.of(context).getString(KEY_RANGE, null) ?: return CompareRange.Year
        return CompareRange.entries.firstOrNull { it.name == raw } ?: CompareRange.Year
    }

    fun writeRange(context: Context, range: CompareRange) {
        NoopPrefs.of(context).edit().putString(KEY_RANGE, range.name).apply()
    }

    fun readSelection(context: Context, minSelection: Int, maxSelection: Int): List<CompareMetric> {
        val raw = NoopPrefs.of(context).getString(KEY_SELECTED, null)
        parseCompareSelection(raw, minSelection, maxSelection)?.let { return it }

        val picks = defaultCompareMetricKeys.mapNotNull { CompareCatalog.byKey(it) }
        return (if (picks.isEmpty()) CompareCatalog.all.take(2) else picks).take(maxSelection)
    }

    fun writeSelection(context: Context, selected: List<CompareMetric>) {
        NoopPrefs.of(context).edit()
            .putString(KEY_SELECTED, selected.joinToString(",") { it.id })
            .apply()
    }
}

// MARK: - Per-series model

/** Distinct, high-legibility categorical series colors (avoid the recovery/strain ramps). */
private val seriesPalette: List<Color> =
    listOf(Palette.accent, Palette.metricCyan, Palette.metricPurple, Palette.metricAmber)

/**
 * One selected metric, resolved over the active window: its descriptor, the windowed
 * (day,value) rows, a stable display color, and its real min/max.
 */
private data class CompareSeries(
    val metric: CompareMetric,
    val color: Color,
    val rows: List<Pair<String, Double>>,
) {
    val id: String get() = metric.id
    val values: List<Double> get() = rows.map { it.second }
    val realMin: Double get() = values.minOrNull() ?: 0.0
    val realMax: Double get() = values.maxOrNull() ?: 0.0

    /** Min–max normalize a value into 0…1 within this series' window. Flat → mid-line. */
    fun normalized(v: Double): Double {
        val lo = realMin
        val hi = realMax
        if (hi <= lo) return 0.5
        return ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0)
    }
}

// MARK: - Day arithmetic (fixed UTC, deterministic — mirrors compareDayParser/slice)

/** "yyyy-MM-dd" → ordinal day count (days since a fixed epoch), or null if unparseable. */
private fun dayOrdinal(day: String): Long? {
    val parts = day.split("-")
    if (parts.size != 3) return null
    val y = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    val d = parts[2].toIntOrNull() ?: return null
    if (m !in 1..12 || d < 1) return null
    // Howard Hinnant's days-from-civil — monotonic proleptic Gregorian day number.
    var yy = y
    var mm = m
    if (mm <= 2) { yy -= 1; mm += 12 }
    val era = (if (yy >= 0) yy else yy - 399) / 400
    val yoe = yy - era * 400
    val doy = (153 * (mm - 3) + 2) / 5 + d - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era.toLong() * 146097L + doe - 719468L
}

// MARK: - Correlation engine (ported from StrandAnalytics/CorrelationEngine.swift)

private data class Correlation(val r: Double, val n: Int)

private object CorrelationEngine {
    /** Inner-join two day-keyed series on the day key → (x, y) pairs sorted by day. */
    fun alignByDay(
        a: List<Pair<String, Double>>,
        b: List<Pair<String, Double>>,
    ): List<Pair<Double, Double>> {
        val mapA = HashMap<String, Double>()
        for ((day, v) in a) mapA[day] = v
        val mapB = HashMap<String, Double>()
        for ((day, v) in b) mapB[day] = v
        val common = mapA.keys.filter { mapB.containsKey(it) }.sorted()
        return common.map { mapA[it]!! to mapB[it]!! }
    }

    /** Pearson r over the pairs. Null when <3 pairs or either variable has zero variance. */
    fun pearson(xy: List<Pair<Double, Double>>): Correlation? {
        val n = xy.size
        if (n < 3) return null
        val nD = n.toDouble()
        var sumX = 0.0
        var sumY = 0.0
        for (p in xy) { sumX += p.first; sumY += p.second }
        val meanX = sumX / nD
        val meanY = sumY / nD
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (p in xy) {
            val dx = p.first - meanX
            val dy = p.second - meanY
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        if (sxx <= 0.0 || syy <= 0.0) return null
        var r = sxy / (sqrt(sxx) * sqrt(syy))
        if (r > 1.0) r = 1.0
        if (r < -1.0) r = -1.0
        return Correlation(r = r, n = n)
    }
}

// MARK: - Root

/**
 * CompareScreen — overlay 2–4 normalized signals and read their pairwise Pearson
 * correlations. Faithful port of CompareView.swift onto the locked Compose components.
 */
@Composable
fun CompareScreen(vm: AppViewModel) {
    val days by vm.recentDays.collectAsStateWithLifecycle()

    // Liquid finish (pilot pattern): the time-of-day sky settles behind the top of the screen, gated on the
    // same day-cycle-background preference the liquid Today honours. Off = the flat dark canvas path.
    val context = LocalContext.current
    val showDayCycleBackground = remember { NoopPrefs.showDayCycleBackground(context) }
    val skyBehindCards = remember { NoopPrefs.skyBehindCards(context) }

    val maxSelection = 4
    val minSelection = 2

    var range by remember { mutableStateOf(ComparePrefs.readRange(context)) }
    // Ordered selection (max 4). Drives both the legend order and color mapping.
    val selected = remember {
        mutableStateListOf<CompareMetric>().apply {
            addAll(ComparePrefs.readSelection(context, minSelection, maxSelection))
        }
    }
    // Full-history series per selected metric id (ascending by day).
    val fullSeries = remember { mutableStateMapOf<String, List<Pair<String, Double>>>() }
    var loadedOnce by remember { mutableStateOf(false) }

    // Load the full history for any selected metric not yet fetched, whenever the
    // selection set or the daily cache changes. Mirrors macOS `.task(id: selectionKey)`.
    val selectionKey = selected.joinToString("|") { it.id }
    LaunchedEffect(selectionKey, days) {
        for (metric in selected) {
            // Always (re)load derived-from-daily my-whoop series when the cache grew;
            // metricSeries-only metrics are loaded once.
            val pick = if (metric.source == "my-whoop") CompareCatalog.dailyPick(metric.key) else null
            val needsLoad = !fullSeries.containsKey(metric.id) ||
                (pick != null && fullSeries[metric.id].isNullOrEmpty())
            if (needsLoad) {
                fullSeries[metric.id] = loadFullSeries(vm, metric, days)
            }
        }
        loadedOnce = true
    }

    // ── Windowing (RELATIVE to each series' latest point, per macOS slice()).
    fun slice(full: List<Pair<String, Double>>, r: CompareRange): List<Pair<String, Double>> {
        val n = r.days ?: return full
        val lastDay = full.lastOrNull()?.first ?: return emptyList()
        val lastOrd = dayOrdinal(lastDay) ?: return emptyList()
        val cutoff = lastOrd - (n - 1)
        return full.filter { (day, _) ->
            val o = dayOrdinal(day) ?: return@filter false
            o >= cutoff
        }
    }

    // The range actually used for a series: the SELECTED range when it holds ≥1 point,
    // else the smallest LARGER range that does (so sparse metrics still overlay).
    fun effectiveRange(full: List<Pair<String, Double>>): CompareRange {
        if (full.isEmpty()) return range
        for (r in range.widening) if (slice(full, r).isNotEmpty()) return r
        return CompareRange.All
    }

    // Selected metrics resolved to windowed rows + stable colors, in pick order.
    val activeSeries: List<CompareSeries> = selected.mapIndexed { idx, metric ->
        val full = fullSeries[metric.id] ?: emptyList()
        val rows = slice(full, effectiveRange(full))
        CompareSeries(
            metric = metric,
            color = seriesPalette[idx % seriesPalette.size],
            rows = rows,
        )
    }

    val anyWidened = selected.any { metric ->
        val full = fullSeries[metric.id] ?: emptyList()
        full.isNotEmpty() && effectiveRange(full) != range
    }

    val rangePhrase = stringResource(range.phraseRes)
    val total = activeSeries.sumOf { it.rows.size }
    val captionRes = when {
        anyWidened && total == 1 -> R.string.ja_ext_g05_compare_caption_widened_one
        anyWidened -> R.string.ja_ext_g05_compare_caption_widened_other
        total == 1 -> R.string.ja_ext_g05_compare_caption_one
        else -> R.string.ja_ext_g05_compare_caption_other
    }
    val rangeCaption: String = stringResource(captionRes, total, activeSeries.size, rangePhrase)

    LazyScreenScaffold(
        title = stringResource(R.string.l10n_compare_screen_compare_8d105cf4),
        subtitle = stringResource(R.string.ja_ext_g05_compare_subtitle),
        // Liquid sky backdrop (LiquidScreenSky.kt) in the scaffold's topBackground slot, gated on the
        // day-cycle preference — the same pilot plumbing the liquid Today uses.
        topBackground = screenBackdropSlot(showDayCycleBackground, skyBehindCards),
        // Sky-behind-cards fills the viewport so the transparent cards reveal the sky the whole way
        // down (Today / Trends / Sleep / metric-detail parity - same two prefs, same two behaviours).
        fullBleedBackground = screenBackdropFullBleed(showDayCycleBackground, skyBehindCards),
    ) {

        // ── Metric picker section (chips + range control)
        item {
        val rangeLabels = CompareRange.entries.associateWith { stringResource(it.labelRes) }
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
            SectionHeader(
                stringResource(R.string.ja_ext_g05_metrics),
                overline = stringResource(R.string.ja_ext_g05_compare_overlay_limit),
            )
            NoopCard {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
                    SegmentedPillControl(
                        items = CompareRange.entries.toList(),
                        selection = range,
                        label = { rangeLabels.getValue(it) },
                        onSelect = {
                            range = it
                            ComparePrefs.writeRange(context, it)
                        },
                    )

                    // #492: this used to share a row with the segmented range picker. On narrow
                    // screens the picker consumed the width and collapsed "Add metric" into a
                    // one-character-wide column. Give the action its own trailing-aligned row so
                    // both controls retain their intended intrinsic width.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        AddMetricMenu(
                            selectedCount = selected.size,
                            maxSelection = maxSelection,
                            isSelected = { m -> selected.any { it.id == m.id } },
                            onToggle = { m ->
                                val existing = selected.firstOrNull { it.id == m.id }
                                if (existing != null) {
                                    selected.remove(existing)
                                } else if (selected.size < maxSelection) {
                                    selected.add(m)
                                }
                                ComparePrefs.writeSelection(context, selected)
                            },
                        )
                    }

                    if (selected.size >= minSelection) {
                        Text(
                            rangeCaption,
                            style = NoopType.footnote,
                            color = if (anyWidened) Palette.statusWarning else Palette.textTertiary,
                        )
                    }

                    if (selected.isEmpty()) {
                        Text(
                            stringResource(R.string.l10n_compare_screen_nothing_selected_yet_60968db6),
                            style = NoopType.subhead,
                            color = Palette.textTertiary,
                        )
                    } else {
                        FlowChips(
                            metrics = selected.toList(),
                            colorFor = { m ->
                                val i = selected.indexOfFirst { it.id == m.id }
                                if (i < 0) Palette.textSecondary else seriesPalette[i % seriesPalette.size]
                            },
                            onRemove = { m ->
                                selected.removeAll { it.id == m.id }
                                ComparePrefs.writeSelection(context, selected)
                            },
                        )
                    }
                }
            }
        }
        }

        if (selected.size < minSelection) {
            item {
                EmptyNote(stringResource(R.string.ja_ext_g05_compare_pick_two))
            }
        } else {
            val nonEmpty = activeSeries.filter { it.rows.isNotEmpty() }
            if (nonEmpty.isEmpty()) {
                if (loadedOnce) {
                    item {
                        DataPendingNote(
                            title = stringResource(R.string.l10n_compare_screen_compare_needs_at_least_two_metrics_2bfe1fad),
                            body = stringResource(R.string.ja_ext_g05_compare_empty_body),
                        )
                    }
                } else {
                    item { EmptyNote(stringResource(R.string.ja_ext_g05_compare_reading_history)) }
                }
            } else {
                item { OverlaySection(nonEmpty, range, anyWidened) }
                item { CorrelationSection(activeSeries, range) }
            }
        }
    }
}

// MARK: - Series loading

/**
 * Load the full history for [metric] (ascending by day). Mirrors macOS
 * repo.resolvedSeries(key, source) (PR#196): resolves across compatible sources freshest-wins —
 * imported WHOOP > NOOP-computed > declared-compatible Apple Health — and gap-fills from the
 * DailyMetric columns for the days the long-format metricSeries doesn't carry, so the screen shows
 * real on-device data even when only the daily cache (not the generic importer) has populated.
 */
private suspend fun loadFullSeries(
    vm: AppViewModel,
    metric: CompareMetric,
    @Suppress("UNUSED_PARAMETER") cachedDays: List<DailyMetric>,
): List<Pair<String, Double>> {
    // Wide window covering all of history (the macOS days = 4000 default).
    val to = todayDay(1)
    val from = todayDay(-4000)
    return vm.repo.resolvedSeries(metric.key, metric.source, from, to, strapDeviceId = vm.activeStrapId).values
}

/** "yyyy-MM-dd" for today offset by [deltaDays], fixed UTC. */
private fun todayDay(deltaDays: Int): String {
    val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
    cal.add(java.util.Calendar.DAY_OF_YEAR, deltaDays)
    return String.format(
        Locale.US,
        "%04d-%02d-%02d",
        cal.get(java.util.Calendar.YEAR),
        cal.get(java.util.Calendar.MONTH) + 1,
        cal.get(java.util.Calendar.DAY_OF_MONTH),
    )
}

// MARK: - Add-metric menu (grouped by category, ported from CompareView.addMenu)

@Composable
private fun AddMetricMenu(
    selectedCount: Int,
    maxSelection: Int,
    isSelected: (CompareMetric) -> Boolean,
    onToggle: (CompareMetric) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val atMax = selectedCount >= maxSelection
    val tint = if (atMax) Palette.textTertiary else Palette.accent

    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickableNoRippleLocal(enabled = !atMax) { expanded = true }
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Filled.Add,
                contentDescription = stringResource(R.string.l10n_compare_screen_add_a_metric_to_compare_e6a7c9f1),
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
            Text(
                stringResource(if (atMax) R.string.ja_ext_g05_compare_max_four else R.string.ja_ext_g05_compare_add_metric),
                style = NoopType.subhead,
                color = tint,
                maxLines = 1,
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(Palette.surfaceOverlay),
        ) {
            CompareCatalog.categories.forEach { categoryRes ->
                val metrics = CompareCatalog.inCategory(categoryRes)
                if (metrics.isNotEmpty()) {
                    Text(
                        stringResource(categoryRes).uppercase(Locale.getDefault()),
                        style = NoopType.overline,
                        color = Palette.textTertiary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    metrics.forEach { metric ->
                        val on = isSelected(metric)
                        val enabled = on || selectedCount < maxSelection
                        DropdownMenuItem(
                            enabled = enabled,
                            onClick = { onToggle(metric) },
                            leadingIcon = {
                                if (on) {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = Palette.accent,
                                        modifier = Modifier.size(16.dp),
                                    )
                                } else {
                                    Spacer(Modifier.size(16.dp))
                                }
                            },
                            text = {
                                Column {
                                    Text(
                                        stringResource(metric.titleRes),
                                        style = NoopType.body,
                                        color = if (enabled) Palette.textPrimary else Palette.textTertiary,
                                    )
                                    metric.noteRes?.let { noteRes ->
                                        Text(
                                            stringResource(noteRes),
                                            style = NoopType.footnote,
                                            color = Palette.textTertiary,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

// MARK: - Selected-metric chips (wrapping flow layout)

/** Removable chips for the active selection, tinted to each series' color. */
@Composable
private fun FlowChips(
    metrics: List<CompareMetric>,
    colorFor: (CompareMetric) -> Color,
    onRemove: (CompareMetric) -> Unit,
) {
    // Two-up rows keep the chips readable on phone widths (mirrors the adaptive grid).
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        metrics.chunked(2).forEach { rowChips ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowChips.forEach { metric ->
                    MetricChip(
                        modifier = Modifier.weight(1f),
                        title = stringResource(metric.titleRes),
                        color = colorFor(metric),
                        onRemove = { onRemove(metric) },
                    )
                }
                if (rowChips.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MetricChip(
    title: String,
    color: Color,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(50)
    // liquidPress on the whole pick chip, driven by the SAME interactionSource that drives its only tap
    // target (the remove ✕) — so pressing to remove settles the chip inward, the pilot's tappable-card feel.
    // The remove gesture is unchanged (still the ✕ tap → onRemove).
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .clip(shape)
            .liquidPress(interaction)
            .background(Palette.surfaceOverlay)
            .border(1.dp, color.copy(alpha = 0.4f), shape)
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            title,
            style = NoopType.subhead,
            color = Palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Filled.Close,
            contentDescription = stringResource(R.string.l10n_compare_screen_remove_title_ddb5361c, title),
            tint = Palette.textTertiary,
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onRemove,
                )
                .padding(3.dp),
        )
    }
}

// MARK: - Overlay chart section

@Composable
private fun OverlaySection(
    series: List<CompareSeries>,
    range: CompareRange,
    anyWidened: Boolean,
) {
    val rangePhrase = stringResource(range.phraseRes)
    val seriesTrailing = stringResource(
        if (series.size == 1) R.string.ja_ext_g05_compare_series_count_one else R.string.ja_ext_g05_compare_series_count_other,
        series.size,
    )
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        SectionHeader(stringResource(R.string.ja_ext_g05_compare_overlay_title), overline = rangePhrase, trailing = seriesTrailing)
        // Anchor the overlay card to the brand-green chrome world; each line keeps its own categorical
        // series colour so the overlaid lines stay distinguishable against the wash.
        NoopCard(tint = Palette.accent) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Overline(stringResource(R.string.ja_ext_g05_compare_normalized_overlay))
                Text(
                    stringResource(
                        if (anyWidened) R.string.ja_ext_g05_compare_norm_widened else R.string.ja_ext_g05_compare_norm_within,
                        rangePhrase,
                    ),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )

                OverlayChart(
                    series = series,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Metrics.chartHeight),
                )

                // Endpoint axis labels (low / high), mirroring the normalized macOS y-axis.
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.ja_ext_g05_compare_axis_low), style = NoopType.footnote, color = Palette.textTertiary)
                    Spacer(Modifier.weight(1f))
                    Text(stringResource(R.string.ja_ext_g05_compare_axis_high), style = NoopType.footnote, color = Palette.textTertiary)
                }

                HorizontalDivider(color = Palette.hairline)

                // Legend with real per-series min/max.
                Legend(series)
            }
        }
    }
}

/**
 * Multi-line normalized overlay drawn on a Compose Canvas. Each series is min–max
 * scaled into 0…1 within its own window, then placed on a shared day x-axis spanning
 * the union of all days present, so different units share one chart.
 */
@Composable
private fun OverlayChart(series: List<CompareSeries>, modifier: Modifier) {
    // PERF (#scroll-jank — drawing-bound): the old draw lambda re-parsed every day string (dayOrdinal)
    // and re-normalised every value on EVERY frame, then rebuilt each series' Path. Precompute the
    // expensive, size-INDEPENDENT part once per `series` change: the parsed (ordinal, normalized) pairs
    // and the shared x-domain. The math is byte-identical to the old per-point computation; only its
    // timing moves out of the hot draw loop.
    val prepared = remember(series) {
        // Per series: its rows reduced to (ordinal, norm0to1) pairs, dropping unparseable days exactly
        // as the old `mapNotNull { dayOrdinal(...) }` did — same order, same drop rule, same normalize.
        val perSeries = series.map { s ->
            val points = s.rows.mapNotNull { (day, value) ->
                val ord = dayOrdinal(day) ?: return@mapNotNull null
                OverlayPreparedPoint(
                    day = day,
                    ordinal = ord,
                    normalized = s.normalized(value).toFloat().coerceIn(0f, 1f),
                    value = value,
                )
            }
            OverlayPreparedSeries(color = s.color, points = points, source = s)
        }
        val dayOrdinals = linkedMapOf<String, Long>()
        perSeries.forEach { preparedSeries ->
            preparedSeries.points.forEach { point -> dayOrdinals[point.day] = point.ordinal }
        }
        val dayIndex = dayOrdinals.entries
            .map { it.key to it.value }
            .sortedBy { it.second }
        val allOrds = dayIndex.map { it.second }
        OverlayPrepared(
            minOrd = allOrds.minOrNull(),
            maxOrd = allOrds.maxOrNull(),
            dayIndex = dayIndex,
            perSeries = perSeries,
        )
    }
    var selectedDay by remember(prepared) { mutableStateOf<String?>(null) }

    fun selectDay(x: Float, width: Float) {
        selectedDay = nearestCompareDayForX(
            dayIndex = prepared.dayIndex,
            minOrd = prepared.minOrd,
            maxOrd = prepared.maxOrd,
            width = width,
            x = x,
        )
    }

    val selectionModifier = Modifier
        .pointerInput(prepared.dayIndex) {
            detectTapGestures(onTap = { offset -> selectDay(offset.x, size.width.toFloat()) })
        }
        .pointerInput(prepared.dayIndex) {
            detectHorizontalDragGestures(
                onDragStart = { start -> selectDay(start.x, size.width.toFloat()) },
                onHorizontalDrag = { change, _ ->
                    selectDay(change.position.x, size.width.toFloat())
                    change.consume()
                },
                onDragEnd = { selectedDay = null },
                onDragCancel = { selectedDay = null },
            )
        }

    // Build the per-series Paths in drawWithCache — rebuilt only when the prepared pairs or the canvas
    // size change (NOT on unrelated recompositions), instead of allocating a fresh Path every frame.
    Box(
        modifier = modifier.then(selectionModifier),
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val w = size.width
                    val h = size.height
                    val topPad = 6f
                    val usableH = (h - topPad * 2f).coerceAtLeast(1f)
                    val minOrd = prepared.minOrd
                    val maxOrd = prepared.maxOrd

                    // Pre-place each series' pixel points + Path once (size-dependent, so it lives here, keyed
                    // on size by drawWithCache). x/y formulas are identical to the old per-frame computation.
                    data class Built(val color: Color, val path: Path?, val singleDot: Offset?, val last: Offset?)
                    val built = if (minOrd != null && maxOrd != null) {
                        val span = (maxOrd - minOrd).coerceAtLeast(1L).toFloat()
                        prepared.perSeries.map { preparedSeries ->
                            val pts = preparedSeries.points.map { point ->
                                val x = if (maxOrd > minOrd) {
                                    (point.ordinal - minOrd).toFloat() / span * w
                                } else {
                                    w / 2f
                                }
                                val y = topPad + (1f - point.normalized) * usableH
                                Offset(x, y)
                            }
                            when {
                                pts.size < 2 -> Built(preparedSeries.color, null, pts.firstOrNull(), null)
                                else -> {
                                    val path = Path().apply {
                                        moveTo(pts.first().x, pts.first().y)
                                        for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                                    }
                                    Built(preparedSeries.color, path, null, pts.last())
                                }
                            }
                        }
                    } else {
                        emptyList()
                    }

                    val gridColor = Palette.hairline.copy(alpha = 0.4f)
                    val tipCore = Palette.tipCore

                    onDrawBehind {
                        if (w <= 0f || h <= 0f) return@onDrawBehind

                        // Faint low / mid / high gridlines.
                        for (f in listOf(0f, 0.5f, 1f)) {
                            val y = topPad + (1f - f) * usableH
                            drawLine(
                                color = gridColor,
                                start = Offset(0f, y),
                                end = Offset(w, y),
                                strokeWidth = 1f,
                            )
                        }

                        if (minOrd == null || maxOrd == null) return@onDrawBehind

                        built.forEach { b ->
                            if (b.singleDot != null) {
                                // A single point still renders as a dot so the series is visible.
                                drawCircle(b.color, radius = 3.5f, center = b.singleDot)
                                return@forEach
                            }
                            if (b.path != null) {
                                drawPath(
                                    path = b.path,
                                    color = b.color,
                                    style = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                )
                            }
                            // Bevel "now" end-cap on this series' latest point — soft halo + bright core + white centre.
                            b.last?.let { last ->
                                drawCircle(color = b.color.copy(alpha = 0.30f), radius = 8f, center = last)
                                drawCircle(color = b.color.copy(alpha = 0.65f), radius = 5f, center = last)
                                drawCircle(color = tipCore, radius = 2.2f, center = last)
                            }
                        }
                    }
                },
        )

        val selectedOrdinal = selectedDay?.let { day ->
            prepared.dayIndex.firstOrNull { it.first == day }?.second
        }
        if (selectedDay != null && selectedOrdinal != null && prepared.minOrd != null && prepared.maxOrd != null) {
            val selected = selectedDay!!
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas
                val minOrd = prepared.minOrd
                val maxOrd = prepared.maxOrd
                val span = (maxOrd - minOrd).coerceAtLeast(1L).toFloat()
                val x = if (maxOrd > minOrd) {
                    (selectedOrdinal - minOrd).toFloat() / span * w
                } else {
                    w / 2f
                }
                val topPad = 6f
                val usableH = (h - topPad * 2f).coerceAtLeast(1f)

                drawLine(
                    color = Palette.hairlineStrong,
                    start = Offset(x, 0f),
                    end = Offset(x, h),
                    strokeWidth = 1.dp.toPx(),
                )
                prepared.perSeries.forEach { preparedSeries ->
                    preparedSeries.pointsByDay[selected]?.let { point ->
                        val y = topPad + (1f - point.normalized) * usableH
                        drawCircle(
                            color = Palette.surfaceBase,
                            radius = 5.dp.toPx(),
                            center = Offset(x, y),
                        )
                        drawCircle(
                            color = preparedSeries.color,
                            radius = 3.5.dp.toPx(),
                            center = Offset(x, y),
                        )
                    }
                }
            }

            val selectedFraction = if (prepared.maxOrd > prepared.minOrd) {
                (selectedOrdinal - prepared.minOrd).toFloat() / (prepared.maxOrd - prepared.minOrd).toFloat()
            } else {
                0.5f
            }
            CompareChartTooltip(
                day = selected,
                series = prepared.perSeries,
                modifier = Modifier
                    .align(if (selectedFraction < 0.5f) Alignment.TopEnd else Alignment.TopStart)
                    .padding(4.dp),
            )
        }
    }
}

/** Pre-parsed overlay inputs (size-independent): the shared x-domain + each series' (ordinal, norm) pairs. */
private data class OverlayPrepared(
    val minOrd: Long?,
    val maxOrd: Long?,
    val dayIndex: List<Pair<String, Long>>,
    val perSeries: List<OverlayPreparedSeries>,
)

private data class OverlayPreparedPoint(
    val day: String,
    val ordinal: Long,
    val normalized: Float,
    val value: Double,
)

private data class OverlayPreparedSeries(
    val color: Color,
    val points: List<OverlayPreparedPoint>,
    val source: CompareSeries,
) {
    val pointsByDay: Map<String, OverlayPreparedPoint> = points.associateBy { it.day }
}

/**
 * Maps a chart x-coordinate to the nearest day that has at least one value. The union may be sparse
 * or irregular, so selecting by list index would snap to the wrong date; use the plotted day domain.
 * Ties choose the earlier day, matching the Apple Compare chart.
 */
internal fun nearestCompareDayForX(
    dayIndex: List<Pair<String, Long>>,
    minOrd: Long?,
    maxOrd: Long?,
    width: Float,
    x: Float,
): String? {
    if (dayIndex.isEmpty() || minOrd == null || maxOrd == null || width <= 0f) return null
    if (dayIndex.size == 1 || maxOrd <= minOrd) return dayIndex.first().first

    // Promote before division: Float rounding at an exact midpoint (e.g. 60f / 100f) can land just
    // above the tie and incorrectly select the later day.
    val fraction = (x.toDouble() / width.toDouble()).coerceIn(0.0, 1.0)
    val target = minOrd.toDouble() + fraction * (maxOrd - minOrd).toDouble()
    var low = 0
    var high = dayIndex.size
    while (low < high) {
        val mid = (low + high) / 2
        if (dayIndex[mid].second < target) low = mid + 1 else high = mid
    }
    if (low == 0) return dayIndex.first().first
    if (low == dayIndex.size) return dayIndex.last().first
    val before = dayIndex[low - 1]
    val after = dayIndex[low]
    return if (target - before.second <= after.second - target) before.first else after.first
}

@Composable
private fun CompareChartTooltip(
    day: String,
    series: List<OverlayPreparedSeries>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val unitSystem = UnitPrefs.system(context)
    val tempUnit = UnitPrefs.temperature(context)
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .width(220.dp)
            .clip(shape)
            .background(Palette.surfaceOverlay)
            .border(1.dp, Palette.hairline, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            prettyCompareDay(day),
            style = NoopType.footnote,
            color = Palette.textTertiary,
        )
        series.forEach { preparedSeries ->
            val source = preparedSeries.source
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(preparedSeries.color),
                )
                Text(
                    stringResource(source.metric.titleRes),
                    style = NoopType.caption,
                    color = Palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    preparedSeries.pointsByDay[day]?.value?.let {
                        source.metric.formatDisplay(it, unitSystem, tempUnit)
                    } ?: "—",
                    style = NoopType.captionNumber,
                    color = Palette.textPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}

// Device locale so the weekday/month names translate dynamically without freezing at class-init.
private fun prettyCompareDay(day: String): String {
    val locale = Locale.getDefault()
    val pattern = runCatching {
        android.text.format.DateFormat.getBestDateTimePattern(locale, "yMMMEd")
    }.getOrNull() ?: "EEE d MMM yyyy"
    return runCatching { LocalDate.parse(day).format(DateTimeFormatter.ofPattern(pattern, locale)) }.getOrDefault(day)
}

@Composable
private fun Legend(series: List<CompareSeries>) {
    // Imperial/Metric display preference (D#103). Only weight/lean mass (kg) and skin temp (°C) in the
    // catalog carry a convertible unit; the min–max labels re-label under the toggle. Display-only.
    val context = LocalContext.current
    val unitSystem = UnitPrefs.system(context)
    val tempUnit = UnitPrefs.temperature(context)
    Column {
        series.forEachIndexed { idx, s ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(14.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(s.color),
                )
                Text(
                    stringResource(s.metric.titleRes),
                    style = NoopType.subhead,
                    color = Palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(
                        R.string.l10n_compare_screen_s_metric_format_s_realmin_unitsystem_0da2a1f2,
                        s.metric.formatDisplay(s.realMin, unitSystem, tempUnit),
                        s.metric.formatDisplay(s.realMax, unitSystem, tempUnit),
                    ),
                    style = NoopType.captionNumber,
                    color = Palette.textSecondary,
                )
            }
            if (idx < series.size - 1) HorizontalDivider(color = Palette.hairline)
        }
    }
}

// MARK: - Pairwise correlation section

private data class PairResult(
    val a: CompareSeries,
    val b: CompareSeries,
    val r: Double,
    val n: Int,
) {
    val id: String get() = "${a.id}~${b.id}"
}

/** The pairwise Pearson scan over the non-empty series — strongest relationships first. */
private fun computePairResults(series: List<CompareSeries>): List<PairResult> {
    val s = series.filter { it.rows.isNotEmpty() }
    if (s.size < 2) return emptyList()
    val out = ArrayList<PairResult>()
    for (i in 0 until s.size - 1) {
        for (j in i + 1 until s.size) {
            val pairs = CorrelationEngine.alignByDay(s[i].rows, s[j].rows)
            if (pairs.size < 3) continue
            val c = CorrelationEngine.pearson(pairs) ?: continue
            out.add(PairResult(a = s[i], b = s[j], r = c.r, n = c.n))
        }
    }
    out.sortByDescending { abs(it.r) }
    return out
}

@Composable
private fun CorrelationSection(series: List<CompareSeries>, range: CompareRange) {
    // A stable fingerprint of the windowed series content; the scan recomputes only when
    // that content changes (selection / range / data updates), never on unrelated recompose.
    val key = series.joinToString("|") { s ->
        "${s.id}:${s.rows.size}:${s.rows.firstOrNull()?.first ?: ""}>${s.rows.lastOrNull()?.first ?: ""}"
    }
    val pairs = remember(key) { computePairResults(series) }

    val rangePhrase = stringResource(range.phraseRes)
    val pairsTrailing = if (pairs.isEmpty()) null else {
        stringResource(
            if (pairs.size == 1) R.string.ja_ext_g05_compare_pairs_one else R.string.ja_ext_g05_compare_pairs_other,
            pairs.size,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        SectionHeader(
            stringResource(R.string.ja_ext_g05_compare_how_they_move),
            overline = stringResource(R.string.ja_ext_g05_compare_pearson_overline, rangePhrase),
            trailing = pairsTrailing,
        )

        if (pairs.isEmpty()) {
            NoopCard {
                Text(
                    stringResource(R.string.l10n_compare_screen_not_enough_overlapping_days_between_these_44563110, rangePhrase),
                    style = NoopType.subhead,
                    color = Palette.textTertiary,
                )
            }
        } else {
            pairs.forEach { PairCard(it) }
        }
    }
}

@Composable
private fun PairCard(p: PairResult) {
    val tint = correlationColor(p.r)
    val titleA = stringResource(p.a.metric.titleRes)
    val titleB = stringResource(p.b.metric.titleRes)
    // Frosted card washed by the relationship's own colour (green positive / rose negative), with a
    // TrendChip surfacing the signed direction at a glance — Today's delta idiom, applied to r.
    NoopCard(tint = tint) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(p.a.color))
                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(p.b.color))
                }
                Text(
                    stringResource(R.string.l10n_compare_screen_p_a_metric_title_p_b_06c36e56, titleA, titleB),
                    style = NoopType.headline,
                    color = Palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TrendChip(text = signedR(p.r), color = tint)
                // Small liquid vessel accent for the headline single value: |r| fills the vessel in the
                // relationship's own tint, with the signed r rolled up over it (white, tabular, hit-
                // transparent so a tap falls through). Same r, same tint, same signedR formatting the plain
                // "r = …" readout used — just visualised as a headline vessel. STATIC (animated = false):
                // up to six of these render in a scrolling list, so they pose once (the pilot's small-gauge
                // static-raster rule) rather than each running a live clock.
                Box(modifier = Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                    LiquidVessel(
                        value = abs(p.r).coerceIn(0.0, 1.0),
                        tint = tint,
                        animated = false,
                        modifier = Modifier.size(38.dp),
                    )
                    CountUpText(
                        value = p.r,
                        format = { signedR(it) },
                        style = NoopType.number(12f, weight = FontWeight.Bold),
                        color = Color.White,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
            }

            Text(insightSentence(p), style = NoopType.subhead, color = Palette.textSecondary)

            val overlapText = if (abs(p.r) < 0.1) {
                stringResource(R.string.ja_ext_g05_compare_overlap_negligible, p.n)
            } else {
                stringResource(
                    R.string.l10n_compare_screen_p_n_overlapping_days_strengthword_p_8a8f56c7,
                    p.n,
                    strengthText(p.r),
                    directionText(p.r),
                ).replace("  ", " ")
            }
            Text(
                overlapText,
                style = NoopType.footnote,
                color = Palette.textTertiary,
            )
        }
    }
}

// MARK: - Insight language (ported from CompareView)

@Composable
private fun insightSentence(p: PairResult): String {
    val titleA = stringResource(p.a.metric.titleRes)
    val titleB = stringResource(p.b.metric.titleRes)
    val rFormatted = signedR(p.r)
    if (abs(p.r) < 0.1) {
        return stringResource(R.string.ja_ext_g05_compare_insight_negligible, titleA, titleB, rFormatted, p.n)
    }
    val strength = strengthText(p.r)
    val direction = directionText(p.r)
    if (abs(p.r) < 0.3) {
        return stringResource(R.string.ja_ext_g05_compare_insight_weak, titleA, titleB, rFormatted, strength, direction, p.n)
    }
    val locale = Locale.getDefault()
    val aT = if (locale.language == "ja") titleA else titleA.lowercase(locale)
    val bT = if (locale.language == "ja") titleB else titleB.lowercase(locale)
    val res = if (p.r < 0) R.string.ja_ext_g05_compare_insight_fall else R.string.ja_ext_g05_compare_insight_rise
    return stringResource(res, titleA, titleB, rFormatted, strength, direction, p.n, aT, bT)
}

private fun signedR(r: Double): String {
    val sign = if (r >= 0) "+" else "−"
    return sign + java.lang.String.format(Locale.US, "%.2f", abs(r))
}

@Composable
private fun strengthText(r: Double): String {
    val a = abs(r)
    return when {
        a < 0.3 -> stringResource(R.string.ja_ext_g05_compare_strength_weak)
        a < 0.5 -> stringResource(R.string.ja_ext_g05_compare_strength_moderate)
        a < 0.7 -> stringResource(R.string.ja_ext_g05_compare_strength_strong)
        else -> stringResource(R.string.ja_ext_g05_compare_strength_very_strong)
    }
}

@Composable
private fun directionText(r: Double): String {
    val res = if (r >= 0) R.string.ja_ext_g05_compare_dir_positive else R.string.ja_ext_g05_compare_dir_negative
    return stringResource(res)
}

private fun correlationColor(r: Double): Color {
    val base = if (r >= 0) Palette.statusPositive else Palette.statusCritical
    return base.copy(alpha = 0.55f + 0.45f * abs(r).coerceAtMost(1.0).toFloat())
}

// MARK: - Empty-state note (replaces the macOS ComingSoon placeholder inline)

@Composable
private fun EmptyNote(text: String) {
    NoopCard {
        Text(
            text,
            style = NoopType.subhead,
            color = Palette.textTertiary,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// MARK: - Local interaction helper (clickable without ripple, optionally disabled)

@Composable
private fun Modifier.clickableNoRippleLocal(enabled: Boolean, onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this.then(
        Modifier.clickable(
            enabled = enabled,
            indication = null,
            interactionSource = interaction,
            onClick = onClick,
        ),
    )
}
