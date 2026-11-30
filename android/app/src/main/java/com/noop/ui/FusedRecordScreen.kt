package com.noop.ui

import com.noop.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.noop.analytics.AgreementState
import com.noop.analytics.ContributingSource
import com.noop.analytics.FusedMetricPoint
import com.noop.analytics.FusionSource
import com.noop.analytics.MetricArbitrationPolicy
import java.text.NumberFormat
import kotlin.math.roundToInt

// MARK: - FusedRecordScreen — "Your Data, Fused" (v5 — Local Multi-Device Fusion)
//
// Value-for-value Compose twin of Strand/Screens/FusedRecordView.swift
// (docs/superpowers/specs/2026-06-19-v5-local-multi-device-fusion-design.md §UX). For each core metric
// it shows the BEST-sourced value, a provenance badge naming the source, the plain published reason
// from MetricArbitrationPolicy ("counts directly" / "best stager"), and the inline agreement state
// from FusionResolver (agree / minor delta / conflict). On a conflict it opens a compare detail
// listing EVERY source side by side and which one NOOP is using and why — it NEVER silently merges.
//
// SELF-CONTAINED: the screen takes a fully-resolved [FusedRecord] (the repository adapter that pulls
// today's per-source metrics and runs FusionResolver.resolve lives in Wave 3). It does no I/O and
// never touches AppViewModel directly, so it compiles and previews from a fixture. This file owns only
// PRESENTATION: a value formatter + the row/dialog chrome, built from the locked component set
// (NoopCard / StatePill / SourceBadge / SectionHeader / ScreenScaffold) and tokens (Palette / NoopType
// / Metrics).
//
// Wellness framing only: a source is "higher-trust for this metric" with a plain reason; we never say
// a number is accurate / correct / clinical, never flag a value as concerning.

// MARK: - Presentation model (the read-model this screen consumes)

/**
 * One resolved metric row for the fused record — the engine's [FusedMetricPoint] plus the display
 * [label] and an optional per-metric [accent]. The Wave 3 repository adapter builds these from the
 * rows it already loads.
 */
data class FusedRow(
    val point: FusedMetricPoint,
    val label: String,
    val accent: androidx.compose.ui.graphics.Color? = null,
)

/**
 * The whole fused day-record this screen renders. Built by the Wave 3 repository adapter; passed in so
 * the screen stays pure and previewable. [dayOwner] is the device that owns the day's scores (from
 * DayOwnerResolver) shown as the day badge; [contributingSourceCount] gates the single-source
 * degradation (≤ 1 ⇒ a plain record with no provenance noise).
 */
data class FusedRecord(
    val rows: List<FusedRow>,
    val dayOwner: FusionSource?,
    val contributingSourceCount: Int,
)

// MARK: - Screen

@Composable
fun FusedRecordScreen(
    record: FusedRecord,
    dayLabel: String = stringResource(R.string.nav_today),
    modifier: Modifier = Modifier,
) {
    // The metric currently open in the conflict-compare dialog (null = closed).
    var comparing by remember { mutableStateOf<FusedRow?>(null) }

    val isMultiSource = record.contributingSourceCount > 1
    val deviceNoun = stringResource(R.string.ja_ext_g02_fused_device_noun)

    val subtitle = if (isMultiSource) {
        stringResource(
            R.string.ja_ext_g02_fused_subtitle_multi,
            dayLabel,
            record.contributingSourceCount,
            deviceNoun,
        )
    } else {
        stringResource(R.string.ja_ext_g02_fused_subtitle_single, dayLabel, deviceNoun)
    }

    ScreenScaffold(title = uiString(R.string.l10n_fused_record_screen_your_data_fused_a740fd4a), subtitle = subtitle, modifier = modifier) {
        if (isMultiSource) DayBadgeRow(record.dayOwner)

        if (record.rows.isEmpty()) {
            DataPendingNote(
                title = uiString(R.string.l10n_fused_record_screen_nothing_to_fuse_yet_30789c4e),
                body = stringResource(R.string.ja_ext_g02_fused_empty_body),
            )
        } else {
            NoopCard(padding = 0.dp) {
                Column {
                    record.rows.forEachIndexed { index, row ->
                        FusedMetricRow(
                            row = row,
                            showProvenance = isMultiSource,
                            onCompare = { comparing = row },
                        )
                        if (index < record.rows.lastIndex) {
                            HorizontalDivider(
                                color = Palette.hairline,
                                modifier = Modifier.padding(start = Metrics.cardPadding),
                            )
                        }
                    }
                }
            }
        }

        PrivacyNote(deviceNoun)
        DisclaimerNote()
    }

    comparing?.let { row ->
        ConflictCompareDialog(row = row, onDismiss = { comparing = null })
    }
}

