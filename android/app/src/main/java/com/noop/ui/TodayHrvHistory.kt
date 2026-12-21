package com.noop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.noop.BuildConfig
import com.noop.R
import com.noop.data.DailyMetric
import com.noop.data.WhoopRepository
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException

/** Calendar-aligned positions preserve unobserved nights and single readings. */
internal fun hrvCalendarPoints(
    end: LocalDate,
    points: List<WhoopRepository.ResolvedMetricPoint>,
): List<WhoopRepository.ResolvedMetricPoint?> {
    val byDay = points.filter { it.value.isFinite() }.associateBy { it.day }
    return (6 downTo 0).map { offset -> byDay[end.minusDays(offset.toLong()).toString()] }
}

@Composable
internal fun TodayHrvHistory(
    viewModel: AppViewModel,
    days: List<DailyMetric>,
    selectedDay: LocalDate,
    onOpenMetric: (String) -> Unit,
) {
    val registeredSource by viewModel.activeStrapIdFlow.collectAsStateWithLifecycle()
    val source = registeredSource ?: viewModel.activeStrapId
    val first = selectedDay.minusDays(6)
    var points by remember(source, selectedDay, days) { mutableStateOf<List<WhoopRepository.ResolvedMetricPoint>?>(null) }
    var failed by remember(source, selectedDay, days) { mutableStateOf(false) }
    LaunchedEffect(source, selectedDay, days) {
        failed = false
        try {
            points = viewModel.repo.resolvedSeries(
                "hrv", WhoopRepository.WHOOP_SOURCE, first.toString(), selectedDay.toString(),
                strapDeviceId = source,
            ).points
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            points = null
            failed = true
        }
    }
    val calendar = hrvCalendarPoints(selectedDay, points.orEmpty())
    val dateFormat = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val unit = stringResource(R.string.today_unit_ms)
    val title = stringResource(R.string.today_metric_hrv)
    val empty = stringResource(R.string.today_no_data)
    val description = calendar.mapIndexed { index, point ->
        val date = first.plusDays(index.toLong()).format(dateFormat)
        val reading = point?.let { "${it.value.roundToInt()} $unit · ${todayHistorySourceLabel(it.source, source)}" } ?: empty
        "$date: $reading"
    }.joinToString("; ")
    val observed = calendar.filterNotNull()
    NoopCard(modifier = Modifier.clickable(
        onClickLabel = stringResource(R.string.today_action_open_detail, title),
    ) { onOpenMetric("hrv") }, padding = Metrics.space12) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            Row(modifier = Modifier.fillMaxWidth().heightIn(min = Metrics.space24), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(listOf(title, stringResource(R.string.trends_period_days, 7)).joinToString(" · "), style = NoopType.headline, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                Text(unit, style = NoopType.caption, color = Palette.textSecondary)
            }
            if (observed.isEmpty()) {
                val message = when {
                    failed -> stringResource(R.string.trends_failed_series)
                    points == null -> stringResource(R.string.trends_loading_series)
                    else -> empty
                }
                Text(message, style = NoopType.body, color = Palette.textSecondary)
            } else {
                val low = observed.minOf { it.value }
                val high = observed.maxOf { it.value }
                val spread = high - low
                val color = Palette.accent
                val grid = Palette.hairline
                val dark = !Palette.isLight
                Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                    Column(
                        modifier = Modifier.height(Metrics.trendStripHeight),
                        verticalArrangement = if (spread == 0.0) Arrangement.Center else Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(high.roundToInt().toString(), style = NoopType.caption, color = Palette.textSecondary)
                        if (spread > 0) Text(low.roundToInt().toString(), style = NoopType.caption, color = Palette.textSecondary)
                    }
                Canvas(Modifier.weight(1f).height(Metrics.trendStripHeight).semantics { contentDescription = description }) {
                    val inset = Metrics.space4.toPx()
                    fun position(index: Int, point: WhoopRepository.ResolvedMetricPoint): Offset = Offset(
                        inset + index * (size.width - 2 * inset) / 6f,
                        if (spread == 0.0) size.height / 2 else size.height - inset - ((point.value - low) / spread).toFloat() * (size.height - 2 * inset),
                    )
                    for (fraction in listOf(0f, .5f, 1f)) {
                        val y = inset + fraction * (size.height - 2 * inset)
                        drawLine(grid, Offset(inset, y), Offset(size.width - inset, y), Metrics.divider.toPx())
                    }
                    calendar.forEachIndexed { index, point ->
                        if (point != null) {
                            val current = position(index, point)
                            val previous = calendar.getOrNull(index - 1)
                            if (previous != null) {
                                val start = position(index - 1, previous)
                                if (dark) drawLine(color.copy(alpha = .19f), start, current, Metrics.space6.toPx(), StrokeCap.Round)
                                drawLine(color, start, current, Metrics.space2.toPx(), StrokeCap.Round)
                            }
                            drawCircle(color, Metrics.space2.toPx(), current)
                        }
                    }
                }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(first.format(dateFormat), style = NoopType.caption, color = Palette.textSecondary)
                Text(selectedDay.format(dateFormat), style = NoopType.caption, color = Palette.textSecondary)
            }
            if (observed.isNotEmpty()) {
                val sources = observed.map { todayHistorySourceLabel(it.source, source) }.distinct().joinToString(" · ")
                Text(sources, style = NoopType.caption, color = Palette.textSecondary)
            }
        }
    }
}

@Composable
internal fun todayHistorySourceLabel(raw: String, source: String): String {
    if (BuildConfig.ENABLE_DEMO) return stringResource(R.string.trends_demo_source)
    return when (val label = provenanceDisplayLabel(raw, source)) {
        is DisplayText.Dynamic -> stringResource(R.string.trends_unknown_source)
        is DisplayText.Resource -> stringResource(label.id, *label.args.toTypedArray())
    }
}

/** Resolve only a provider whose stored reading matches the displayed value and date. */
@Composable
internal fun todayVitalSourceLabel(
    viewModel: AppViewModel,
    days: List<DailyMetric>,
    key: String,
    date: String?,
    value: Double?,
): String? {
    val registeredSource by viewModel.activeStrapIdFlow.collectAsStateWithLifecycle()
    val source = registeredSource ?: viewModel.activeStrapId
    var raw by remember(source, days, key, date, value) { mutableStateOf<String?>(null) }
    LaunchedEffect(source, days, key, date, value) {
        if (date != null && value != null) {
            try {
                raw = viewModel.repo.resolvedSeries(key, WhoopRepository.WHOOP_SOURCE, date, date,
                    strapDeviceId = source).points.firstOrNull { it.day == date && it.value == value }?.source
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                raw = null
            }
        }
    }
    if (value == null) return null
    return raw?.let { todayHistorySourceLabel(it, source) }
        ?: stringResource(R.string.trends_unknown_source)
}
