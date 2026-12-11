package com.noop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.analytics.EnergyBalance
import com.noop.analytics.EnergyDay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs
import kotlin.math.roundToInt

/** Range choices in days, same as the Swift screen. */
private val energyRanges = listOf(7, 14, 30, 90)

/**
 * Calories burned vs calories eaten per day, the net between them, and the body-mass change that net
 * implies. A surplus reads critical, a deficit positive. Swift twin: `EnergyView`.
 */
@Composable
fun EnergyScreen(viewModel: AppViewModel) {
    var range by remember { mutableStateOf(7) }
    var days by remember { mutableStateOf<List<EnergyDay>>(emptyList()) }
    var today by remember { mutableStateOf(LocalDate.now().toString()) }
    var selected by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(range) {
        val now = LocalDate.now()
        today = now.toString()
        days = runCatching {
            viewModel.repo.energyDays(now.minusDays((range - 1).toLong()).toString(), today, viewModel.activeStrapId)
        }.getOrDefault(emptyList())
        selected = null
    }

    val summary = EnergyBalance.summary(days, today)
    val pastDayCount = days.count { it.day != today }
    val hasIntake = days.any { it.intake != null }

    ScreenScaffold(
        title = stringResource(R.string.nav_energy),
        subtitle = stringResource(R.string.energy_subtitle),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.screenRowSpacing)) {
            SegmentedPillControl(
                items = energyRanges,
                selection = range,
                label = { it.toString() },
                onSelect = { range = it },
                adaptsToAvailableWidth = true,
            )
            NoopCard {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space6)) {
                    Text(stringResource(R.string.energy_last_days, range), style = NoopType.subhead, color = Palette.textSecondary)
                    if (summary.countedDays > 0) {
                        val color = energyNetColor(summary.netKcal)
                        Text(energyKgText(summary.kg), style = NoopType.number(40f), color = color)
                        Text(
                            stringResource(if (summary.netKcal > 0) R.string.energy_gained else R.string.energy_lost),
                            style = NoopType.headline, color = color,
                        )
                        Text(
                            stringResource(R.string.energy_net_line, energySignedKcal(summary.netKcal), summary.countedDays, pastDayCount),
                            style = NoopType.subhead, color = Palette.textSecondary,
                        )
                    } else {
                        Text("—", style = NoopType.number(40f), color = Palette.textTertiary)
                        Text(stringResource(R.string.energy_no_complete_days), style = NoopType.subhead, color = Palette.textSecondary)
                    }
                }
            }
            if (hasIntake) {
                EnergyChartCard(days, today, selected) { selected = it }
            } else {
                Text(stringResource(R.string.energy_no_intake), style = NoopType.subhead, color = Palette.textSecondary)
            }
            Text(stringResource(R.string.energy_footnote), style = NoopType.footnote, color = Palette.textTertiary)
        }
    }
}

@Composable
private fun EnergyChartCard(days: List<EnergyDay>, today: String, selected: String?, onSelect: (String?) -> Unit) {
    val burnedColor = Palette.metricAmber
    val intakeColor = Palette.metricCyan
    val readout = energyReadoutDay(days, selected)
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                readout?.let { LocalDate.parse(it.day).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) } ?: "—",
                style = NoopType.headline, color = Palette.textPrimary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                EnergyStat(stringResource(R.string.energy_burned), readout?.burned, burnedColor, false)
                EnergyStat(stringResource(R.string.energy_eaten), readout?.intake, intakeColor, false)
                EnergyStat(
                    stringResource(R.string.energy_net), readout?.net,
                    readout?.net?.let { energyNetColor(it) } ?: Palette.textTertiary, true,
                )
            }
            EnergyBars(days, today, selected, onSelect, 200,
                listOf({ d: EnergyDay -> d.burned } to burnedColor, { d: EnergyDay -> d.intake } to intakeColor)) { burnedColor }
            Text(stringResource(R.string.energy_net_per_day), style = NoopType.subhead, color = Palette.textSecondary)
            val crit = Palette.statusCritical
            val pos = Palette.statusPositive
            EnergyBars(days, today, selected, onSelect, 150, listOf({ d: EnergyDay -> d.net } to pos)) { d ->
                if ((d.net ?: 0.0) > 0) crit else pos
            }
        }
    }
}