/** "Today's scores owned by WHOOP" — the scores' single-owner, made honest. */
@Composable
private fun DayBadgeRow(owner: FusionSource?) {
    val text = if (owner != null) {
        stringResource(R.string.ja_ext_g02_fused_day_owner, owner.displayName)
    } else {
        stringResource(R.string.ja_ext_g02_fused_day_owner_calibrating)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .semantics { contentDescription = text },
    ) {
        Icon(
            Icons.Outlined.VerifiedUser,
            contentDescription = null,
            tint = Palette.accent,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text,
            style = NoopType.footnote,
            color = if (owner != null) Palette.textSecondary else Palette.textTertiary,
        )
    }
}

@Composable
private fun PrivacyNote(deviceNoun: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
    ) {
        Icon(
            Icons.Outlined.Lock,
            contentDescription = null,
            tint = Palette.textTertiary,
            modifier = Modifier.size(13.dp),
        )
        Text(
            uiString(R.string.l10n_fused_record_screen_fused_on_devicenoun_nothing_leaves_it_8a1e6a3d, deviceNoun),
            style = NoopType.footnote,
            color = Palette.textTertiary,
        )
    }
}

/** The pillar's standing non-clinical line (umbrella §4.1). Plain, wellness only. */
@Composable
private fun DisclaimerNote() {
    Text(
        uiString(R.string.l10n_fused_record_screen_noop_picks_the_best_sourced_number_5e48b86a),
        style = NoopType.footnote,
        color = Palette.textTertiary,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

// MARK: - One fused metric row

@Composable
private fun FusedMetricRow(
    row: FusedRow,
    showProvenance: Boolean,
    onCompare: () -> Unit,
) {
    val point = row.point
    val accent = row.accent ?: Palette.textPrimary
    val isConflict = point.agreement == AgreementState.CONFLICT

    val rowModifier = if (isConflict) {
        val compareLabel = stringResource(R.string.ja_ext_g02_fused_compare_sources)
        Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = compareLabel,
            ) { onCompare() }
    } else {
        Modifier.fillMaxWidth()
    }

    Column(
        modifier = rowModifier
            .padding(horizontal = Metrics.cardPadding, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Top line: metric label + the best-sourced value, right-aligned.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                localizedFusedMetricLabel(row),
                style = NoopType.headline,
                color = Palette.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            AutoSizeValue(
                FusionFormat.value(point.value, point.metric),
                style = NoopType.number(20f),
                color = accent,
            )
        }

        if (showProvenance) {
            // Provenance: a source badge + the published one-line reason.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceBadge(
                    stringResource(R.string.ja_ext_g02_fused_source_from, point.winningSource.displayName),
                    tint = Palette.accent,
                )
                point.contributors.firstOrNull()?.reason?.let { reason ->
                    Text(localizedArbitrationReason(reason), style = NoopType.footnote, color = Palette.textTertiary)
                }
            }

            AgreementLine(point = point, onCompare = onCompare)
        }
    }
}

