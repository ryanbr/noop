package com.noop.ui

import com.noop.R
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.material.icons.filled.LocalBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.noop.analytics.DoseCurvePoint
import com.noop.analytics.DoseResponse
import com.noop.analytics.DoseResponseEngine
import com.noop.analytics.DoseResponsePriors
import com.noop.analytics.DosedBehavior
import com.noop.analytics.EffectRanker
import com.noop.analytics.RankedEffect
import com.noop.analytics.ScoreConfidence
import com.noop.data.DailyMetric
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// MARK: - Insights Hub (v5)
//
// The headline n-of-1 "what actually moves YOUR recovery" surface — the Compose twin of
// Strand/Screens/InsightsHubView.swift. Two halves, both pure association on the user's
// own logged days, never advice / cause / diagnosis:
//
//  1. WHAT MOVES YOUR CHARGE — the unified lag-aware EffectRanker feed. Each row keeps the
//     strongest honest lag ({0,+1,+2}) so it reads "shows up the next morning"; carries the
//     sign-aware sentence, with/without means, a lead/lag chip, the effect-size word, and a
//     Solid / Building / Calibrating confidence pill (not a bare "significant" stamp).
//
//  2. ALCOHOL / CAFFEINE DOSE-RESPONSE — the personal DoseResponseEngine curve that SHRINKS
//     toward a documented population prior until enough nights accrue. Plots the shrunk curve,
//     states "each extra drink ≈ −N for you" (honest when prior-dominated, or when YOUR data
//     contradicts the prior), and an evening "damage forecast" — "a 2nd drink tonight ≈ −X
//     Charge tomorrow" — driven by a small dose stepper on the latest Charge. Never a nudge
//     to drink or abstain.
//
// SELF-CONTAINED: owns its own InsightsHubViewModel (constructed from vm.repo + cached days);
// does NOT edit AppViewModel / AppRoot / the central nav. Wave 3 surfaces it at the head of the
// Insights hub. All maths is in com.noop.analytics (EffectRanker / DoseResponseEngine).

@Composable
fun InsightsHubScreen(vm: AppViewModel) {
    val days by vm.recentDays.collectAsState()
    val hub = remember { InsightsHubViewModel() }
    val state by hub.state.collectAsState()

    // Re-derive whenever the cached days change underneath (journal + dose are read via repo).
    androidx.compose.runtime.LaunchedEffect(days) { hub.load(vm, days) }

    var outcome by remember { mutableStateOf(InsightsOutcome.Recovery) }
    val ranked = remember(state, outcome) { hub.rankFor(state, outcome) }

    // PERF (#707): lazy scaffold — each section (and its standalone Spacer, a real child of the eager
    // `spacedBy(20.dp)` Column) becomes one `item { }`, so the LazyColumn's matching `spacedBy(20.dp)`
    // reproduces identical spacing and only on-screen sections compose + are semantics-walked.
    LazyScreenScaffold(
        title = uiString(R.string.l10n_insights_hub_screen_insights_b4510362),
        subtitle = stringResource(R.string.ja_ext_g06_hub_subtitle),
    ) {
        if (!state.loaded) {
            item {
            NoopCard {
                Text(uiString(R.string.l10n_insights_hub_screen_reading_your_journal_and_outcomes_4a59af69), style = NoopType.subhead, color = Palette.textTertiary)
            }
            }
            return@LazyScreenScaffold
        }

        // --- What moves your Charge -------------------------------------------
        item { MoversSection(outcome = outcome, onOutcome = { outcome = it }, ranked = ranked) }

        item { Spacer(Modifier.height(Metrics.sectionGap - 20.dp)) }

        // --- Dose-response (alcohol / caffeine) -------------------------------
        item { DoseSection(state.doseCards) }

        item { Spacer(Modifier.height(Metrics.sectionGap - 20.dp)) }

        // --- Method / honesty note --------------------------------------------
        item {
        NoopCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Overline(stringResource(R.string.ja_ext_g06_hub_how_to_read), color = Palette.textTertiary)
                Text(
                    uiString(R.string.l10n_insights_hub_screen_everything_here_is_a_pattern_in_ed2162a6),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            }
        }
        }
    }
}

