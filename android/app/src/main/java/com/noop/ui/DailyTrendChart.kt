package com.noop.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.noop.BuildConfig
import com.noop.R
import com.noop.data.DailyMetric
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.DateTimeParseException
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class DailyTrendMetric(
    @StringRes val title: Int,
    val detailKey: String,
    val value: (DailyMetric) -> Double?,
) {
    Charge(R.string.trends_charge, "recovery", { it.recovery }),
    Effort(R.string.trends_effort, "strain", { it.strain }),
    Rest(R.string.trends_rest, "rest", { null }),
    Hrv(R.string.trends_hrv_full, "hrv", { it.avgHrv }),
    RestingHr(R.string.trends_resting_hr_full, "rhr", { it.restingHr?.toDouble() }),
}

internal data class DailyTrendPoint(val day: LocalDate, val value: Double, val source: String? = null)

internal data class DailyTrendWindow(
    val start: LocalDate,
    val end: LocalDate,
    val points: List<DailyTrendPoint>,
) {
    val dayCount: Long get() = end.toEpochDay() - start.toEpochDay() + 1

    fun fraction(day: LocalDate): Float =
        ((day.toEpochDay() - start.toEpochDay() + 0.5) / dayCount).toFloat()

    val segments: List<IntRange> get() {
        var segment = 0
        val ids = points.mapIndexed { index, point ->
            if (index > 0 && point.day != points[index - 1].day.plusDays(1)) segment++
            segment.toString()
        }
        return lineChartSegmentRanges(points.size, ids)
    }
}

internal fun dailyTrendWindow(
    points: List<DailyTrendPoint>,
    today: LocalDate,
    days: Int?,
): DailyTrendWindow {
    val valid = points.filter { it.value.isFinite() && it.day <= today }.sortedBy { it.day }
    val start = days?.let { today.minusDays(it.toLong() - 1) } ?: valid.firstOrNull()?.day ?: today
    return DailyTrendWindow(start, today, valid.filter { it.day >= start })
}

internal fun parseDailyTrendDate(day: String): LocalDate? = try {
    LocalDate.parse(day)
} catch (_: DateTimeParseException) {
    null
}

@Composable
internal fun DailyTrendSelector(
    metric: DailyTrendMetric,
    onMetric: (DailyTrendMetric) -> Unit,
    days: Int?,
    onDays: (Int?) -> Unit,
) {
    var metricMenu by remember { mutableStateOf(false) }
    var periodMenu by remember { mutableStateOf(false) }
    val periods = listOf(7, 30, 90)
    val compactLayout = LocalConfiguration.current.fontScale < 1.5f
    val periodLabels = periods.associateWith { stringResource(R.string.trends_period_days, it) }
    Column {
        Box {
            TextButton(modifier = Modifier.heightIn(min = Metrics.minTouchTarget), onClick = { metricMenu = true }) {
                Text(stringResource(R.string.trends_pick_metric, stringResource(metric.title)))
            }
            DropdownMenu(expanded = metricMenu, onDismissRequest = { metricMenu = false }) {
                DailyTrendMetric.entries.forEach { option ->
                    DropdownMenuItem(text = { Text(stringResource(option.title)) }, onClick = {
                        metricMenu = false
                        onMetric(option)
                    })
                }
            }
        }
        if (compactLayout) {
            SegmentedPillControl(
                items = periods,
                selection = days ?: 0,
                label = periodLabels::getValue,
                adaptsToAvailableWidth = true,
                controlHeight = Metrics.minTouchTarget,
                onSelect = { onDays(it) },
            )
        }
        Box {
            TextButton(modifier = Modifier.heightIn(min = Metrics.minTouchTarget), onClick = { periodMenu = true }) {
                Text(when (days) {
                    180, 365 -> stringResource(R.string.trends_period_days, days)
                    null -> stringResource(R.string.trends_all_history)
                    else -> if (compactLayout) stringResource(R.string.trends_more_periods)
                    else stringResource(R.string.trends_period_days, days)
                })
            }
            DropdownMenu(expanded = periodMenu, onDismissRequest = { periodMenu = false }) {
                val options = if (compactLayout) listOf(180, 365, null) else periods + listOf(180, 365, null)
                options.forEach { option ->
                    DropdownMenuItem(text = {
                        Text(option?.let { stringResource(R.string.trends_period_days, it) }
                            ?: stringResource(R.string.trends_all_history))
                    }, onClick = {
                        periodMenu = false
                        onDays(option)
                    })
                }
            }
        }
    }
}