@Composable
private fun AgreementLine(point: FusedMetricPoint, onCompare: () -> Unit) {
    val other = point.contributors.drop(1).firstOrNull()
    when (point.agreement) {
        AgreementState.SINGLE -> Unit

        AgreementState.AGREE -> if (other != null) {
            Text(
                uiString(R.string.l10n_fused_record_screen_other_source_displayname_agrees_fusionformat_value_78e29c2a, other.source.displayName, FusionFormat.value(other.value, point.metric)),
                style = NoopType.footnote,
                color = Palette.textTertiary,
            )
        }

        AgreementState.MINOR_DELTA -> if (other != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatePill(stringResource(R.string.ja_ext_g02_fused_differs_slightly), tone = StrandTone.Neutral, showsDot = false)
                Text(
                    uiString(R.string.l10n_fused_record_screen_other_source_displayname_fusionformat_value_other_207f7548, other.source.displayName, FusionFormat.value(other.value, point.metric)),
                    style = NoopType.footnote,
                    color = Palette.textSecondary,
                )
            }
        }

        AgreementState.CONFLICT -> Row(
            modifier = Modifier.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onCompare() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatePill(stringResource(R.string.ja_ext_g02_fused_sources_differ), tone = StrandTone.Warning)
            Text(
                conflictSummary(point),
                style = NoopType.footnote,
                color = Palette.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = Palette.textTertiary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun conflictSummary(point: FusedMetricPoint): String {
    val other = point.contributors.drop(1).firstOrNull()
        ?: return stringResource(R.string.ja_ext_g02_fused_tap_to_compare)
    return stringResource(
        R.string.ja_ext_g02_fused_conflict_summary,
        other.source.displayName,
        FusionFormat.value(other.value, point.metric),
    )
}

// MARK: - Conflict-compare dialog

/**
 * A small read-only dialog: every source's value for the metric, side by side, with the one NOOP is
 * using marked and its trust reason named. NOOP never adjudicates which is "correct" — it shows the
 * spread and explains its best-signal pick. Transparency, not diagnosis.
 */
@Composable
private fun ConflictCompareDialog(row: FusedRow, onDismiss: () -> Unit) {
    val point = row.point
    Dialog(onDismissRequest = onDismiss) {
        NoopCard(padding = Metrics.cardPadding) {
            Column(
                modifier = Modifier
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Metrics.gap),
            ) {
                SectionHeader(title = localizedFusedMetricLabel(row), overline = stringResource(R.string.ja_ext_g02_fused_sources_differ))
                Text(
                    uiString(R.string.l10n_fused_record_screen_your_bands_report_different_numbers_here_03d20d81),
                    style = NoopType.subhead,
                    color = Palette.textSecondary,
                )

                Column {
                    point.contributors.forEachIndexed { index, contrib ->
                        ContributorRow(
                            contrib = contrib,
                            metricKey = point.metric,
                            isWinner = index == 0,
                        )
                        if (index < point.contributors.lastIndex) {
                            HorizontalDivider(color = Palette.hairline)
                        }
                    }
                }

                point.contributors.firstOrNull()?.let { winner ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = null,
                            tint = Palette.accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            uiString(
                                R.string.l10n_fused_record_screen_noop_shows_the_winner_source_displayname_4a3892cc,
                                winner.source.displayName,
                                localizedArbitrationReason(winner.reason),
                            ),
                            style = NoopType.subhead,
                            color = Palette.textSecondary,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(uiString(R.string.l10n_fused_record_screen_done_e9b450d1), style = NoopType.headline, color = Palette.accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun ContributorRow(
    contrib: ContributingSource,
    metricKey: String,
    isWinner: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .semantics {
                contentDescription = uiString(
                    if (isWinner) R.string.fused_record_contribution_in_use
                    else R.string.l10n_fused_record_screen_contrib_source_displayname_fusionformat_value_contrib_d182dd7f,
                    contrib.source.displayName,
                    FusionFormat.value(contrib.value, metricKey),
                )
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceBadge(
                    contrib.source.displayName,
                    tint = if (isWinner) Palette.accent else Palette.textTertiary,
                )
                if (isWinner) StatePill(stringResource(R.string.ja_ext_g02_fused_using), tone = StrandTone.Accent, showsDot = true)
            }
            Text(localizedArbitrationReason(contrib.reason), style = NoopType.footnote, color = Palette.textTertiary)
        }
        Text(
            FusionFormat.value(contrib.value, metricKey),
            style = NoopType.number(18f),
            color = if (isWinner) Palette.textPrimary else Palette.textSecondary,
        )
    }
}

@Composable
private fun localizedFusedMetricLabel(row: FusedRow): String = when (row.point.metric) {
    "rhr" -> stringResource(R.string.today_card_resting_hr)
    "hrv" -> stringResource(R.string.today_card_hrv)
    "skin_temp" -> stringResource(R.string.today_card_skin_temp_subtitle)
    "spo2" -> stringResource(R.string.ja_ext_g10_fused_metric_blood_o2)
    "steps" -> stringResource(R.string.today_card_steps)
    "active_kcal" -> stringResource(R.string.today_card_calories_subtitle)
    "sleep_total_min" -> stringResource(R.string.ja_ext_g10_fused_metric_asleep_time)
    "sleep_deep_min" -> stringResource(R.string.ja_ext_g10_fused_metric_deep_sleep)
    "sleep_rem_min" -> stringResource(R.string.ja_ext_g10_fused_metric_rem_sleep)
    else -> row.label
}

@Composable
private fun localizedArbitrationReason(reason: String): String = when (reason) {
    "counts directly" -> stringResource(R.string.ja_ext_g10_fused_reason_counts_directly)
    "step estimate" -> stringResource(R.string.ja_ext_g10_fused_reason_step_estimate)
    "best stager" -> stringResource(R.string.ja_ext_g10_fused_reason_best_stager)
    "computed stages" -> stringResource(R.string.ja_ext_g10_fused_reason_computed_stages)
    "phone sleep buckets" -> stringResource(R.string.ja_ext_g10_fused_reason_phone_sleep_buckets)
    "worn sensor" -> stringResource(R.string.ja_ext_g10_fused_reason_worn_sensor)
    "direct sensor" -> stringResource(R.string.ja_ext_g10_fused_reason_direct_sensor)
    "computed on device" -> stringResource(R.string.ja_ext_g10_fused_reason_computed_on_device)
    "phone aggregate" -> stringResource(R.string.ja_ext_g10_fused_reason_phone_aggregate)
    "estimate" -> stringResource(R.string.ja_ext_g10_fused_reason_estimate)
    else -> reason
}

// MARK: - Display formatting (presentation only — the engine returns raw Doubles + raw keys)

/**
 * Formats a fused metric's [Double] value for display by its resolver key. Pure + local to this
 * screen, value-for-value with the Swift `FusionFormat`: the engine deals in numbers, the UI owns
 * units. Sleep/duration keys read as "7h 12m"; temp as "34.1°C"; HR/HRV/steps as integers + unit.
 */
object FusionFormat {
    fun value(v: Double, metricKey: String): String =
        when (MetricArbitrationPolicy.kind(metricKey)) {
            MetricArbitrationPolicy.MetricKind.RESTING_HR,
            MetricArbitrationPolicy.MetricKind.HEART_RATE -> "${v.roundToInt()} bpm"
            MetricArbitrationPolicy.MetricKind.HRV -> "${v.roundToInt()} ms"
            MetricArbitrationPolicy.MetricKind.SPO2 -> "${v.roundToInt()}%"
            MetricArbitrationPolicy.MetricKind.SKIN_TEMP -> String.format("%.1f°C", v)
            MetricArbitrationPolicy.MetricKind.STEPS -> integerGrouped(v)
            MetricArbitrationPolicy.MetricKind.SLEEP -> duration(v)
            MetricArbitrationPolicy.MetricKind.CALORIES -> "${integerGrouped(v)} kcal"
            MetricArbitrationPolicy.MetricKind.OTHER ->
                if (v == Math.floor(v)) v.toInt().toString() else String.format("%.1f", v)
        }

    /** "8,420" — grouped integer. */
    private fun integerGrouped(v: Double): String =
        NumberFormat.getIntegerInstance().format(v.roundToInt())

    /** "7h 12m" from a minutes value; "52m" under an hour; "0m" for nothing. */
    private fun duration(minutes: Double): String {
        val total = maxOf(0, minutes.roundToInt())
        val h = total / 60
        val m = total % 60
        return if (h == 0) "${m}m" else "${h}h ${m}m"
    }
}
