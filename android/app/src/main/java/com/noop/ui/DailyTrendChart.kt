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
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.Dp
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
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        NoopCard(padding = Metrics.space4) {
            TextButton(modifier = Modifier.fillMaxWidth().heightIn(min = Metrics.minTouchTarget), onClick = { metricMenu = true }) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.trends_metric_label), style = NoopType.caption, color = Palette.textSecondary)
                    Text(stringResource(metric.title), style = NoopType.headline, color = Palette.textPrimary)
                }
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Palette.textSecondary)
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
        Box(Modifier.align(Alignment.End)) {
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
    explanationMetric: MetricId? = null,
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
    val showMiddleTick = bounds?.let { (low, high) ->
        val middle = format((low + high) / 2)
        middle != format(low) && middle != format(high)
    } ?: false
    val chartHeight = Metrics.compactChartHeight + Metrics.space24
    val showDailyTicks = window.dayCount in 2L..7L && LocalConfiguration.current.fontScale <= 1.3f
    val selectedPoint = points.getOrNull(selected).takeUnless { loading || failed }
    val explanation = rememberMetricExplanationState()
    fun sourceLabel(point: DailyTrendPoint): DisplayText =
        if (BuildConfig.ENABLE_DEMO) DisplayText.Resource(R.string.trends_demo_source)
        else (point.source?.let { provenanceDisplayLabel(it, activeDevice) } as? DisplayText.Resource)
            ?: DisplayText.Resource(R.string.trends_unknown_source)

    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        NoopCard {
            Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                Text(stringResource(R.string.trends_metric_unit, title, unit), style = NoopType.subhead, color = Palette.textSecondary)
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
                        val latest = points.last()
                        Text(stringResource(R.string.explore_latest), style = NoopType.caption, color = Palette.textSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space6), verticalAlignment = Alignment.Bottom) {
                            Text(format(latest.value), style = NoopType.display(44f), color = Palette.textPrimary)
                            Text(unit, style = NoopType.body, color = Palette.textSecondary, modifier = Modifier.padding(bottom = Metrics.space6))
                        }
                        Text(
                            listOf(formatDay(latest.day), sourceLabel(latest).resolve()).joinToString(" · "),
                            style = NoopType.caption, color = Palette.textSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                            Column(
                                modifier = Modifier.height(chartHeight),
                                verticalArrangement = if (bounds.first == bounds.second) Arrangement.Center
                                    else Arrangement.SpaceBetween,
                                horizontalAlignment = Alignment.End,
                            ) {
                                Text(format(bounds.second), style = NoopType.footnote, color = Palette.textSecondary)
                                if (bounds.first != bounds.second) {
                                    if (showMiddleTick) {
                                        Text(format((bounds.first + bounds.second) / 2), style = NoopType.footnote, color = Palette.textSecondary)
                                    }
                                    Text(format(bounds.first), style = NoopType.footnote, color = Palette.textSecondary)
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                DailyTrendPlot(window, bounds, color, bar, selected, showMiddleTick, chartHeight) { index ->
                                    announceSelection = false
                                    selectedDay = points[index].day.toString()
                                }
                                if (showDailyTicks) {
                                    Row(Modifier.fillMaxWidth()) {
                                        for (offset in 0L until window.dayCount) {
                                            Text(window.start.plusDays(offset).format(DateTimeFormatter.ofPattern("d", locale)),
                                                Modifier.weight(1f), style = NoopType.footnote, color = Palette.textSecondary,
                                                textAlign = TextAlign.Center)
                                        }
                                    }
                                } else Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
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
                        if (showDailyTicks) {
                            Text(stringResource(R.string.trends_date_bounds, formatDay(window.start), formatDay(window.end)),
                                style = NoopType.caption, color = Palette.textSecondary)
                        }
                        Text(
                            stringResource(R.string.trends_coverage, points.size, window.dayCount - points.size),
                            style = NoopType.caption,
                            color = Palette.textSecondary,
                        )
                    }
                }
            }
        }
        if (selectedPoint != null) {
            NoopCard {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                    val point = selectedPoint
                    val source = sourceLabel(point).resolve()
                    Text(stringResource(R.string.trends_selected_reading), style = NoopType.caption, color = Palette.accent)
                    Text(
                        stringResource(R.string.trends_point_readout,
                            formatDay(point.day), format(point.value), unit, source),
                        modifier = Modifier.semantics {
                            if (announceSelection) liveRegion = LiveRegionMode.Polite
                        },
                        color = Palette.textPrimary,
                        style = NoopType.headline,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                        TextButton(modifier = Modifier.weight(1f).heightIn(min = Metrics.minTouchTarget),
                            onClick = {
                                announceSelection = true
                                selectedDay = points[selected - 1].day.toString()
                            },
                            enabled = selected > 0,
                        ) {
                            Text(stringResource(R.string.trends_previous_reading))
                        }
                        TextButton(modifier = Modifier.weight(1f).heightIn(min = Metrics.minTouchTarget),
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
        if (onOpenDetail != null || explanationMetric != null) {
            NoopCard(padding = Metrics.space8) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(start = Metrics.space8)) {
                        if (explanationMetric != null && !loading && !failed) {
                            Text(stringResource(R.string.metric_explanation_about, title), style = NoopType.headline, color = Palette.textPrimary)
                        }
                        if (onOpenDetail != null) {
                            TextButton(onClick = onOpenDetail, modifier = Modifier.heightIn(min = Metrics.minTouchTarget)) {
                                Text(stringResource(R.string.metric_explanation_open_detail, title), modifier = Modifier.weight(1f))
                                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = Palette.textSecondary)
                            }
                        }
                    }
                    if (explanationMetric != null && !loading && !failed) {
                        MetricExplanationAction(
                            explanationMetric,
                            MetricExplanationContext(
                                title = DisplayText.Dynamic(title),
                                value = selectedPoint?.let { DisplayText.Dynamic(format(it.value)) },
                                unit = DisplayText.Dynamic(unit),
                                period = DisplayText.Dynamic(selectedPoint?.let { formatDay(it.day) }
                                    ?: "${formatDay(window.start)} – ${formatDay(window.end)}"),
                                source = selectedPoint?.let(::sourceLabel),
                                demo = BuildConfig.ENABLE_DEMO,
                                availability = if (selectedPoint == null) MetricAvailability.Missing else MetricAvailability.Available,
                            ),
                            explanation,
                        )
                    }
                }
            }
        }
    }
    MetricExplanationSheet(explanation)
}