@Composable
private fun EnergyStat(label: String, value: Double?, color: Color, signed: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space2)) {
        Text(label.uppercase(), style = NoopType.overline, color = Palette.textTertiary)
        Text(
            value?.let { if (signed) energySignedKcal(it) else it.roundToInt().toString() } ?: "—",
            style = NoopType.number(20f), color = if (value == null) Palette.textTertiary else color,
        )
    }
}

/**
 * One bar group per day; each series is a (value, colour) pair. [dayColor] recolours a single-series chart
 * per day (net). A zero line sits where the range crosses zero. Today is dimmed, the selected day outlined.
 */
@Composable
private fun EnergyBars(
    days: List<EnergyDay>,
    today: String,
    selected: String?,
    onSelect: (String?) -> Unit,
    heightDp: Int,
    series: List<Pair<(EnergyDay) -> Double?, Color>>,
    dayColor: (EnergyDay) -> Color,
) {
    val rule = Palette.textTertiary
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .pointerInput(days) {
                detectTapGestures { p ->
                    if (days.isNotEmpty()) {
                        val i = (p.x / size.width * days.size).toInt().coerceIn(0, days.size - 1)
                        onSelect(days[i].day.takeIf { it != selected })
                    }
                }
            },
    ) {
        val values = days.flatMap { d -> series.mapNotNull { it.first(d) } }
        val hi = maxOf(values.maxOrNull() ?: 0.0, 0.0)
        val lo = minOf(values.minOrNull() ?: 0.0, 0.0)
        val span = (hi - lo).takeIf { it > 0 } ?: return@Canvas
        val zeroY = (hi / span * size.height).toFloat()
        val slot = size.width / days.size
        val barW = slot * 0.8f / series.size
        days.forEachIndexed { i, d ->
            series.forEachIndexed { s, (get, base) ->
                val v = get(d) ?: return@forEachIndexed
                val h = (abs(v) / span * size.height).toFloat()
                val color = (if (series.size == 1) dayColor(d) else base)
                    .copy(alpha = if (d.day == today) 0.45f else 1f)
                drawRect(
                    color,
                    Offset(i * slot + slot * 0.1f + s * barW, if (v >= 0) zeroY - h else zeroY),
                    Size(barW, h),
                )
            }
            if (d.day == selected) {
                drawRect(rule.copy(alpha = 0.2f), Offset(i * slot, 0f), Size(slot, size.height))
            }
        }
        drawLine(rule, Offset(0f, zeroY), Offset(size.width, zeroY), 1f)
    }
}

/** The tapped day, else the latest day with any value. */
internal fun energyReadoutDay(days: List<EnergyDay>, selected: String?): EnergyDay? =
    days.firstOrNull { it.day == selected } ?: days.lastOrNull { it.burned != null || it.intake != null }

/** "+120" / "-300" / "0", whole kcal. */
internal fun energySignedKcal(v: Double): String {
    val n = v.roundToInt()
    return if (n > 0) "+$n" else "$n"
}

/** "+0.25 kg" / "−0.50 kg" (true minus sign, as on iOS) / "0.00 kg". */
internal fun energyKgText(kg: Double): String =
    (if (kg > 0) "+" else if (kg < 0) "−" else "") + String.format(java.util.Locale.US, "%.2f", abs(kg)) + " kg"

/** At or below zero is "not a surplus", so an exactly balanced day reads as on-target. */
@Composable
private fun energyNetColor(net: Double): Color = if (net > 0) Palette.statusCritical else Palette.statusPositive