@Composable
internal fun DailyTrendCard(
    title: String,
    unit: String,
    window: DailyTrendWindow,
    color: Color,
    bar: Boolean,
    format: (Double) -> String,
    activeDevice: String,
    loading: Boolean = false,
    failed: Boolean = false,
    onOpenDetail: (() -> Unit)? = null,
) {
    var selectedDay by rememberSaveable { mutableStateOf<String?>(null) }
    var announceSelection by remember { mutableStateOf(false) }
    val points = window.points
    val selected = points.indexOfFirst { it.day.toString() == selectedDay }
        .takeIf { it >= 0 } ?: points.lastIndex
    val locale = LocalConfiguration.current.locales[0]
    val formatter = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    fun formatDay(day: LocalDate) = day.format(formatter)
    val values = remember(points) { points.map { it.value } }
    val bounds = remember(values, bar) { yBounds(values, if (bar) 0.0..0.0 else null) }

    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            Text(stringResource(R.string.trends_metric_unit, title, unit), style = NoopType.headline, color = Palette.textPrimary)
            if (onOpenDetail != null) {
                TextButton(onClick = onOpenDetail, modifier = Modifier.heightIn(min = Metrics.minTouchTarget)) {
                    Text(stringResource(R.string.metric_explanation_open_detail, title))
                }
            }
            if (loading || failed || bounds == null) {
                Text(
                    stringResource(R.string.trends_date_bounds, formatDay(window.start), formatDay(window.end)),
                    style = NoopType.body,
                    color = Palette.textSecondary,
                )
            }
            when {
                loading -> Text(stringResource(R.string.trends_loading_series), color = Palette.textSecondary)
                failed -> DesignStateMessage(DesignMessageKind.Error, stringResource(R.string.trends_failed_series))
                bounds == null -> DesignStateMessage(DesignMessageKind.Empty, stringResource(R.string.trends_empty_period))
                else -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                        Column(
                            modifier = Modifier.height(Metrics.chartHeight),
                            verticalArrangement = if (bounds.first == bounds.second) Arrangement.Center
                                else Arrangement.SpaceBetween,
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text(format(bounds.second), style = NoopType.footnote, color = Palette.textSecondary)
                            if (bounds.first != bounds.second) {
                                Text(format(bounds.first), style = NoopType.footnote, color = Palette.textSecondary)
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            DailyTrendPlot(window, bounds, color, bar, selected) { index ->
                                announceSelection = false
                                selectedDay = points[index].day.toString()
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                                Text(formatDay(window.start), Modifier.weight(1f),
                                    style = NoopType.footnote, color = Palette.textSecondary)
                                if (window.start != window.end) {
                                    Text(formatDay(window.end), Modifier.weight(1f),
                                        style = NoopType.footnote, color = Palette.textSecondary,
                                        textAlign = TextAlign.End)
                                }
                            }
                        }
                    }
                    Text(
                        stringResource(R.string.trends_coverage, points.size, window.dayCount - points.size),
                        color = Palette.textSecondary,
                    )
                    val point = points[selected]
                    val source = if (BuildConfig.ENABLE_DEMO) stringResource(R.string.trends_demo_source)
                    else when (val label = point.source?.let { provenanceDisplayLabel(it, activeDevice) }) {
                        is DisplayText.Resource -> stringResource(label.id, *label.args.toTypedArray())
                        else -> stringResource(R.string.trends_unknown_source)
                    }
                    Text(
                        stringResource(R.string.trends_point_readout,
                            formatDay(point.day), format(point.value), unit, source),
                        modifier = Modifier.semantics {
                            if (announceSelection) liveRegion = LiveRegionMode.Polite
                        },
                        color = Palette.textPrimary,
                    )
                    Column {
                        TextButton(modifier = Modifier.heightIn(min = Metrics.minTouchTarget),
                            onClick = {
                                announceSelection = true
                                selectedDay = points[selected - 1].day.toString()
                            },
                            enabled = selected > 0,
                        ) {
                            Text(stringResource(R.string.trends_previous_reading))
                        }
                        TextButton(modifier = Modifier.heightIn(min = Metrics.minTouchTarget),
                            onClick = {
                                announceSelection = true
                                selectedDay = points[selected + 1].day.toString()
                            },
                            enabled = selected < points.lastIndex,
                        ) {
                            Text(stringResource(R.string.trends_next_reading))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DailyTrendPlot(
    window: DailyTrendWindow,
    bounds: Pair<Double, Double>,
    color: Color,
    bar: Boolean,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    val points = window.points
    val fractions = remember(window) { points.map { window.fraction(it.day) } }
    val segments = remember(window) { window.segments }
    val selectPoint by rememberUpdatedState(onSelect)
    val outline = Palette.textPrimary
    val padding = Metrics.space8
    fun selectNearest(x: Float) {
        fractions.indices.minByOrNull { abs(fractions[it] - x) }?.let(selectPoint)
    }

    Canvas(Modifier.fillMaxWidth().height(Metrics.chartHeight)
        .pointerInput(fractions) {
            detectTapGestures { tap -> selectNearest(tap.x / size.width) }
        }
        .pointerInput(fractions) {
            detectHorizontalDragGestures(
                onDragStart = { start -> selectNearest(start.x / size.width) },
                onHorizontalDrag = { change, _ -> selectNearest(change.position.x / size.width) },
            )
        },
    ) {
        val inset = padding.toPx()
        val plotHeight = (size.height - 2 * inset).coerceAtLeast(1f)
        val span = bounds.second - bounds.first
        val positions = points.mapIndexed { index, point ->
            val fraction = if (span > 0) ((point.value - bounds.first) / span).toFloat() else 0.5f
            Offset(size.width * fractions[index], inset + (1f - fraction) * plotHeight)
        }
        if (bar) {
            val width = size.width / window.dayCount.toFloat() * 0.65f
            val zero = inset + plotHeight * (bounds.second / span).toFloat()
            positions.forEach { point ->
                val height = abs(zero - point.y)
                if (height == 0f) drawCircle(color, minOf(inset / 4f, width / 2f), point)
                else drawRect(color, Offset(point.x - width / 2f, minOf(point.y, zero)), Size(width, height))
            }
        } else {
            for (segment in segments) {
                for (index in segment.first until segment.last) {
                    drawLine(color, positions[index], positions[index + 1], strokeWidth = inset / 3f)
                }
                if (segment.first == segment.last) drawCircle(color, inset / 3f, positions[segment.first])
            }
        }
        positions.getOrNull(selected)?.let { point ->
            drawCircle(outline, inset / 2f, point)
            drawCircle(color, inset / 3f, point)
        }
    }
}