@Composable
private fun DailyTrendPlot(
    window: DailyTrendWindow,
    bounds: Pair<Double, Double>,
    color: Color,
    bar: Boolean,
    selected: Int,
    showMiddleTick: Boolean,
    chartHeight: Dp,
    onSelect: (Int) -> Unit,
) {
    val points = window.points
    val fractions = remember(window) { points.map { window.fraction(it.day) } }
    val segments = remember(window) { window.segments }
    val selectPoint by rememberUpdatedState(onSelect)
    val outline = Palette.textPrimary
    val grid = Palette.hairlineStrong
    val padding = Metrics.space8
    fun selectNearest(x: Float) {
        fractions.indices.minByOrNull { abs(fractions[it] - x) }?.let(selectPoint)
    }

    Canvas(Modifier.fillMaxWidth().height(chartHeight)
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
        val gridPositions = when {
            span == 0.0 -> listOf(0.5f)
            showMiddleTick -> listOf(0f, 0.5f, 1f)
            else -> listOf(0f, 1f)
        }
        gridPositions.forEach { fraction ->
            val y = inset + plotHeight * fraction
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = Metrics.divider.toPx())
        }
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
                if (segment.first == segment.last || points.size <= 30) {
                    for (index in segment) drawCircle(color, inset / 3f, positions[index])
                }
            }
        }
        positions.getOrNull(selected)?.let { point ->
            drawCircle(outline, inset / 2f, point)
            drawCircle(color, inset / 3f, point)
        }
    }
}