// MARK: - What moves your Charge

@Composable
private fun MoversSection(
    outcome: InsightsOutcome,
    onOutcome: (InsightsOutcome) -> Unit,
    ranked: List<RankedEffect>,
) {
    val outcomeLabels = InsightsOutcome.entries.associateWith { stringResource(it.labelRes) }
    val outcomeLower = stringResource(outcome.outcomeLowerRes)
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        // Header then the outcome selector on its own row below it — on a ~360dp phone the pill
        // control can't share a row with the weighted header without compressing (matches macOS).
        SectionHeader(
            stringResource(R.string.ja_ext_g06_what_moves_your_outcome, outcomeLower),
            overline = stringResource(R.string.ja_ext_g06_hub_ranked_overline),
        )
        SegmentedPillControl(
            items = InsightsOutcome.entries.toList(),
            selection = outcome,
            label = { outcomeLabels.getValue(it) },
            onSelect = onOutcome,
        )

        if (ranked.isEmpty()) {
            NoopCard {
                Text(
                    stringResource(R.string.l10n_insights_hub_screen_not_enough_overlap_between_your_journal_0ebdd7a2, outcomeLower),
                    style = NoopType.subhead,
                    color = Palette.textTertiary,
                )
            }
        } else {
            // Fade + rise the ranked mover cards in sequence (mirrors iOS .staggeredAppear(index:)).
            ranked.forEachIndexed { i, r ->
                Box(modifier = Modifier.staggeredAppear(i)) { MoverCard(r, outcome) }
            }
        }
    }
}

@Composable
private fun MoverCard(r: RankedEffect, outcome: InsightsOutcome) {
    val e = r.effect
    val movedGood: Boolean? = when {
        e.delta == 0.0 -> null
        else -> (e.delta > 0) == outcome.higherIsBetter
    }
    val tone: StrandTone = when (movedGood) {
        null -> StrandTone.Neutral
        true -> StrandTone.Positive
        false -> if (e.significant) StrandTone.Critical else StrandTone.Warning
    }
    val tintColor = tone.color
    val arrow = if (e.delta > 0) "↑" else if (e.delta < 0) "↓" else "→"
    val deltaText = e.pctChange?.let { "$arrow ${abs(it).roundToInt()}%" }
        ?: "$arrow ${String.format(Locale.US, "%.1f", abs(e.delta))}"

    NoopCard(tint = outcome.domain.color) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
            // Header: behaviour name + lead/lag chip + confidence pill.
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .drawBehind { drawCircle(tintColor) },
                    )
                    Text(
                        r.behavior,
                        style = NoopType.headline,
                        color = Palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatePill(leadLagLabel(r.lag), tone = StrandTone.Accent, showsDot = false)
                Spacer(Modifier.width(6.dp))
                ConfidencePill(r.confidence)
            }

            Text(rankedEffectSentence(r, outcome), style = NoopType.body, color = Palette.textSecondary)

            // With / without means as uniform StatTiles.
            Row(horizontalArrangement = Arrangement.spacedBy(Metrics.gap)) {
                StatTile(
                    modifier = Modifier.weight(1f),
                    label = uiString(R.string.l10n_insights_hub_screen_with_564f8c6e),
                    value = outcome.format(e.meanWith),
                    caption = "n = ${e.nWith}",
                    accent = tintColor,
                    delta = deltaText,
                    deltaColor = tintColor,
                )
                StatTile(
                    modifier = Modifier.weight(1f),
                    label = uiString(R.string.l10n_insights_hub_screen_without_cb735356),
                    value = outcome.format(e.meanWithout),
                    caption = "n = ${e.nWithout}",
                    accent = Palette.textPrimary,
                )
            }

            HorizontalDivider(color = Palette.hairline)

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Overline(stringResource(R.string.ja_ext_g06_effect_size), modifier = Modifier.weight(1f))
                Text(
                    String.format(Locale.US, "d = %.2f", e.cohensD),
                    style = NoopType.captionNumber,
                    color = tintColor,
                )
                Spacer(Modifier.width(6.dp))
                Text(effectMagnitudeWord(e.cohensD), style = NoopType.caption, color = Palette.textTertiary)
            }
        }
    }
}

