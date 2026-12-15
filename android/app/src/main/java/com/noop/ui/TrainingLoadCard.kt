package com.noop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton
import com.noop.R
import com.noop.analytics.TrainingLoadEngine
import com.noop.data.DailyMetric
import kotlin.math.max

/**
 * Training Load card (CTL / ATL / TSB) — the first UI surface for [TrainingLoadEngine], twin of the
 * Apple `TrainingLoadCard`. Overlays chronic load (CTL, 42-day fitness proxy) and acute load (ATL,
 * 7-day fatigue proxy) on ONE shared y-scale, so the vertical gap between the lines reads as the TSB /
 * "form" (CTL − ATL), surfaced as the headline number + a footer stat.
 *
 * Descriptive only: CTL/ATL/TSB never feed the Charge/Readiness score, and the load is NOOP's daily
 * Effort/strain — not TRIMP. Long-horizon by nature, so it models the full history (not the range
 * window) and shows an honest "needs N more days" state until 14+ contiguous days exist.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrainingLoadCard(days: List<DailyMetric>, modifier: Modifier = Modifier) {
    // Model straight from the training-load engine — NOT the paired evaluateWithTrainingLoad, which
    // would also run the full Readiness synthesis this card never uses. DailyMetric.strain is the load.
    val result = remember(days) {
        TrainingLoadEngine.evaluate(days.map { TrainingLoadEngine.DailyLoad(it.day, it.strain) })
    }
    val latest = result.points.lastOrNull()
    var detail by remember { mutableStateOf<MetricId?>(null) }

    val subtitle = when (result.state) {
        TrainingLoadEngine.State.ESTABLISHED -> stringResource(R.string.trends_tl_established)
        TrainingLoadEngine.State.BUILDING ->
            stringResource(R.string.trends_tl_building, result.contiguousDays, TrainingLoadEngine.standard.establishedDays)
        TrainingLoadEngine.State.UNAVAILABLE -> stringResource(R.string.trends_tl_unavailable)
    }

    NoopCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Overline(text = stringResource(R.string.trends_training_load))
                    Text(subtitle, style = NoopType.footnote, color = Palette.textTertiary)
                }
                if (latest != null) {
                    Text(signed(latest.balance), style = NoopType.bodyNumber, color = Palette.textPrimary)
                }
            }

            if (!result.isAvailable) {
                Text(
                    stringResource(
                        R.string.trends_tl_needs,
                        TrainingLoadEngine.standard.minimumDays,
                        result.contiguousDays,
                    ),
                    style = NoopType.body,
                    color = Palette.textTertiary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = Metrics.space12),
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                    LegendDot(Palette.gold, stringResource(R.string.trends_tl_legend_ctl))
                    LegendDot(Palette.metricAmber, stringResource(R.string.trends_tl_legend_atl))
                }
                Text(
                    stringResource(R.string.trends_date_bounds, result.points.first().day, result.points.last().day),
                    style = NoopType.footnote,
                    color = Palette.textSecondary,
                )
                Text(
                    stringResource(R.string.trends_training_load_units),
                    style = NoopType.footnote,
                    color = Palette.textSecondary,
                )
                TwoLineChart(result.points, Modifier.fillMaxWidth().height(Metrics.chartHeight))
                Row(Modifier.fillMaxWidth()) {
                    // CTL/ATL are universal training-science acronyms (like HRV/SpO2) — same in every language.
                    Stat("CTL", latest?.let { fmt(it.chronicLoad) } ?: "—")
                    Stat("ATL", latest?.let { fmt(it.acuteLoad) } ?: "—")
                    Stat(stringResource(R.string.trends_tl_form), latest?.let { signed(it.balance) } ?: "—")
                    Stat(stringResource(R.string.trends_days), "${result.contiguousDays}")
                }
            }
            listOf(MetricId.ChronicLoad, MetricId.AcuteLoad, MetricId.TrainingBalance).forEach { metric ->
                TextButton(onClick = { detail = metric }) {
                    Text(stringResource(
                        R.string.metric_explanation_open_detail,
                        stringResource(MetricExplanationRegistry[metric].name),
                    ))
                }
            }
        }
    }
    val metric = detail ?: return
    ModalBottomSheet(onDismissRequest = { detail = null }, containerColor = Palette.surfaceRaised) {
        val explanation = rememberMetricExplanationState()
        val value = latest?.let {
            when (metric) {
                MetricId.ChronicLoad -> fmt(it.chronicLoad)
                MetricId.AcuteLoad -> fmt(it.acuteLoad)
                MetricId.TrainingBalance -> signed(it.balance)
                else -> error("Unsupported training load detail: ${metric.key}")
            }
        }
        Column(Modifier.fillMaxWidth().padding(Metrics.space24)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    stringResource(MetricExplanationRegistry[metric].name),
                    Modifier.weight(1f), style = NoopType.title2, color = Palette.textPrimary,
                )
                MetricExplanationAction(
                    metric,
                    vitalDetailExplanation(value, latest?.day, null, null).copy(method = MetricMethod.Calculated.takeIf { value != null }),
                    explanation,
                )
            }
            Text(latest?.day ?: subtitle, style = NoopType.body, color = Palette.textSecondary)
            if (value != null) {
                Text(value, style = NoopType.chartValue, color = Palette.textPrimary)
            }
        }
        MetricExplanationSheet(explanation)
    }
}

@Composable
private fun TwoLineChart(points: List<TrainingLoadEngine.Point>, modifier: Modifier) {
    val ctl = Palette.gold
    val atl = Palette.metricAmber
    // Shared y-scale over BOTH series so the gap between the lines is a faithful TSB.
    val maxY = points.fold(1.0) { acc, p -> max(acc, max(p.chronicLoad, p.acuteLoad)) }
    Canvas(modifier) {
        val n = points.size
        if (n < 2) return@Canvas
        val w = size.width
        val h = size.height
        fun path(value: (TrainingLoadEngine.Point) -> Double): Path {
            val p = Path()
            points.forEachIndexed { i, pt ->
                val x = w * i / (n - 1)
                val y = h - (value(pt) / maxY).toFloat() * h
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            return p
        }
        drawPath(path { it.chronicLoad }, color = ctl, style = Stroke(width = 3f))
        drawPath(path { it.acuteLoad }, color = atl, style = Stroke(width = 3f))
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space4)) {
        Spacer(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, style = NoopType.footnote, color = Palette.textTertiary)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Stat(label: String, value: String) {
    Column(Modifier.weight(1f)) {
        Text(label, style = NoopType.footnote, color = Palette.textTertiary)
        Text(value, style = NoopType.captionNumber, color = Palette.textSecondary)
    }
}

private fun fmt(v: Double): String = String.format(java.util.Locale.US, "%.1f", v)
private fun signed(v: Double): String = String.format(java.util.Locale.US, "%+.1f", v)