// MARK: - Dose-response

@Composable
private fun DoseSection(cards: List<DoseCardData>) {
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        SectionHeader(
            stringResource(R.string.ja_ext_g06_hub_dose_title),
            overline = stringResource(R.string.ja_ext_g06_hub_dose_overline),
        )
        if (cards.isEmpty()) {
            NoopCard {
                Text(
                    uiString(R.string.l10n_insights_hub_screen_log_alcohol_or_late_caffeine_with_dec9dadf),
                    style = NoopType.subhead,
                    color = Palette.textSecondary,
                )
            }
        } else {
            // Fade + rise the dose-response cards in sequence (mirrors iOS .staggeredAppear(index:)).
            cards.forEachIndexed { i, card ->
                Box(modifier = Modifier.staggeredAppear(i)) { DoseResponseCard(card) }
            }
        }
    }
}

@Composable
private fun DoseResponseCard(card: DoseCardData) {
    val r = card.response
    val domain = if (card.outcomeName == "HRV") DomainTheme.Rest else DomainTheme.Charge
    // The evening preview dose, defaulting to a 2nd drink so the headline reads as a 2nd-drink forecast.
    var previewDose by remember(card.id) { mutableStateOf(2) }
    val curveA11y = curveDescription(card, r)

    NoopCard(tint = domain.color) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
            // Header.
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(card.icon, contentDescription = null, tint = domain.color, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(card.titleRes), style = NoopType.headline, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                ConfidencePill(r.confidence)
            }

            Text(doseResponseSentence(card, r), style = NoopType.body, color = Palette.textSecondary)

            // The prior-shrunk curve.
            DoseCurveChart(
                points = r.curve,
                accent = domain.color,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .clearAndSetSemantics { contentDescription = curveA11y },
            )

            if (r.priorDominated) {
                HonestyBanner(
                    stringResource(R.string.ja_ext_g06_hub_banner_prior, stringResource(card.unitLabelRes)),
                    accent = Palette.textTertiary,
                )
            } else if (r.contradictsPrior) {
                HonestyBanner(
                    stringResource(R.string.ja_ext_g06_hub_banner_contradicts, card.localizedOutcomeName()),
                    accent = Palette.statusPositive,
                )
            }

            if (card.timingProxy) {
                Text(
                    uiString(R.string.l10n_insights_hub_screen_dose_here_is_timing_later_in_1b1e9326),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            }

            HorizontalDivider(color = Palette.hairline)

            DamageForecast(card, previewDose = previewDose, onPreviewDose = { previewDose = it }, domain = domain)
        }
    }
}

@Composable
private fun DamageForecast(
    card: DoseCardData,
    previewDose: Int,
    onPreviewDose: (Int) -> Unit,
    domain: DomainTheme,
) {
    val r = card.response
    val fromDose = 1
    val delta = r.delta(fromDose, previewDose)
    val projected = card.latestOutcome?.let { max(0.0, min(card.outcomeCeiling, it + delta)) }
    val stepLabel = card.localizedStepLabel(previewDose)
    val doseChoiceLabels = card.doseChoices.associateWith { card.localizedDoseChoiceLabel(it) }

    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        // Overline then the dose stepper on its own row — the choices (0…max+) overflow a ~360dp
        // phone if they share a row with the overline (matches the macOS fix).
        Overline(stringResource(card.forecastOverlineRes), modifier = Modifier.fillMaxWidth())
        SegmentedPillControl(
            items = card.doseChoices,
            selection = previewDose,
            label = { doseChoiceLabels.getValue(it) },
            onSelect = onPreviewDose,
        )

        Text(
            forecastSentence(card, previewDose, delta, stepLabel),
            style = NoopType.subhead,
            color = Palette.textSecondary,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(Metrics.gap)) {
            StatTile(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.l10n_insights_hub_screen_per_extra_card_unitnoun_a92a5e91, stringResource(card.unitNounRes)),
                value = signed(r.perUnit, card.outcomeSuffix),
                caption = stringResource(
                    if (r.priorDominated) R.string.ja_ext_g06_hub_caption_typical
                    else R.string.ja_ext_g06_hub_caption_your_data,
                ),
                accent = if (r.perUnit < 0) Palette.statusCritical else Palette.statusPositive,
            )
            StatTile(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.l10n_insights_hub_screen_tomorrow_s_card_outcomename_ad70b7f9, card.localizedOutcomeName()),
                value = projected?.let { "${it.roundToInt()}${card.outcomeSuffix}" } ?: "—",
                caption = if (projected != null) {
                    stringResource(R.string.ja_ext_g06_hub_projected_caption, stepLabel)
                } else {
                    stringResource(R.string.ja_ext_g06_hub_needs_recent_day)
                },
                accent = domain.color,
            )
        }
    }
}

@Composable
private fun HonestyBanner(text: String, accent: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.surfaceInset)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).drawBehind { drawCircle(accent) })
        Text(text, style = NoopType.footnote, color = Palette.textSecondary)
    }
}

/** The confidence-lifecycle pill: Solid (positive/gold) / Building (accent) / Calibrating (neutral). */
@Composable
private fun ConfidencePill(c: ScoreConfidence) {
    val (labelRes, tone) = when (c) {
        ScoreConfidence.SOLID -> R.string.scoring_guide_solid to StrandTone.Positive
        ScoreConfidence.BUILDING -> R.string.scoring_guide_building to StrandTone.Accent
        ScoreConfidence.CALIBRATING -> R.string.today_calibrating to StrandTone.Neutral
    }
    StatePill(stringResource(labelRes), tone = tone, showsDot = false)
}

// MARK: - Dose curve chart
//
// A compact line+area chart of the prior-shrunk curve: dose on x (0…max), modelled outcome
// DELTA on y, symmetric around a dashed zero line so the sign reads honestly. Drawn with the
// Compose Canvas idiom so it sits in the design system with no extra dependency.

@Composable
private fun DoseCurveChart(points: List<DoseCurvePoint>, accent: Color, modifier: Modifier = Modifier) {
    val zeroColor = Palette.hairlineStrong
    Canvas(modifier = modifier) {
        if (points.isEmpty()) return@Canvas
        val w = size.width
        val h = size.height
        val maxAbs = max(1.0, points.maxOf { abs(it.outcomeDelta) })
        fun yFor(d: Double): Float {
            val t = (d / maxAbs + 1) / 2          // 0 (most negative) … 1 (most positive)
            return (h - t * h).toFloat()
        }
        val n = max(1, points.size - 1)
        fun xFor(i: Int): Float = i.toFloat() / n * w
        val zeroY = yFor(0.0)

        // Zero baseline (dashed).
        drawLine(
            color = zeroColor,
            start = Offset(0f, zeroY),
            end = Offset(w, zeroY),
            strokeWidth = 1f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
        )

        // Filled area between the curve and the zero line.
        val area = Path().apply {
            moveTo(xFor(0), zeroY)
            points.forEachIndexed { i, pt -> lineTo(xFor(i), yFor(pt.outcomeDelta)) }
            lineTo(xFor(points.size - 1), zeroY)
            close()
        }
        drawPath(
            area,
            brush = Brush.verticalGradient(listOf(accent.copy(alpha = 0.22f), accent.copy(alpha = 0.03f))),
        )

        // The curve line.
        val line = Path().apply {
            points.forEachIndexed { i, pt ->
                val x = xFor(i)
                val y = yFor(pt.outcomeDelta)
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
        drawPath(line, color = accent, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))

        // Dose markers.
        points.forEachIndexed { i, pt ->
            drawCircle(accent, radius = 2.5.dp.toPx(), center = Offset(xFor(i), yFor(pt.outcomeDelta)))
        }
    }
}

// MARK: - Outcome

internal enum class InsightsOutcome(
    @StringRes val labelRes: Int,
    val outcomeName: String,
    @StringRes val outcomeNameRes: Int,
    @StringRes val outcomeLowerRes: Int,
    val key: String,
    val higherIsBetter: Boolean,
    val domain: DomainTheme,
    val pick: (DailyMetric) -> Double?,
    val format: (Double) -> String,
) {
    Recovery(
        R.string.trends_charge, "Charge", R.string.trends_charge,
        R.string.ja_ext_g06_outcome_charge_lower, "recovery", true, DomainTheme.Charge,
        { it.recovery }, { "${it.roundToInt()}%" },
    ),
    Hrv(
        R.string.today_card_hrv, "HRV", R.string.today_card_hrv,
        R.string.today_card_hrv, "hrv", true, DomainTheme.Rest,
        { it.avgHrv }, { "${it.roundToInt()} ms" },
    ),
    Sleep(
        R.string.trends_rest, "Rest", R.string.trends_rest,
        R.string.ja_ext_g06_outcome_rest_lower, "sleep_performance", true, DomainTheme.Rest,
        { it.efficiency }, { "${it.roundToInt()}%" },
    ),
    Rhr(
        R.string.l10n_insights_screen_rhr_04edf9b3, "Resting HR", R.string.today_card_resting_hr,
        R.string.ja_ext_g06_outcome_rhr_lower, "rhr", false, DomainTheme.Stress,
        { it.restingHr?.toDouble() }, { "${it.roundToInt()} bpm" },
    ),
}

// MARK: - Dose card view-data

internal data class DoseCardData(
    val behavior: DosedBehavior,
    val response: DoseResponse,
    val latestOutcome: Double?,
) {
    val id: String get() = behavior.raw
    val outcomeName: String get() = response.outcome
    @get:StringRes
    val titleRes: Int get() = if (behavior == DosedBehavior.ALCOHOL) {
        R.string.ja_ext_g06_hub_alcohol
    } else {
        R.string.l10n_caffeine_log_caffeine_22859fa3
    }
    val icon get() = if (behavior == DosedBehavior.ALCOHOL) Icons.Filled.LocalBar else Icons.Filled.Coffee
    @get:StringRes
    val unitNounRes: Int get() = if (behavior == DosedBehavior.ALCOHOL) {
        R.string.ja_ext_g06_hub_unit_drink
    } else {
        R.string.ja_ext_g06_hub_unit_later_step
    }
    @get:StringRes
    val unitLabelRes: Int get() = if (behavior == DosedBehavior.ALCOHOL) {
        R.string.ja_ext_g06_hub_unit_label_drink
    } else {
        R.string.ja_ext_g06_hub_unit_label_caffeine
    }
    val timingProxy: Boolean get() = behavior == DosedBehavior.CAFFEINE
    val outcomeSuffix: String get() = if (outcomeName == "HRV") " ms" else "%"
    val outcomeCeiling: Double get() = if (outcomeName == "HRV") 400.0 else 100.0
    @get:StringRes
    val forecastOverlineRes: Int
        get() = if (behavior == DosedBehavior.ALCOHOL) {
            R.string.ja_ext_g06_hub_forecast_tonight
        } else {
            R.string.ja_ext_g06_hub_forecast_timing
        }

    val doseChoices: List<Int> get() = (0..DoseResponseEngine.maxCurveDose).toList()

    @Composable
    fun localizedDoseChoiceLabel(d: Int): String = when (behavior) {
        DosedBehavior.ALCOHOL -> if (d >= DoseResponseEngine.maxCurveDose) "$d+" else "$d"
        DosedBehavior.CAFFEINE -> when (d) {
            0 -> stringResource(R.string.ja_ext_g06_hub_caffeine_am)
            1 -> stringResource(R.string.ja_ext_g06_hub_caffeine_noon)
            2 -> stringResource(R.string.ja_ext_g06_hub_caffeine_2pm)
            else -> stringResource(R.string.ja_ext_g06_hub_caffeine_eve)
        }
    }

    @Composable
    fun localizedStepLabel(d: Int): String {
        if (d <= 1) return stringResource(R.string.ja_ext_g06_hub_no_extra)
        return when (behavior) {
            DosedBehavior.ALCOHOL -> if (d >= DoseResponseEngine.maxCurveDose) {
                stringResource(R.string.ja_ext_g06_hub_drinks_plus, d)
            } else {
                stringResource(R.string.ja_ext_g06_hub_drinks_count, d)
            }
            DosedBehavior.CAFFEINE -> localizedDoseChoiceLabel(d)
        }
    }

    @Composable
    fun localizedOutcomeName(): String = when (outcomeName) {
        "Charge" -> stringResource(R.string.trends_charge)
        "HRV" -> stringResource(R.string.today_card_hrv)
        "Rest" -> stringResource(R.string.trends_rest)
        "Resting HR" -> stringResource(R.string.today_card_resting_hr)
        else -> outcomeName
    }

    @Composable
    fun localizedOutcomeNameLower(): String = when (outcomeName) {
        "Charge" -> stringResource(R.string.ja_ext_g06_outcome_charge_lower)
        "HRV" -> stringResource(R.string.today_card_hrv)
        "Rest" -> stringResource(R.string.ja_ext_g06_outcome_rest_lower)
        "Resting HR" -> stringResource(R.string.ja_ext_g06_outcome_rhr_lower)
        else -> outcomeName.lowercase(Locale.US)
    }
}

// MARK: - View-model
//
// Self-contained: loads the journal (behaviour → days), dose rows (under the dedicated
// noop-journal-dose source), and outcome series (cached DailyMetric rows), then runs
// EffectRanker for the ranked feed and DoseResponseEngine for each dosed behaviour with data.
// No edits to AppViewModel. Holds an immutable snapshot in a StateFlow.

internal class InsightsHubViewModel {

    data class Snapshot(
        val loaded: Boolean = false,
        val behaviours: Map<String, Set<String>> = emptyMap(),
        /** Per behaviour, the days it was logged NO — the only legitimate control group. */
        val controls: Map<String, Set<String>> = emptyMap(),
        val outcomeByKey: Map<String, Map<String, Double>> = emptyMap(),
        val doseCards: List<DoseCardData> = emptyList(),
    )

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    companion object {
        const val DOSE_SOURCE = "noop-journal-dose"
        private val OUTCOME_KEYS = listOf("recovery", "hrv", "sleep_performance", "rhr")

        fun doseKey(behavior: DosedBehavior): String = "dose_${behavior.raw}"

        fun matches(behavior: DosedBehavior, question: String): Boolean {
            val q = question.lowercase(Locale.US)
            return when (behavior) {
                DosedBehavior.ALCOHOL -> q.contains("alcohol") || q.contains("drink")
                DosedBehavior.CAFFEINE -> q.contains("caffeine") || q.contains("coffee")
            }
        }

        fun outcomeKeyFor(engineName: String): String = when (engineName) {
            "Charge" -> "recovery"
            "HRV" -> "hrv"
            "Rest" -> "sleep_performance"
            "Resting HR" -> "rhr"
            else -> "recovery"
        }
    }

    suspend fun load(vm: AppViewModel, days: List<DailyMetric>) {
        // Journal → behaviour → days (imported ∪ native, native wins). BOTH answers count now, kept in
        // separate maps; the merge is what guarantees a day cannot be Yes and No for one question.
        val imported = vm.repo.journal("my-whoop", "0000-01-01", "9999-12-31")
        val native = vm.repo.journal(JOURNAL_DEVICE_ID, "0000-01-01", "9999-12-31")
        val entries = mergeJournalEntries(imported, native)
        val byBehaviour = HashMap<String, MutableSet<String>>()
        val controlsByBehaviour = HashMap<String, MutableSet<String>>()
        // Yes days and NO days, kept apart. A day with no journal row for the question appears in
        // neither, so the ranker cannot mistake "never logged" for "logged No" (#EffectRanker.effect).
        for (e in entries) {
            val bucket = if (e.answeredYes) byBehaviour else controlsByBehaviour
            bucket.getOrPut(e.question) { mutableSetOf() }.add(e.day)
        }
        val behaviours = byBehaviour.mapValues { it.value.toSet() }
        val controls = controlsByBehaviour.mapValues { it.value.toSet() }

        // Outcome series straight off the cached DailyMetric rows (the guaranteed Android source).
        val outcomeByKey = HashMap<String, Map<String, Double>>()
        for (o in InsightsOutcome.entries) {
            val dict = HashMap<String, Double>()
            for (d in days) o.pick(d)?.let { dict[d.day] = it }
            outcomeByKey[o.key] = dict
        }

        // Dose rows per dosed behaviour, under the dedicated dose source; logged "yes" days
        // back-fill dose = 1, explicit dose rows override (matches the Swift contract).
        val doseCards = ArrayList<DoseCardData>()
        for (behavior in DosedBehavior.entries) {
            val doses = HashMap<String, Int>()
            for ((question, set) in behaviours) if (matches(behavior, question)) {
                for (day in set) doses[day] = max(doses[day] ?: 0, 1)
            }
            val rows = vm.repo.metricSeries(DOSE_SOURCE, doseKey(behavior), "0000-01-01", "9999-12-31")
            for (row in rows) doses[row.day] = row.value.roundToInt()
            if (doses.isEmpty()) continue

            val outcomeName = DoseResponsePriors.defaultOutcome(behavior)
            val outcomeDays = outcomeByKey[outcomeKeyFor(outcomeName)] ?: emptyMap()
            val response = DoseResponseEngine.estimate(behavior, doses, outcomeDays) ?: continue
            val latest = outcomeDays.keys.maxOrNull()?.let { outcomeDays[it] }
            doseCards.add(DoseCardData(behavior, response, latest))
        }

        _state.value = Snapshot(
            loaded = true,
            behaviours = behaviours,
            controls = controls,
            outcomeByKey = outcomeByKey,
            doseCards = doseCards,
        )
    }

    /** Re-rank the mover feed for a (possibly new) outcome — cheap, no DB. */
    fun rankFor(snapshot: Snapshot, outcome: InsightsOutcome): List<RankedEffect> {
        if (!snapshot.loaded) return emptyList()
        val outcomeDays = snapshot.outcomeByKey[outcome.key] ?: emptyMap()
        return EffectRanker.rank(snapshot.behaviours, snapshot.controls, outcomeDays, outcome.outcomeName)
    }
}

// MARK: - Copy helpers

@Composable
private fun leadLagLabel(lag: Int): String = when (lag) {
    0 -> stringResource(R.string.ja_ext_g06_hub_lag_same_day)
    1 -> stringResource(R.string.ja_ext_g06_hub_lag_next_morning)
    else -> stringResource(R.string.ja_ext_g06_hub_lag_n_mornings, lag)
}

@Composable
private fun rankedEffectSentence(r: RankedEffect, outcome: InsightsOutcome): String {
    val e = r.effect
    val outcomeLabel = stringResource(outcome.outcomeNameRes)
    val avgWith = EffectRanker.roundedInt(e.meanWith)
    val avgWithout = EffectRanker.roundedInt(e.meanWithout)
    val lagLabel = leadLagLabel(r.lag)
    if (e.delta == 0.0) {
        return stringResource(
            R.string.ja_ext_g06_hub_effect_sentence_same,
            e.behavior, outcomeLabel, avgWith, avgWithout, e.nWith, e.nWithout, lagLabel,
        )
    }
    val pct = e.pctChange
    return if (e.delta > 0) {
        if (pct != null) {
            stringResource(
                R.string.ja_ext_g06_hub_effect_sentence_pct_higher,
                e.behavior, outcomeLabel, EffectRanker.roundedInt(abs(pct)),
                avgWith, avgWithout, e.nWith, e.nWithout, lagLabel,
            )
        } else {
            stringResource(
                R.string.ja_ext_g06_hub_effect_sentence_abs_higher,
                e.behavior, outcomeLabel, String.format(Locale.US, "%.1f", EffectRanker.round1(abs(e.delta))),
                avgWith, avgWithout, e.nWith, e.nWithout, lagLabel,
            )
        }
    } else {
        if (pct != null) {
            stringResource(
                R.string.ja_ext_g06_hub_effect_sentence_pct_lower,
                e.behavior, outcomeLabel, EffectRanker.roundedInt(abs(pct)),
                avgWith, avgWithout, e.nWith, e.nWithout, lagLabel,
            )
        } else {
            stringResource(
                R.string.ja_ext_g06_hub_effect_sentence_abs_lower,
                e.behavior, outcomeLabel, String.format(Locale.US, "%.1f", EffectRanker.round1(abs(e.delta))),
                avgWith, avgWithout, e.nWith, e.nWithout, lagLabel,
            )
        }
    }
}

@Composable
private fun doseResponseSentence(card: DoseCardData, r: DoseResponse): String {
    val mag = String.format(Locale.US, "%.1f", EffectRanker.round1(abs(r.perUnit)))
    val outcomeLabel = card.localizedOutcomeName()
    return when {
        r.priorDominated -> stringResource(
            if (r.perUnit <= 0) R.string.ja_ext_g06_hub_dose_sentence_prior_lower
            else R.string.ja_ext_g06_hub_dose_sentence_prior_higher,
            mag, outcomeLabel, r.nUser,
        )
        r.contradictsPrior -> stringResource(
            R.string.ja_ext_g06_hub_dose_sentence_contradicts,
            outcomeLabel, r.nUser,
        )
        else -> stringResource(
            if (r.perUnit <= 0) R.string.ja_ext_g06_hub_dose_sentence_user_lower
            else R.string.ja_ext_g06_hub_dose_sentence_user_higher,
            mag, outcomeLabel, r.nUser,
        )
    }
}

@Composable
private fun forecastSentence(card: DoseCardData, previewDose: Int, delta: Double, stepLabel: String): String {
    val outcomeLower = card.localizedOutcomeNameLower()
    if (previewDose <= 1) {
        return stringResource(R.string.ja_ext_g06_hub_forecast_none, outcomeLower)
    }
    val mag = "${abs(delta).roundToInt()}${card.outcomeSuffix}"
    val lower = delta <= 0
    return if (card.response.priorDominated) {
        stringResource(
            if (lower) R.string.ja_ext_g06_hub_forecast_lower_prior
            else R.string.ja_ext_g06_hub_forecast_higher_prior,
            stepLabel, mag, outcomeLower,
        )
    } else {
        stringResource(
            if (lower) R.string.ja_ext_g06_hub_forecast_lower_user
            else R.string.ja_ext_g06_hub_forecast_higher_user,
            stepLabel, mag, outcomeLower, card.response.nUser, stringResource(card.unitLabelRes),
        )
    }
}

@Composable
private fun curveDescription(card: DoseCardData, r: DoseResponse): String =
    stringResource(
        if (r.priorDominated) R.string.ja_ext_g06_hub_curve_a11y_prior
        else R.string.ja_ext_g06_hub_curve_a11y_user,
        stringResource(card.unitNounRes),
        signed(r.perUnit, card.outcomeSuffix),
        card.localizedOutcomeName(),
    )

private fun signed(v: Double, suffix: String): String {
    val mag = abs(v)
    val rounded = (mag * 10).roundToInt() / 10.0
    val sign = if (v < 0) "−" else if (v > 0) "+" else ""
    val body = if (rounded == rounded.toLong().toDouble()) "${rounded.toLong()}" else String.format(Locale.US, "%.1f", rounded)
    return "$sign$body$suffix"
}

@Composable
private fun effectMagnitudeWord(d: Double): String = when {
    abs(d) < 0.2 -> stringResource(R.string.ja_ext_g06_effect_mag_negligible)
    abs(d) < 0.5 -> stringResource(R.string.ja_ext_g06_effect_mag_small)
    abs(d) < 0.8 -> stringResource(R.string.ja_ext_g06_effect_mag_moderate)
    else -> stringResource(R.string.ja_ext_g06_effect_mag_large)
}
