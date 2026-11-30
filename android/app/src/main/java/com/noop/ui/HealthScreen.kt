package com.noop.ui

import com.noop.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Canvas
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import android.widget.Toast
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.noop.analytics.Baselines
import com.noop.analytics.IllnessSignalEngine
import com.noop.analytics.V5HealthSignals
import com.noop.analytics.FitnessAgeEngine
import com.noop.analytics.VitalityEngine
import com.noop.analytics.FitnessAgeReadiness
import com.noop.analytics.FitnessReadinessItem
import com.noop.analytics.FitnessReadinessRole
import com.noop.analytics.FitnessReadinessStatus
import com.noop.analytics.SkinTempDisplay
import com.noop.analytics.VitalBands
import com.noop.ble.LiveState
import com.noop.data.DailyMetric
import com.noop.data.Vo2MaxEstimator
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// MARK: - Health Monitor (ported from Strand/Screens/HealthView.swift)
//
// Live heart-rate hero (streaming HR + HR-zone read-out, derived from the strap's
// R-R stream when the HR field reads 0), then a uniform grid of the body's vital
// signs (respiratory rate, blood O2, resting HR, HRV, skin temp) as fixed-height
// StatTiles, each tinted and captioned with its in-range state. Re-skinned to the
// locked NOOP component system: every surface is a NoopCard/StatTile, every chart
// is a Canvas chart — no ad-hoc card heights or paddings.
//
// macOS parity note: live HR zone/%max reads the user's ProfileStore max heart rate,
// matching Settings/onboarding. SpO2 / respiratory / skin-temp are sleep-window
// aggregates, so the "Vital Signs" grid is sourced from today's DailyMetric.

@Composable
fun HealthScreen(
    vm: AppViewModel,
    onVitalClick: (String) -> Unit = {},
    onOpenLabBook: () -> Unit = {},
    onOpenFusedRecord: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val profile = remember { ProfileStore.from(context.applicationContext) }
    val today by vm.today.collectAsStateWithLifecycle()
    // Full merged daily history — feeds the personal-baseline banding of the vitals grid.
    val days by vm.recentDays.collectAsStateWithLifecycle()
    // v5 skin-temp suite engine results (Cycle / Body clock / Illness heads-up), recomputed each
    // analytics pass and published by the ViewModel. Cycle awareness gates on its opt-in pref.
    val v5Signals by vm.v5Signals.collectAsStateWithLifecycle()
    val cycleEnabled by vm.cycleTrackingEnabled.collectAsStateWithLifecycle()
    val cycleHidden by vm.cycleAwarenessHidden.collectAsStateWithLifecycle()
    val periodStarts by vm.periodStarts.collectAsStateWithLifecycle()
    var showCycleTracker by remember { mutableStateOf(false) }
    val hrMax = profile.hrMax

    // Health Monitor shows live HR too, so it must keep the realtime stream on while it's visible —
    // otherwise leaving the Live page stopped the stream and this page froze (issue #18). Ref-counted
    // in the ViewModel, so handing off between Live and here never drops the stream.
    DisposableEffect(Unit) {
        vm.requestRealtimeHr()
        onDispose { vm.releaseRealtimeHr() }
    }

    // PERF (#scroll-jank): the BLE live state + smoothed bpm tick ~1Hz. Reading them in this body to
    // compute the empty-state gate recomposed the WHOLE Health screen on every HR tick. The body only
    // needs "is a live HR present" (null↔non-null), never the bpm number — so collapse the ticking
    // value to a stable boolean via derivedStateOf: a 72→73 bpm tick produces an EQUAL boolean and the
    // body is NOT recomposed; it only recomposes when live-HR presence actually flips. The live bpm
    // number is rendered in HeartRateSection / SyncStatusSection, which now scope their own collection.
    // Mirrors the shipped Today liveSnap fix. Appearance-preserving.
    val live by vm.live.collectAsStateWithLifecycle()
    val bpm by vm.bpm.collectAsStateWithLifecycle()
    // #103: collect reactively (not .value) so the Latest-readings card recomposes on its own when the
    // SpO₂ candidate map updates, matching VitalSignsScreen — not only incidentally via `days`.
    val spo2CandidateByDay by vm.spo2CandidateByDay.collectAsStateWithLifecycle()
    val hrvOverCountByDay by vm.hrvOverCountByDay.collectAsStateWithLifecycle()   // #1118
    val hasLiveHr by remember { derivedStateOf { displayHr(bpm, live) != null } }

    // LIQUID SKY BACKDROP (the pilot pattern — LiquidScreenSky.kt): the time-of-day liquid sky settles into
    // the theme canvas behind this screen's top region, full-bleed up behind the status bar via the
    // scaffold's topBackground plumbing, replacing the classic scene backdrop. Static (LiquidSkyStatic,
    // inside the helper) — never an animated sky behind a scrolling list. Gated on the shared "Day-cycle
    // background" pref (default ON) exactly like Today; OFF passes null so the scaffold paints the flat
    // surface canvas instead.
    val showDayCycleBackground = remember { NoopPrefs.showDayCycleBackground(context) }
    val skyBehindCards = remember { NoopPrefs.skyBehindCards(context) }

    LazyScreenScaffold(
        title = uiString(R.string.l10n_health_screen_health_monitor_c4abc3fc),
        subtitle = stringResource(R.string.ja_ext_g04_health_subtitle),
        topBackground = screenBackdropSlot(showDayCycleBackground, skyBehindCards),
        // Sky-behind-cards fills the viewport so the transparent cards reveal the sky the whole way
        // down (Today / Trends / Sleep / metric-detail parity - same two prefs, same two behaviours).
        fullBleedBackground = screenBackdropFullBleed(showDayCycleBackground, skyBehindCards),
    ) {
        if (today == null && !hasLiveHr) {
            // Even with no history yet, a freshly-connected strap can be told to sync now (#364) — the
            // manual "Sync now" + honest status sits above the empty state so it's always reachable.
            item { SyncStatusSection(vm = vm, onSyncNow = { vm.syncNow() }) }
            item { Spacer(Modifier.height(Metrics.selectorTopUp)) }
            item { HealthEmptyState() }
        } else {
            // Manual "Sync now" + honest sync status (#364) — the first section so the strap-history
            // control is reachable above the live hero. Mirrors HealthView.swift's top Sync section.
            item { SyncStatusSection(vm = vm, onSyncNow = { vm.syncNow() }) }
            item { Spacer(Modifier.height(Metrics.selectorTopUp)) }
            // ScreenScaffold applies a 20dp arrangement gap between its direct children;
            // a small top-up reaches the section gap (28dp) used between macOS sections.
            item { HeartRateSection(vm = vm, hrMax = hrMax) }
            item { Spacer(Modifier.height(Metrics.selectorTopUp)) }
            item {
                VitalsSection(
                    title = uiString(R.string.l10n_health_screen_vital_signs_e7d9e1b1),
                    overline = stringResource(R.string.ja_ext_g04_health_latest_readings),
                    trailing = null,
                    vitals = latestVitals(
                        days,
                        UnitPrefs.temperature(LocalContext.current),
                        spo2CandidateByDay,
                        NoopPrefs.spo2CandidateDisplay(LocalContext.current),
                        hrvOverCountByDay = hrvOverCountByDay,   // #1118
                    ),
                    onVitalClick = onVitalClick,
                    captionMode = VitalCaptionMode.AS_OF,
                )
            }
            // FITNESS AGE — the weekly Saturday number from the engine (resting HR + activity vs your
            // age), with an honest readiness checklist behind a tap. Authoritative value comes from the
            // metricSeries the IntelligenceEngine writes; readiness is derived from what this screen sees.
            item { Spacer(Modifier.height(Metrics.selectorTopUp)) }
            item { FitnessAgeSection(vm = vm, days = days, profile = profile, onOpenSettings = onOpenSettings) }
            item { VitalitySection(vm = vm, days = days, profile = profile) }
            // SKIN TEMPERATURE (v5 pillar) — Cycle awareness (opt-in), Body clock + an illness heads-up,
            // each from a pure engine RESULT the ViewModel publishes. A section of Health, never its own
            // destination (umbrella §2.4). Non-clinical observations about your own numbers.
            item { Spacer(Modifier.height(Metrics.selectorTopUp)) }
            item {
                SkinTempSuiteSection(
                    signals = v5Signals,
                    cycleEnabled = cycleEnabled,
                    // #801: gate the cycle-awareness OPT-IN to profiles it can apply to (sex-gated, pure
                    // helper). Cycle phase is read from the menstrual skin-temperature shift, so the
                    // invitation is NOT offered for male profiles. Matches iOS SkinTempSection.cycleOptInApplies.
                    cycleOptInApplies = cycleAwarenessVisible(profile.sex, cycleHidden),
                    onEnableCycle = { vm.setCycleTrackingEnabled(true) },
                    onLogPeriod = { vm.logPeriodStart() },
                    onOpenCycleTracker = { showCycleTracker = true },
                    // #801: symmetric off-control. Cycle awareness could be turned ON here but only OFF from
                    // Automations; let the user turn it off in-place where they turned it on.
                    onTurnOffCycle = { vm.setCycleTrackingEnabled(false) },
                )
            }
            // CONTRIBUTORS (README screen #5, recovery detail) — the signals behind recovery as
            // labelled progress bars in the shared stage/zone bar style, mirroring Today's section.
            item { Spacer(Modifier.height(Metrics.selectorTopUp)) }
            item { HealthContributorsSection(today) }
            // RECORDS & SOURCES (Swift parity) — deep-link rows into the local Lab Book and the
            // "Your Data, Fused" record, so both are discoverable from Health, not just the drawer.
            item { Spacer(Modifier.height(Metrics.selectorTopUp)) }
            item {
                RecordsAndSourcesSection(
                    onOpenLabBook = onOpenLabBook,
                    onOpenFusedRecord = onOpenFusedRecord,
                )
            }
        }
    }

    if (showCycleTracker) {
        v5Signals?.cycle?.let { cycle ->
            CycleTrackerDialog(
                result = cycle,
                starts = periodStarts,
                onLog = vm::logPeriodStart,
                onDelete = vm::deletePeriodStart,
                onDeleteAll = vm::deleteAllPeriodStarts,
                onDismiss = { showCycleTracker = false },
            )
        }
    }
}

// MARK: - Sync status + "Sync now" (#364)
//
// Manual "Sync now" control + honest sync status, mirroring HealthView.swift's SyncStatusSection (which
// itself mirrors this screen's Android Sync-now button). Reads only LiveState (connection + backfill +
// last-sync), so the ~1Hz HR hero doesn't drag it through re-renders. The button reaches the BLE engine's
// gated entry point (vm.syncNow → WhoopBleClient.syncNow) — a no-op when no strap is connected or a sync
// is already running, so it's safe regardless of state. The status line explains itself when no strap is
// connected; while a sync runs it shows the shared in-progress note + live chunk count; otherwise it
// shows when history last synced.

@Composable
private fun SyncStatusSection(vm: AppViewModel, onSyncNow: () -> Unit) {
    // PERF (#scroll-jank): collect the BLE live state HERE, inside the leaf, instead of receiving it
    // from the screen body. The live object identity changes ~1Hz with each HR tick; reading it at body
    // scope recomposed the whole Health screen. Scoping the collection to this section confines that
    // ~1Hz churn to the (cheap) sync card alone. The fields read below are slow-changing; only this
    // leaf re-runs per tick. Appearance + behaviour identical.
    val live by vm.live.collectAsStateWithLifecycle()
    // The strap link is usable for a manual offload kick (matches WhoopBleClient.syncNow's own gate).
    // historyReady, not `bonded`: on a 5/MG the live-HR path sets `bonded` for a strap that has never
    // completed a handshake, so this button enabled itself and beginBackfill then declined it silently.
    val canSync = live.connected && live.bonded && live.historyReady && !live.backfilling
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        SectionHeader(
            stringResource(R.string.ja_ext_g04_health_sync),
            overline = stringResource(R.string.ja_ext_g04_health_strap_history),
            trailing = if (live.connected) {
                stringResource(if (live.bonded) R.string.recording_chip_title_connected else R.string.ja_ext_g04_health_pairing)
            } else {
                stringResource(R.string.ja_ext_g04_health_offline)
            },
        )

        NoopCard(tint = Palette.chargeColor) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // Status line: an in-progress note while syncing (with the live chunk count), an honest
                // "not connected" pill, a last-synced read-out, else a "ready to sync"/"pairing" pill.
                when {
                    live.backfilling -> SyncingHistoryNote(chunks = live.syncChunksThisSession)
                    !live.connected -> StatePill(
                        title = uiString(R.string.l10n_health_screen_no_strap_connected_fb37b99e),
                        tone = StrandTone.Neutral,
                        showsDot = false,
                    )
                    live.lastSyncAt != null -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
                    ) {
                        StatePill(title = uiString(R.string.l10n_health_screen_history_synced_8339779d), tone = StrandTone.Positive)
                        Text(
                            healthRelativeAgo(live.lastSyncAt!!),
                            style = NoopType.footnote,
                            color = Palette.textSecondary,
                        )
                    }
                    else -> StatePill(
                        // Same condition as the button below it. Keyed on `bonded` this said "Ready to
                        // sync", not pulsing, directly above a DISABLED Sync now — on exactly the strap
                        // that cannot sync. Before the button was gated the two agreed (both wrong);
                        // gating one without the other is what made them contradict.
                        title = stringResource(if (live.historyReady) R.string.ja_ext_g04_health_ready_to_sync else R.string.ja_ext_g04_health_pairing),
                        tone = StrandTone.Accent,
                        showsDot = true,
                        pulsing = !live.historyReady,
                    )
                }

                // "Sync now" — routed through the unified NoopButton (Secondary, full-width) so the label
                // sits centred at the standard control height like every other primary control, matching
                // HealthView.swift's `NoopButton(..., kind: .secondary, fullWidth: true)`. Disabled unless
                // connected+bonded and not already syncing; the gated BLE entry point is a safe no-op
                // otherwise. (Total pending records are unknowable from the protocol, so no progress %.)
                val syncA11y = stringResource(
                    when {
                        canSync -> R.string.ja_ext_g04_health_sync_now_a11y_ready
                        live.backfilling -> R.string.ja_ext_g04_health_sync_now_a11y_syncing
                        else -> R.string.ja_ext_g04_health_sync_now_a11y_offline
                    },
                )
                NoopButton(
                    text = stringResource(if (live.backfilling) R.string.ja_ext_g04_health_syncing else R.string.ja_ext_g04_health_sync_now),
                    leadingIcon = Icons.Filled.Sync,
                    kind = NoopButtonKind.Secondary,
                    fullWidth = true,
                    enabled = canSync,
                    modifier = Modifier.semantics {
                        contentDescription = syncA11y
                    },
                    onClick = onSyncNow,
                )

                Text(
                    syncHelperText(live),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            }
        }
    }
}

/** The helper line below the Sync-now button: explains the current state (syncing / offline / pairing /
 *  ready), copy-matched to HealthView.swift's SyncStatusSection.helperText. */
@Composable
private fun syncHelperText(live: LiveState): String = stringResource(
    when {
        live.backfilling -> R.string.ja_ext_g04_health_sync_helper_syncing
        !live.connected -> R.string.ja_ext_g04_health_sync_helper_offline
        // historyReady, not `bonded`. This branch already said the right thing and simply never fired on the
        // strap that needed it: `bonded` is set by the live-HR path, so a 5/MG that never completed a
        // handshake fell through to the "syncs right away" line, directly under a Sync-now button that had
        // just been disabled. Same condition as the button and the card title, so all three agree.
        !live.historyReady -> R.string.ja_ext_g04_health_sync_helper_pairing
        else -> R.string.ja_ext_g04_health_sync_helper_ready
    },
)

/** Localized relative-time label for Health's last-sync readout (mirrors Live's relativeAgo). */
@Composable
private fun healthRelativeAgo(epochSec: Long, nowSec: Long = System.currentTimeMillis() / 1000L): String {
    val d = (nowSec - epochSec).coerceAtLeast(0)
    return when {
        d < 60L -> stringResource(R.string.ja_ext_g04_relative_just_now)
        d < 3600L -> stringResource(R.string.ja_ext_g04_relative_min_ago, d / 60L)
        d < 86_400L -> stringResource(R.string.ja_ext_g04_relative_hour_ago, d / 3600L)
        else -> stringResource(R.string.ja_ext_g04_relative_day_ago, d / 86_400L)
    }
}

// MARK: - Records & sources (Swift parity) — discoverable deep-links into the on-device records
//
// Mirrors the Swift Health screen's "Records & sources" section: two clickable rows that route into
// the Lab Book (your own bloods / BP / body numbers) and the fused multi-source record ("Your Data,
// Fused"). Both live entirely on this phone, so the overline says so. Plain navigation rows in the
// house NoopCard style with an icon, a title/subtitle and a trailing chevron, each carrying a single
// combined contentDescription for screen readers.

@Composable
private fun RecordsAndSourcesSection(
    onOpenLabBook: () -> Unit,
    onOpenFusedRecord: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        SectionHeader(
            stringResource(R.string.ja_ext_g04_health_records_sources),
            overline = stringResource(R.string.ja_ext_g04_health_on_this_phone),
        )
        RecordRow(
            icon = Icons.AutoMirrored.Filled.MenuBook,
            tint = Palette.metricCyan,
            title = stringResource(R.string.l10n_health_screen_lab_book_f966c140),
            subtitle = stringResource(R.string.ja_ext_g04_health_lab_book_subtitle),
            onClick = onOpenLabBook,
        )
        RecordRow(
            icon = Icons.AutoMirrored.Filled.CompareArrows,
            tint = Palette.accent,
            title = stringResource(R.string.l10n_health_screen_your_data_fused_a740fd4a),
            subtitle = stringResource(R.string.ja_ext_g04_health_fused_subtitle),
            onClick = onOpenFusedRecord,
        )
    }
}

/** One navigation row in the Records & sources section: a tinted glyph, a title + subtitle, and a
 *  trailing chevron, wrapped in a clickable NoopCard with a combined accessibility label. */
@Composable
private fun RecordRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    // liquidPress on the whole tappable row — the SAME interactionSource drives the clickable + the press
    // so the card settles inward on tap (the pilot LiquidPressStyle feel). Nav route is unchanged.
    val interaction = remember { MutableInteractionSource() }
    NoopCard(
        modifier = Modifier
            .liquidPress(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .semantics { contentDescription = uiString(R.string.l10n_health_screen_title_subtitle_8d9004e8, title, subtitle) },
        padding = Metrics.space16,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Metrics.space12),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(Metrics.cornerSm))
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Metrics.space2)) {
                Text(title, style = NoopType.headline, color = Palette.textPrimary)
                Text(subtitle, style = NoopType.footnote, color = Palette.textTertiary)
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = Palette.textTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

// MARK: - Skin-temperature suite (v5 pillar) — a Health section
//
// Composes the locked SkinTempCardsScreen cards from the engine RESULTS the ViewModel publishes:
//   • Cycle awareness — OPT-IN (default OFF). Shows the opt-in card until enabled, then the result card.
//   • Body clock — rendered only when the engine returned a phase estimate (the activity-bin input pipe
//     is a future source; until then it's silently absent rather than a faked card).
//   • Illness heads-up — rendered only when the engine returned a non-quiet level, mirroring the existing
//     amber-alert treatment; never a diagnosis.
// Every card carries its own privacy + non-clinical copy; the section header keeps the umbrella framing.

/**
 * #801: whether the cycle-awareness OPT-IN invitation should be offered for a profile with this [sex]
 * value. Cycle phase is read from the menstrual skin-temperature shift, so the invitation is NOT offered
 * for a male profile; "female"/"nonbinary" (and any unrecognised value, default-show rather than hide)
 * qualify. Pure so it's unit-tested directly; mirrors the iOS SkinTempSection.cycleOptInApplies
 * (`profile.sex.lowercased() != "male"`). ProfileStore.sex is "male" | "female" | "nonbinary".
 */
internal fun cycleOptInApplies(sex: String): Boolean = sex.lowercase(Locale.US) != "male"

/** #hide-cycle: whether the cycle-awareness OFFER is VISIBLE — eligible by sex AND not hidden by the
 *  user's "not for me" opt-out. USER-controlled, never age-based. Pure, unit-tested; twin of iOS
 *  ProfileStore.cycleAwarenessVisible(sex:hidden:). */
internal fun cycleAwarenessVisible(sex: String, hidden: Boolean): Boolean =
    cycleOptInApplies(sex) && !hidden

@Composable
private fun SkinTempSuiteSection(
    signals: V5HealthSignals.Snapshot?,
    cycleEnabled: Boolean,
    // #801: whether the cycle-awareness opt-in invitation is offered for this profile (sex-gated).
    cycleOptInApplies: Boolean,
    onEnableCycle: () -> Unit,
    onLogPeriod: () -> Unit,
    onOpenCycleTracker: () -> Unit,
    // #801: symmetric off-control, surfaced on the live card.
    onTurnOffCycle: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        SectionHeader(
            stringResource(R.string.l10n_health_screen_skin_temperature_f59127f6),
            overline = stringResource(R.string.ja_ext_g04_health_from_nightly_readings),
        )

        // Illness heads-up first when it has something to say (it's the most time-sensitive card).
        signals?.illness?.let { illness ->
            if (illness.level != IllnessSignalEngine.Level.QUIET) {
                HeadsUpCard(result = illness, distance = signals.illnessDistance)
            }
        }

        // Cycle awareness (#801): when ON, the live result carries a symmetric off-control. When OFF, the
        // opt-in invitation is shown ONLY for profiles it can apply to (sex-gated); a male profile that
        // previously enabled it still sees its existing card, only the invitation is gated.
        if (cycleEnabled) {
            signals?.cycle?.let {
                CycleAwarenessCard(
                    result = it,
                    onLogPeriod = onLogPeriod,
                    onOpenDetail = onOpenCycleTracker,
                    onTurnOff = onTurnOffCycle,
                )
            }
        } else if (cycleOptInApplies) {
            CycleAwarenessOptInCard(onEnable = onEnableCycle)
        }

        // Body clock: only when the engine produced an estimate (no faked card while the input pipe is empty).
        signals?.bodyClock?.let { BodyClockCard(estimate = it) }

        Text(
            uiString(R.string.l10n_health_screen_cycle_phase_body_clock_and_illness_59e2d9a4),
            style = NoopType.footnote,
            color = Palette.textTertiary,
        )
    }
}

// MARK: - Contributors (README screen #5) — labelled progress bars on the health detail
//
// "CONTRIBUTORS" — the signals that drive recovery (HRV / Resting HR / Sleep / Respiratory), each as a
// labelled progress bar in the shared stage/zone bar style (inset track, round-capped metric-hue fill,
// right-aligned read-out). Per the Titanium & Gold recovery detail, HRV + Resting HR read on the gold
// recovery world and Sleep + Respiratory on the blue sleep world. A SOLID/CALIBRATING pill states data
// confidence. Fractions are presentation-only normalisations of today's row to typical adult spans —
// no scoring change. Mirrors the Today RecoveryContributorsSection so the two screens read identically.

@Composable
private fun HealthContributorsSection(day: DailyMetric?) {
    val hrv = day?.avgHrv
    val rhr = day?.restingHr?.toDouble()
    val sleepMin = day?.totalSleepMin
    val resp = day?.respRateBpm
    if (hrv == null && rhr == null && sleepMin == null && resp == null) return

    // SOLID once recovery has been scored from these signals; CALIBRATING while the baseline seeds.
    val solid = day.recovery != null
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.weight(1f)) {
                SectionHeader(
                    stringResource(R.string.today_contributors),
                    overline = stringResource(R.string.l10n_today_screen_recovery_ea924f72),
                )
            }
            StatePill(
                title = stringResource(if (solid) R.string.today_score_solid else R.string.today_confidence_calibrating),
                tone = if (solid) StrandTone.Accent else StrandTone.Neutral,
            )
        }
        NoopCard {
            Column(verticalArrangement = Arrangement.spacedBy(Metrics.space16)) {
                // Recovery-world tints, matched to HealthView.swift's RecoveryContributorsSection (NO gold):
                // HRV = teal (metricCyan), Resting HR = WHOOP green (chargeColor, the recovery contributor
                // hue), Sleep + Respiratory share the blue sleep world (sleepLight). Each bar reveals with
                // a staggered fade+rise, mirroring iOS `.staggeredAppear(index:)`.
                ContributorBar(
                    label = stringResource(R.string.today_card_hrv),
                    readout = hrv?.let { "${it.roundToInt()} ms" } ?: "—",
                    fraction = hrv?.let { (it - 20.0) / 100.0 },
                    color = Palette.metricCyan,
                    modifier = Modifier.staggeredAppear(0),
                )
                ContributorBar(
                    label = uiString(R.string.l10n_health_screen_resting_hr_26677094),
                    readout = rhr?.let { "${it.roundToInt()} bpm" } ?: "—",
                    fraction = rhr?.let { 1.0 - ((it - 40.0) / 40.0) },
                    color = Palette.chargeColor,
                    modifier = Modifier.staggeredAppear(1),
                )
                ContributorBar(
                    label = uiString(R.string.l10n_health_screen_sleep_3cac34e6),
                    readout = sleepMin?.let { sleepHoursText(it) } ?: "—",
                    fraction = sleepMin?.let { (it / 60.0) / 8.0 },
                    color = Palette.sleepLight,
                    modifier = Modifier.staggeredAppear(2),
                )
                ContributorBar(
                    label = uiString(R.string.l10n_health_screen_respiratory_1cd8c175),
                    readout = resp?.let { String.format(Locale.US, "%.1f rpm", it) } ?: "—",
                    fraction = resp?.let { 1.0 - ((it - 12.0) / 8.0) },
                    color = Palette.sleepLight,
                    modifier = Modifier.staggeredAppear(3),
                )
                Text(
                    uiString(R.string.l10n_health_screen_baselines_learned_on_device_over_14_c107f375),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            }
        }
    }
}

/** "Hh Mm" for sleep minutes, matching the Today Rest read-out. */
@Composable
private fun sleepHoursText(totalMin: Double): String {
    val t = totalMin.roundToInt()
    return stringResource(R.string.ja_ext_g04_duration_hm, t / 60, t % 60)
}

/** One labelled contributor bar: a label + right-aligned read-out over the NOOP signature segmented
 *  [PipBar] (metric-hue pips that cascade up to the strength on appear/change), mirroring
 *  HealthView.swift's `ContributorBar` / `PipBar(value:tint:)`. A null fraction renders an empty
 *  (calibrating) bar — no fabricated fill. */
@Composable
private fun ContributorBar(
    label: String,
    readout: String,
    fraction: Double?,
    color: Color,
    modifier: Modifier = Modifier,
) {
    // PipBar takes a 0…100 value; map the presentation fraction up onto that span (null → empty bar).
    val strength = fraction?.coerceIn(0.0, 1.0)?.let { (it * 100.0).toFloat() } ?: 0f
    Column(
        modifier = modifier.semantics { contentDescription = uiString(R.string.l10n_health_screen_label_readout_3f166607, label, readout) },
        verticalArrangement = Arrangement.spacedBy(Metrics.space6),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Overline(label, modifier = Modifier.weight(1f))
            Text(readout, style = NoopType.captionNumber, color = Palette.textPrimary)
        }
        PipBar(value = strength, tint = color)
    }
}

// MARK: - Fitness Age
//
// The on-device "Fitness Age": a weekly number (the engine keys it to each week's Saturday) that maps
// resting HR + recent activity against population norms for your age. The AUTHORITATIVE value is the
// latest "fitness_age" the IntelligenceEngine writes into metricSeries under the computed "-noop"
// source — this section only READS it; it never recomputes the headline. Honest framing throughout:
// it's a fitness comparison (± 5 yr band), never a biological age, and weight/height/waist live under
// "Sharpens your VO₂max", never as if they sharpen the age. When no value exists yet we show the
// readiness checklist instead, so the user knows exactly what's still needed.

/** Fitness Age readiness from what a screen can see: RHR coverage over the last 7 merged daily rows
 *  (drives the "N more nights" countdown), a scored-strain day as the activity signal, and the profile
 *  basics. Shared by the Health hub's [FitnessAgeSection] and the Today card's [VitalDetailScreen]
 *  tap-through so ONE gate feeds both surfaces (no drift). Returns (rhrDays, readiness) — rhrDays also
 *  feeds the not-ready lead. Approximate by design; the weekly value is the authority, this explains gaps. */
@Composable
private fun rememberFitnessReadiness(days: List<DailyMetric>, profile: ProfileStore): Pair<Int, FitnessAgeReadiness> {
    val rhrDays = remember(days) { days.takeLast(7).count { it.restingHr != null } }
    val readiness = remember(days, profile.age, profile.sex, profile.waistCm) {
        val activityDays = days.takeLast(7).count { it.strain != null }
        FitnessAgeEngine.assessReadiness(
            hasAge = profile.age > 0,
            hasSex = profile.sex.isNotBlank(),
            rhrDays = rhrDays,
            activityDays = activityDays,
            hasHeightWeight = profile.heightCm > 0 && profile.weightKg > 0,
            hasWaist = profile.waistCm > 0,
        )
    }
    return rhrDays to readiness
}

@Composable
private fun FitnessAgeSection(vm: AppViewModel, days: List<DailyMetric>, profile: ProfileStore, onOpenSettings: () -> Unit = {}) {
    val context = LocalContext.current
    // Latest weekly value + its optional VO₂max companion, read once (metricSeries has no Flow, so we
    // re-read whenever the merged history changes — a fresh sync/import is what moves these).
    var fitnessAge by remember { mutableStateOf<Double?>(null) }
    var vo2max by remember { mutableStateOf<Double?>(null) }
    var vo2maxEstimator by remember { mutableStateOf<Vo2MaxEstimator?>(null) }
    // Manual-refresh plumbing: the not-ready card's refresh button recomputes Fitness Age NOW and bumps
    // this tick, which re-keys the read below so a freshly written value shows without waiting for a sync.
    var refreshTick by remember { mutableStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(days, refreshTick) {
        // Latest-value reads (LIMIT-1 per source) — the full-series `.lastOrNull()` scan is gone (perf).
        val fa = runCatching {
            vm.repo.latestMetricComputedUnion(vm.activeStrapId, "fitness_age")?.value
        }.getOrNull()
        val vo2Row = runCatching {
            vm.repo.latestMetricComputedUnion(vm.activeStrapId, "vo2max_est")
        }.getOrNull()
        val estimator = vo2Row?.let { row ->
            runCatching {
                Vo2MaxEstimator.fromProvenanceId(
                    vm.repo.scoreInputSource(row.deviceId, row.day, row.key),
                )
            }.getOrNull()
        }
        fitnessAge = fa
        vo2max = vo2Row?.value
        vo2maxEstimator = estimator
    }

    // Readiness from what THIS screen can see: the last 7 merged daily rows. RHR coverage drives the
    // age; activity (a scored strain day) is an enrichment signal; height/weight/waist sit under the
    // VO₂max role. Age/sex come from the profile. Approximate by design — the weekly value is the
    // authority; this just explains the gaps.
    // rhrDays drives BOTH the readiness verdict AND the not-ready countdown lead. Shared with the Today
    // card's tap-through (VitalDetailScreen) via one helper so a single gate feeds both surfaces.
    val (rhrDays, readiness) = rememberFitnessReadiness(days, profile)

    var showChecklist by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        SectionHeader(
            stringResource(R.string.l10n_health_screen_fitness_age_12383b4a),
            overline = stringResource(R.string.ja_ext_g04_health_weekly),
            trailing = stringResource(R.string.ja_ext_g04_health_plus_minus_5_yr),
        )
        val value = fitnessAge
        if (value != null) {
            FitnessAgeHero(
                fitnessAge = value,
                chronoAge = profile.age,
                vo2max = vo2max,
                vo2maxEstimator = vo2maxEstimator,
                onHowAccurate = { showChecklist = !showChecklist },
                checklistOpen = showChecklist,
            )
            // #1391: VO₂max is shown even without a waist (the Uth HR-ratio fallback), so a waist no longer
            // "unlocks" the number — it upgrades it to the more accurate Nes waist-based estimate. Key on
            // waist being unset and nudge for it (tap → Settings) to sharpen the figure already displayed.
            if (profile.waistCm <= 0.0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenSettings)
                        .padding(vertical = Metrics.space8),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
                ) {
                    Icon(Icons.Filled.MonitorHeart, contentDescription = null,
                        tint = Palette.metricCyan, modifier = Modifier.size(16.dp))
                    Text(
                        uiString(R.string.l10n_health_screen_add_your_waist_for_a_more_accurate_vo_max_829f5e1e),
                        style = NoopType.footnote, color = Palette.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                        tint = Palette.textTertiary, modifier = Modifier.size(16.dp))
                }
            }
            if (showChecklist) {
                FitnessReadinessCard(readiness = readiness, headed = false, onOpenSettings = onOpenSettings)
            }
        } else {
            // No weekly value yet — lead with a concrete countdown, then the checklist. The refresh button
            // forces the weekly recompute now (from stored data), so a ready user doesn't have to wait.
            FitnessReadinessCard(
                readiness = readiness, headed = true,
                lead = fitnessReadyLead(rhrDays, profile.age > 0, profile.sex.isNotBlank()),
                refreshing = refreshing,
                onRefresh = {
                    refreshing = true
                    vm.refreshFitnessAgeNow { wrote ->
                        refreshing = false
                        refreshTick++
                        Toast.makeText(
                            context,
                            context.getString(
                                if (wrote) R.string.ja_ext_g04_health_fitness_age_updated
                                else R.string.ja_ext_g04_health_fitness_age_not_enough_wear,
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
            )
        }
    }
}

/** Vitality / Body Age: a weekly 0–100 wellness score + Body Age in years, computed by
 *  IntelligenceEngine from the mortality-hazard model and read from metricSeries. A wellness trend
 *  from your habits — NOT a clinical biological age. Recomputes the live best/worst factor for the why. */
@Composable
private fun VitalitySection(vm: AppViewModel, days: List<DailyMetric>, profile: ProfileStore) {
    var vitality by remember { mutableStateOf<Double?>(null) }
    var bodyAge by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(days) {
        // Latest-value reads (LIMIT-1 per source) — the full-series `.lastOrNull()` scan is gone (perf).
        vitality = runCatching {
            vm.repo.latestMetricComputedUnion(vm.activeStrapId, "vitality")?.value
        }.getOrNull()
        bodyAge = runCatching {
            vm.repo.latestMetricComputedUnion(vm.activeStrapId, "body_age")?.value
        }.getOrNull()
    }
    val contributions = remember(days, profile.age) {
        val last7 = days.takeLast(7)
        val nights = last7.mapNotNull { it.totalSleepMin }.map { it / 60.0 }.filter { it > 0 }
        val hrvs = last7.mapNotNull { it.avgHrv }
        val rhrs = last7.mapNotNull { it.restingHr }.map { it.toDouble() }
        val steps = last7.mapNotNull { it.steps }.map { it.toDouble() }
        fun mean(a: List<Double>): Double? = if (a.isEmpty()) null else a.average()
        // Match the STORED headline's aggregation (IntelligenceEngine.medianOfDoubles): median resting HR +
        // HRV (robust to one outlier night), mean sleep + steps — so this "what's driving it" breakdown
        // reconciles with the Vitality / Body Age number it explains rather than drifting on the mean (review).
        fun median(a: List<Double>): Double? {
            if (a.isEmpty()) return null
            val s = a.sorted(); val n = s.size
            return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
        }
        VitalityEngine.contributions(VitalityEngine.Inputs(
            chronoAge = profile.age.toDouble(), restingHR = median(rhrs), sleepHours = mean(nights),
            sleepConsistency = VitalityEngine.sleepConsistency(nights),
            rmssd = median(hrvs), rmssdNorm = VitalityEngine.rmssdNorm(profile.age.toDouble()), steps = mean(steps)))
    }
    val v = vitality; val ba = bodyAge
    if (v != null && ba != null) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
            SectionHeader(
                stringResource(R.string.l10n_health_screen_vitality_be320b06),
                overline = stringResource(R.string.ja_ext_g04_health_weekly),
                trailing = stringResource(R.string.ja_ext_g04_health_body_age_value, ba.roundToInt()),
            )
            VitalityHero(vitality = v, bodyAge = ba, chronoAge = profile.age, contributions = contributions)
        }
    }
}

@Composable
private fun VitalityHero(
    vitality: Double, bodyAge: Double, chronoAge: Int,
    contributions: List<VitalityEngine.Contribution>,
) {
    val delta = chronoAge - bodyAge.roundToInt()
    val younger = bodyAge < chronoAge
    val sorted = contributions.sortedBy { it.lnHazard }
    val best = sorted.firstOrNull()
    val worst = sorted.lastOrNull()
    // The frosted liquid hero-card wrapper floats the vessel + white count-up over the sky (the pilot).
    LiquidHeroCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Overline(stringResource(R.string.l10n_health_screen_vitality_be320b06))
                    // The Vitality 0–100 rides a filling LiquidVessel on the charge world, the count-up
                    // number rolled up over it (white, tabular) — the Today HeroScoreVessel idiom. Same
                    // value + fraction (vitality / 100) as the bare headline this replaced.
                    HealthHeroVessel(
                        fraction = vitality / 100.0,
                        value = vitality,
                        tint = Palette.chargeColor,
                        diameter = 96.dp,
                    )
                    Text(uiString(R.string.l10n_health_screen_out_of_100_da0953a8), style = NoopType.footnote, color = Palette.textTertiary)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Overline(stringResource(R.string.ja_ext_g04_health_body_age))
                    CountUpText(
                        value = bodyAge,
                        format = { it.roundToInt().toString() },
                        style = NoopType.number(34f),
                        color = Palette.textPrimary,
                    )
                    val absDelta = kotlin.math.abs(delta)
                    val deltaText = when {
                        delta == 0 -> stringResource(R.string.ja_ext_g04_vitality_about_your_age)
                        younger && absDelta == 1 -> stringResource(R.string.ja_ext_g04_vitality_year_younger_one, absDelta)
                        younger -> stringResource(R.string.ja_ext_g04_vitality_year_younger_other, absDelta)
                        absDelta == 1 -> stringResource(R.string.ja_ext_g04_vitality_year_older_one, absDelta)
                        else -> stringResource(R.string.ja_ext_g04_vitality_year_older_other, absDelta)
                    }
                    Text(
                        deltaText,
                        style = NoopType.footnote,
                        color = if (delta == 0) Palette.textSecondary
                        else if (younger) Palette.statusPositive else Palette.statusWarning,
                    )
                }
            }
            if (best != null && best.lnHazard < 0) {
                Text(uiString(R.string.l10n_health_screen_helping_most_best_label_edee8773, best.label), style = NoopType.footnote, color = Palette.statusPositive)
            }
            if (worst != null && worst.lnHazard > 0) {
                Text(uiString(R.string.l10n_health_screen_holding_you_back_worst_label_863a1809, worst.label), style = NoopType.footnote, color = Palette.statusWarning)
            }
            Text(
                uiString(R.string.l10n_health_screen_a_wellness_estimate_from_your_habits_d00f36de),
                style = NoopType.footnote, color = Palette.textTertiary,
            )
        }
    }
}

// MARK: - Liquid hero-card wrapper + hero vessel (the pilot idiom)
//
// The frosted translucent-black hero-card wrapper (mock rgba(13,14,20,.80), radius 26, white@0.11
// hairline) that floats the hero over the day-of-sky so the vessel + white count-up stay crisp — the
// card does the contrast work, not a muted sky. Byte-matched to the Today pilot's LIQUID_HERO_* values.
private val HEALTH_HERO_RADIUS: Dp = 26.dp

/** Wrap a hero's content in the frosted liquid glass surface so it floats over the sky backdrop. Applied
 *  to the HERO cards only (Fitness Age, Vitality), matching the pilot's heroCard: the content sits DIRECTLY
 *  in the translucent box (no inner NoopCard surface to double up on the glass), padded like a card. */
@Composable
private fun LiquidHeroCard(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HEALTH_HERO_RADIUS))
            .background(Palette.heroFill.copy(alpha = Palette.heroFill.alpha * CardAppearance.opacity))
            .border(1.dp, Palette.heroBorder.copy(alpha = Palette.heroBorder.alpha * CardAppearance.opacity), RoundedCornerShape(HEALTH_HERO_RADIUS))
            .padding(Metrics.cardPadding),
    ) {
        content()
    }
}

/**
 * The health hero gauge: a [LiquidVessel] filled to [fraction] (0..1) in the domain [tint], with a
 * [CountUpText] rolled up over it — white, tabular, a soft shadow, hit-transparent so a tap falls through
 * to the vessel (which owns its own splash+haptic). The Today `HeroScoreVessel` idiom, reused verbatim so
 * the Fitness Age / Vitality numbers ride a filling vessel instead of a bare hand-drawn gauge. The number
 * size tracks the diameter (≈0.27×, capped) so the vessel and numeral stay balanced. Values/fraction/tint
 * are the SAME as the number this replaced — presentation only.
 */
@Composable
private fun HealthHeroVessel(
    fraction: Double,
    value: Double,
    tint: Color,
    diameter: Dp,
    modifier: Modifier = Modifier,
    animated: Boolean = true,
    format: (Double) -> String = { it.roundToInt().toString() },
) {
    Box(modifier = modifier.size(diameter), contentAlignment = Alignment.Center) {
        LiquidVessel(
            value = fraction.coerceIn(0.0, 1.0),
            tint = tint,
            animated = animated,
            modifier = Modifier.size(diameter),
        )
        val numberSp = (diameter.value * 0.27f).coerceIn(20f, 30f)
        CountUpText(
            value = value,
            format = format,
            style = NoopType.number(numberSp, weight = FontWeight.Bold)
                .copy(shadow = Shadow(color = Color.Black.copy(alpha = 0.5f), offset = Offset(0f, 1f), blurRadius = 6f)),
            color = Color.White,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/**
 * The symbol a stored Fitness Age needs when it is sitting on a reporting bound (#2173).
 *
 * `FitnessAgeEngine` clamps to [minAge, maxAge], so every model output below 20 is stored as exactly
 * 20.0 and every output above 80 as exactly 80.0. A reader cannot tell those from a genuine 20 or 80,
 * and the number looks as exact as any other, which is what makes a floored reading read like a sync
 * or scoring fault rather than the edge of the scale.
 *
 * Decided from the value rather than carried out of the engine deliberately. The clamp returns the
 * bound constant itself, so equality is exact and needs no tolerance, and deciding here covers the
 * weekly rows already persisted, which no flag added today could reach. The cost is that a reading
 * that is genuinely 20.0 is also called "20 or younger", which is true of it, so nothing is claimed
 * that is not known. Saying "<20" would need the unclamped value, and that is gone by the time
 * anything is stored.
 */
internal fun fitnessAgeBoundSymbol(value: Double): String = when {
    value <= FitnessAgeEngine.minAge -> "≤"
    value >= FitnessAgeEngine.maxAge -> "≥"
    else -> ""
}

/** The hero tile: a big Fitness Age number on the gold Charge world, the younger/older read-out, an
 *  optional VO₂max chip, the honest ± band caption, and a "How accurate is this?" toggle. */
@Composable
private fun FitnessAgeHero(
    fitnessAge: Double,
    chronoAge: Int,
    vo2max: Double?,
    vo2maxEstimator: Vo2MaxEstimator?,
    onHowAccurate: () -> Unit,
    checklistOpen: Boolean,
) {
    val shown = fitnessAge.roundToInt()
    val boundSymbol = fitnessAgeBoundSymbol(fitnessAge)
    // Delta vs the user's actual age: younger when the fitness age is below it. abs() drives the words.
    val deltaYears = (chronoAge - fitnessAge).roundToInt()
    val younger = fitnessAge < chronoAge
    // A bounded reading can only be stated as a direction, never as a distance (#2173). The true age
    // is somewhere at or beyond the bound, so "N years younger" would be a floor presented as a
    // measurement; "at least N" is the same number said truthfully. Below the floor with a chronological
    // age at or under it there is no safe distance to state at all, so the card states the bound alone.
    val absDelta = kotlin.math.abs(deltaYears)
    val deltaWord = when {
        boundSymbol == "≤" && deltaYears > 0 -> stringResource(
            if (deltaYears == 1) R.string.ja_ext_g04_fa_at_least_younger_one else R.string.ja_ext_g04_fa_at_least_younger_other,
            deltaYears,
        )
        boundSymbol == "≤" -> stringResource(R.string.ja_ext_g04_fa_min_or_younger, FitnessAgeEngine.minAge.roundToInt())
        boundSymbol == "≥" && deltaYears < 0 -> stringResource(
            if (absDelta == 1) R.string.ja_ext_g04_fa_at_least_older_one else R.string.ja_ext_g04_fa_at_least_older_other,
            absDelta,
        )
        boundSymbol == "≥" -> stringResource(R.string.ja_ext_g04_fa_max_or_older, FitnessAgeEngine.maxAge.roundToInt())
        deltaYears == 0 -> stringResource(R.string.ja_ext_g04_fa_about_your_age)
        younger -> stringResource(
            if (deltaYears == 1) R.string.ja_ext_g04_fa_younger_one else R.string.ja_ext_g04_fa_younger_other,
            deltaYears,
        )
        else -> stringResource(
            if (absDelta == 1) R.string.ja_ext_g04_fa_older_one else R.string.ja_ext_g04_fa_older_other,
            absDelta,
        )
    }
    // Vessel fill: a bounded, honest reading of the SAME younger/older signal the card already states,
    // mapped across the ±5 yr band the section advertises — "about your age" is half-full, younger fills
    // it up, older empties it, clamped to the band. Presentation only; the shown number is unchanged.
    val youthFraction = if (chronoAge > 0) {
        (0.5 + (chronoAge - fitnessAge) / 10.0).coerceIn(0.0, 1.0)
    } else 0.5

    // The "How accurate is this?" toggle presses inward on tap (the pilot liquidPress feel); the SAME
    // interactionSource drives its clickable + press.
    val howAccurateInteraction = remember { MutableInteractionSource() }

    // The frosted liquid hero-card wrapper floats the vessel + white count-up over the sky (the pilot).
    LiquidHeroCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Overline(stringResource(R.string.l10n_health_screen_fitness_age_12383b4a))
                    // The hero age rides a filling LiquidVessel on the gold Charge world, the age number
                    // rolled up over it (white, tabular) — the Today HeroScoreVessel idiom. The shown NUMBER
                    // is the same value (fitnessAge, rounded) as the bare headline this replaced.
                    HealthHeroVessel(
                        fraction = youthFraction,
                        value = shown.toDouble(),
                        tint = Palette.chargeColor,
                        diameter = 96.dp,
                        // The vessel already takes a formatter, so a bounded reading needs no change
                        // to the component: the count-up still runs, it just arrives at "≤20".
                        format = { "$boundSymbol${it.roundToInt()}" },
                    )
                    Text(
                        text = deltaWord,
                        style = NoopType.subhead,
                        color = if (deltaYears == 0) Palette.textSecondary
                        else if (younger) Palette.statusPositive else Palette.statusWarning,
                    )
                }
                if (vo2max != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        StatePill(
                            title = uiString(R.string.l10n_health_screen_vo_max_vo2max_roundtoint_c32a04b3, vo2max.roundToInt()),
                            tone = StrandTone.Accent,
                            showsDot = false,
                        )
                        Text(
                            text = uiString(vo2MaxAttributionLabelRes(vo2maxEstimator)),
                            style = NoopType.footnote,
                            color = Palette.textTertiary,
                        )
                    }
                }
            }

            // At a bound the age has stopped carrying information: every model output past the end of
            // the scale banks as the same number, so someone who is still improving sees nothing move
            // (#2184). The VO₂max in the row above is NOT clamped and is the same estimate this age is
            // derived from, so it keeps resolving where the age cannot. Pointing at it asserts nothing
            // the model cannot support, which an extended reporting floor could not manage: two more
            // years of range would still sit inside the ±5 band the line below already states.
            //
            // FULL WIDTH, beside that band line, rather than inside the weighted column with the vessel:
            // a 44-character sentence in half a hero's width wraps to three lines and crowds the number
            // it is explaining. Same trap as #2145, where the reading and its chip each got half a row
            // and neither fitted.
            if (boundSymbol.isNotEmpty() && vo2max != null) {
                Text(
                    text = uiString(R.string.l10n_health_screen_fitness_age_stops_here_vo_max_383d989a),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            }
            Text(
                text = uiString(R.string.l10n_health_screen_5_yr_a_fitness_comparison_not_418aa11d),
                style = NoopType.footnote,
                color = Palette.textTertiary,
            )

            // "How accurate is this?" affordance — toggles the readiness checklist below the hero.
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(Metrics.cornerSm))
                    .liquidPress(howAccurateInteraction)
                    .clickable(
                        interactionSource = howAccurateInteraction,
                        indication = null,
                        onClick = onHowAccurate,
                    )
                    .padding(vertical = Metrics.space4)
                    .semantics { contentDescription = uiString(R.string.l10n_health_screen_how_accurate_is_this_fitness_age_935c9a6d) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Metrics.space6),
            ) {
                Text(
                    uiString(R.string.l10n_health_screen_how_accurate_is_this_dae653a8),
                    style = NoopType.captionNumber,
                    color = Palette.accent,
                )
                Text(
                    if (checklistOpen) "▾" else "›",
                    style = NoopType.captionNumber,
                    color = Palette.accent,
                )
            }
        }
    }
}

/** The not-ready card's lead: a concrete countdown of nights-of-wear still needed (from the shared
 *  [FitnessAgeEngine.nightsUntilReady]), noting the profile basics only when actually missing. Copy is kept
 *  WORD-FOR-WORD identical to the iOS `fitnessReadyLead` (HealthView) so the two platforms match. */
@Composable
private fun fitnessReadyLead(rhrDays: Int, hasAge: Boolean, hasSex: Boolean): String {
    val remaining = FitnessAgeEngine.nightsUntilReady(rhrDays)
    val needsBasics = !hasAge || !hasSex
    return when {
        remaining == 0 && !needsBasics -> stringResource(R.string.ja_ext_g04_fa_lead_few_days)
        remaining == 0 && needsBasics -> stringResource(R.string.ja_ext_g04_fa_lead_add_basics)
        remaining == 1 && !needsBasics -> stringResource(R.string.ja_ext_g04_fa_lead_one_night)
        remaining == 1 && needsBasics -> stringResource(R.string.ja_ext_g04_fa_lead_one_night_basics)
        !needsBasics -> stringResource(R.string.ja_ext_g04_fa_lead_n_nights, remaining)
        else -> stringResource(R.string.ja_ext_g04_fa_lead_n_nights_basics, remaining)
    }
}

/** The readiness checklist card: each input as a ✓ / ⚠ / ○ glyph + its detail, grouped by role into
 *  "Drives your Fitness Age" and "Sharpens your VO₂max". When [headed] (no value yet) it leads with the
 *  [lead] countdown and floats the required-missing items to the top of their group. */
@Composable
private fun FitnessReadinessCard(
    readiness: FitnessAgeReadiness,
    headed: Boolean,
    lead: String = "",
    // When set (the headed/not-ready state), a small refresh affordance sits by the lead and forces an
    // immediate Fitness Age recompute; [refreshing] swaps it for a spinner while that runs.
    onRefresh: (() -> Unit)? = null,
    refreshing: Boolean = false,
    onOpenSettings: (() -> Unit)? = null,
) {
    val drivesAge = readiness.items
        .filter { it.role == FitnessReadinessRole.DRIVES_AGE }
        .sortedBy { if (headed) readinessSortKey(it) else 0 }
    val unlocksVo2 = readiness.items
        .filter { it.role == FitnessReadinessRole.UNLOCKS_VO2MAX }
        .sortedBy { if (headed) readinessSortKey(it) else 0 }

    NoopCard(tint = if (headed) Palette.chargeColor else null) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space16)) {
            if (headed) {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            lead.ifBlank { stringResource(R.string.ja_ext_g04_fa_lead_few_days) },
                            style = NoopType.headline,
                            color = Palette.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        // Force-recompute affordance: NOOP scores Fitness Age weekly, so this lets an
                        // impatient user apply it NOW from stored data (no strap needed). Spinner while it runs.
                        if (onRefresh != null) {
                            if (refreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = Palette.accent,
                                )
                            } else {
                                IconButton(onClick = onRefresh, modifier = Modifier.size(28.dp)) {
                                    Icon(
                                        Icons.Filled.Refresh,
                                        contentDescription = uiString(R.string.l10n_health_screen_refresh_fitness_age_now_85fc516f),
                                        tint = Palette.accent,
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        uiString(R.string.l10n_health_screen_it_compares_your_resting_heart_rate_e83e00f5),
                        style = NoopType.subhead,
                        color = Palette.textSecondary,
                    )
                }
            }

            ReadinessGroup(title = uiString(R.string.l10n_health_screen_drives_your_fitness_age_9d0d1219), items = drivesAge, onOpenSettings = onOpenSettings)
            ReadinessGroup(title = uiString(R.string.l10n_health_screen_sharpens_your_vo_max_c9d52991), items = unlocksVo2, onOpenSettings = onOpenSettings)

            Text(
                uiString(R.string.l10n_health_screen_weight_height_and_waist_add_a_fd2699f5),
                style = NoopType.footnote,
                color = Palette.textTertiary,
            )
        }
    }
}

/** Sort key for the headed (no-value-yet) state: required-missing first, then partial, then the rest. */
private fun readinessSortKey(item: FitnessReadinessItem): Int = when {
    item.required && item.status == FitnessReadinessStatus.MISSING -> 0
    item.status == FitnessReadinessStatus.MISSING -> 1
    item.status == FitnessReadinessStatus.PARTIAL -> 2
    else -> 3
}

@Composable
private fun ReadinessGroup(title: String, items: List<FitnessReadinessItem>, onOpenSettings: (() -> Unit)? = null) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        Overline(title)
        items.forEach { ReadinessRow(it, onOpenSettings) }
    }
}

@Composable
private fun ReadinessRow(item: FitnessReadinessItem, onOpenSettings: (() -> Unit)? = null) {
    // #2: a still-unsatisfied input that CAN be filled in Settings (age/sex/body metrics/waist) gets a
    // "Fix in Settings" tap; strap-driven inputs (resting-HR/activity coverage) don't. Mirrors iOS.
    val fixable = onOpenSettings != null && item.status != FitnessReadinessStatus.SATISFIED &&
        item.key in setOf("age", "sex", "bodyMetrics", "waist")
    val glyph = when (item.status) {
        FitnessReadinessStatus.SATISFIED -> "✓"
        FitnessReadinessStatus.PARTIAL -> "⚠"
        FitnessReadinessStatus.MISSING -> "○"
    }
    val glyphColor = when (item.status) {
        FitnessReadinessStatus.SATISFIED -> Palette.chargeColor
        FitnessReadinessStatus.PARTIAL -> Palette.statusWarning
        FitnessReadinessStatus.MISSING -> Palette.textTertiary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = uiString(R.string.l10n_health_screen_item_label_item_detail_5985e927, item.label, item.detail) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Metrics.space10),
    ) {
        Text(
            glyph,
            style = NoopType.captionNumber,
            color = glyphColor,
            modifier = Modifier.width(16.dp),
        )
        Text(
            item.label,
            style = NoopType.subhead,
            color = Palette.textPrimary,
            modifier = Modifier.weight(1f),
        )
        if (fixable) {
            Text(
                uiString(R.string.l10n_health_screen_fix_in_settings_d7472915),
                style = NoopType.footnote,
                color = Palette.accent,
                modifier = Modifier.clickable { onOpenSettings?.invoke() },
            )
        } else {
            Text(
                item.detail,
                style = NoopType.footnote,
                color = Palette.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun VitalSignsScreen(vm: AppViewModel, onVitalClick: (String) -> Unit = {}) {
    val days by vm.recentDays.collectAsStateWithLifecycle()
    val spo2CandidateByDay by vm.spo2CandidateByDay.collectAsStateWithLifecycle()
    val hrvOverCountByDay by vm.hrvOverCountByDay.collectAsStateWithLifecycle()   // #1118
    var selectedDayOffset by remember { mutableIntStateOf(0) }
    val selectedDay = remember(selectedDayOffset) { LocalDate.now().minusDays(selectedDayOffset.toLong()) }
    val selectedDayKey = remember(selectedDay) { selectedDay.toString() }
    val selectedMetric = remember(days, selectedDayKey) { days.lastOrNull { it.day == selectedDayKey } }
    val tempUnit = UnitPrefs.temperature(LocalContext.current)
    // Read the toggle here in the composable body, NOT inside remember{} — LocalContext.current is a
    // @Composable read and is illegal inside the calculation lambda; pass the resolved value in + key on it.
    val spo2CandidateDisplay = NoopPrefs.spo2CandidateDisplay(LocalContext.current)
    val skinTempPreferred = UnitPrefs.skinTempPreferred(LocalContext.current)   // #1846, same rule
    val activeLocale = LocalConfiguration.current.locales[0]
    val vitals = remember(selectedMetric, days, tempUnit, spo2CandidateByDay, spo2CandidateDisplay,
                          hrvOverCountByDay, skinTempPreferred, activeLocale) {
        selectedMetric?.let {
            vitalsFor(it, days, tempUnit, spo2CandidateByDay, spo2CandidateDisplay, hrvOverCountByDay,
                      skinTempPreferred)   // #1846
        }.orEmpty()
    }

    ScreenScaffold(
        title = uiString(R.string.l10n_health_screen_vital_signs_e7d9e1b1),
        subtitle = stringResource(R.string.ja_ext_g04_vitals_history_subtitle),
    ) {
        RecentDaySelectorBar(selectedOffset = selectedDayOffset, onSelect = { selectedDayOffset = it })
        if (selectedMetric == null || vitals.all { it.value == null }) {
            DataPendingNote(
                title = stringResource(missingVitalsTitleRes(selectedDayOffset)),
                body = stringResource(R.string.ja_ext_g04_vitals_missing_body),
            )
        } else {
            VitalsSection(
                title = uiString(R.string.l10n_health_screen_vital_signs_e7d9e1b1),
                overline = stringResource(selectedDayLabelRes(selectedDayOffset)),
                trailing = stringResource(R.string.l10n_health_screen_as_of_latest_first_726f20bb, selectedMetric.day),
                vitals = vitals,
                onVitalClick = onVitalClick,
                footer = false,
                captionMode = VitalCaptionMode.RANGE,
            )
        }
    }
}

// MARK: - Heart rate hero (live)

@Composable
private fun HeartRateSection(vm: AppViewModel, hrMax: Int) {
    // PERF (#scroll-jank): collect the BLE live state + smoothed bpm HERE, in the HR hero leaf, instead
    // of receiving them from the screen body. Both tick ~1Hz; reading them at body scope recomposed the
    // whole Health screen on every heartbeat. Scoping the collection to this section confines the ~1Hz
    // re-render to the HR hero alone — the rest of the screen no longer recomposes per beat. Mirrors the
    // shipped Today fix (HeartRateTrendCard scopes its own collection). Appearance + behaviour identical.
    val live by vm.live.collectAsStateWithLifecycle()
    val bpm by vm.bpm.collectAsStateWithLifecycle()
    val displayHr = displayHr(bpm, live)
    val hasLiveHr = displayHr != null
    val derived = hrIsDerived(live)
    val fraction = hrFraction(displayHr, hrMax)
    val zone = hrZone(fraction)
    // Accumulate the streamed HR over time so the hero chart actually moves (issue #18 — it used to
    // derive from sparse R-R and flat-line). Each sample now carries its arrival time so the hero can
    // render a real time x-axis (#198). Lives in UI state; resets when you leave the screen.
    // #941 (ryanbr): sample at a FIXED 1 Hz wall clock, not on value change. The smoothed bpm is a
    // StateFlow, which conflates duplicate emissions, so a steady stretch banked ZERO points; with a
    // real-time x-axis the next change was then joined to the last point across the whole quiet
    // interval, drawing a phantom ramp where HR was actually flat. A clock tick banks the latest
    // (already spike-filtered) value every second, so steady HR draws flat and the 180-sample cap
    // finally means a strict rolling ~3 minutes. rememberUpdatedState lets the loop read the CURRENT
    // value without restarting the effect.
    //
    // Lifecycle gate (data-honesty): the BLE foreground service keeps the process (and this composition)
    // alive while backgrounded, but the inputs bpm/live are collected with collectAsStateWithLifecycle,
    // which STOPS at ON_STOP - so an ungated loop would bank the frozen last value once a second with
    // real timestamps, fabricating a flat trace for the whole background stretch (and persisting it if
    // the strap dropped meanwhile). Running the tick inside repeatOnLifecycle(STARTED) suspends banking
    // exactly when the inputs freeze and resumes it when fresh state flows again, matching iOS (its timer
    // suspends when backgrounded). See LiveHrSamplingTest for the contract.
    val hrHistory = remember { mutableStateListOf<LiveHrSample>() }
    val latestDisplayHr by rememberUpdatedState(displayHr)
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                appendLiveHrSample(hrHistory, latestDisplayHr, System.currentTimeMillis())
                delay(1000)
            }
        }
    }
    val series = hrSeries(hrHistory, live, displayHr)
    val zoneColor = Palette.hrZoneColor(zone)

    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        SectionHeader(
            title = uiString(R.string.l10n_health_screen_heart_rate_dde6e8f7),
            overline = stringResource(R.string.nav_live),
            trailing = if (derived) stringResource(R.string.ja_ext_g04_health_from_rr) else null,
        )

        // The live HR hero is Apple-flat — a plain card tinted rose (heart-rate's metric accent) over a
        // SUBTLE time-of-day backdrop, NOT a scenic starfield/bloom. Mirrors HealthView.swift's reset:
        // "No scenic starfield / bloom: fill contrast carries the edge (Apple-flat)."
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Metrics.cardRadius))
                .timeOfDayBackground(),
        ) {
            NoopCard(padding = Metrics.space18, tint = Palette.metricRose) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Card header: title + subtitle on the left, live bpm read-out right.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(uiString(R.string.l10n_health_screen_heart_rate_dde6e8f7), style = NoopType.headline, color = Palette.textPrimary)
                        Text(
                            text = stringResource(
                                when {
                                    derived -> R.string.ja_ext_g04_health_hr_estimated_rr
                                    hasLiveHr -> R.string.ja_ext_g04_health_hr_streaming_live
                                    else -> R.string.ja_ext_g04_health_hr_awaiting_strap
                                },
                            ),
                            style = NoopType.footnote,
                            color = Palette.textSecondary,
                        )
                    }
                    Text(
                        text = if (displayHr != null) stringResource(R.string.l10n_today_screen_latest_bpm_e7bec767, displayHr) else "—",
                        style = NoopType.metricInline,
                        color = if (hasLiveHr) zoneColor else Palette.textTertiary,
                    )
                }

                // Hero chart: a tall HR line tinted to the current zone, with a status
                // pill floated top-trailing. Falls back to a big number when R-R is sparse.
                val chartA11y = if (displayHr != null) {
                    stringResource(R.string.ja_ext_g04_health_hr_chart_a11y, displayHr, zone)
                } else {
                    stringResource(R.string.ja_ext_g04_health_hr_chart_no_data_a11y)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Metrics.chartHeight)
                        .semantics {
                            contentDescription = chartA11y
                        },
                ) {
                    if (series.size > 1) {
                        LiveHrTimeChart(
                            samples = series,
                            color = zoneColor,
                            modifier = Modifier.fillMaxWidth().height(Metrics.chartHeight),
                        )
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth().height(Metrics.chartHeight),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            // The big fallback numeral ticks up to the live value (mirrors HealthView.swift's
                            // CountUpText); a crisp em-dash when there's no HR yet.
                            if (displayHr != null) {
                                CountUpText(
                                    value = displayHr.toDouble(),
                                    format = { it.roundToInt().toString() },
                                    style = NoopType.display(72f),
                                    color = zoneColor,
                                )
                            } else {
                                Text(
                                    text = "—",
                                    style = NoopType.display(72f),
                                    color = Palette.textTertiary,
                                )
                            }
                            Text(stringResource(R.string.today_unit_bpm), style = NoopType.subhead, color = Palette.textTertiary)
                        }
                    }

                    StatePill(
                        title = zoneLabel(hasLiveHr, zone, fraction),
                        tone = if (hasLiveHr) StrandTone.Accent else StrandTone.Neutral,
                        showsDot = hasLiveHr,
                        pulsing = hasLiveHr,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }

                // Footer read-out row: Zone · % Max · Max HR · State.
                HeartRateFooter(
                    zone = if (hasLiveHr) stringResource(R.string.l10n_live_workout_screen_z_z_d3991a28, zone) else "—",
                    percentMax = if (hasLiveHr) "${(fraction * 100).roundToInt()}%" else "—",
                    maxHr = "$hrMax",
                    state = stringResource(
                        if (hasLiveHr) R.string.ja_ext_g04_health_state_streaming
                        else R.string.ja_ext_g04_health_state_idle,
                    ),
                )
            }
            }
        }
    }
}

@Composable
private fun zoneLabel(hasLiveHr: Boolean, zone: Int, fraction: Double): String {
    if (!hasLiveHr) return stringResource(R.string.push_state_idle)
    return stringResource(R.string.ja_ext_g04_health_zone_pct, zone, (fraction * 100).roundToInt())
}

@Composable
private fun HeartRateFooter(zone: String, percentMax: String, maxHr: String, state: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(top = Metrics.space4)) {
        FooterStat(stringResource(R.string.ja_ext_g04_health_footer_zone), zone, Modifier.weight(1f))
        FooterStat(stringResource(R.string.ja_ext_g04_health_footer_pct_max), percentMax, Modifier.weight(1f))
        FooterStat(stringResource(R.string.l10n_live_screen_max_hr_6acd9e07), maxHr, Modifier.weight(1f))
        FooterStat(stringResource(R.string.ja_ext_g04_health_footer_state), state, Modifier.weight(1f))
    }
}

@Composable
private fun FooterStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Metrics.space2)) {
        Overline(label)
        Text(value, style = NoopType.captionNumber, color = Palette.textPrimary)
    }
}

// MARK: - Live HR time chart
//
// The live HR hero plotted over a real TIME x-axis (HH:mm:ss), so the trace visibly scrolls as new
// samples arrive (#198). Replaces the axis-less LineChart on this hero — a phone user has no hover,
// so the visible clock axis is the fix. A local Canvas chart (not the shared LineChart, which has no
// axis): x is time-proportional, y auto-fits with headroom, the zone colour drives line + soft fill.

private val liveHrAxisFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US).withZone(ZoneId.systemDefault())

@Composable
private fun LiveHrTimeChart(
    samples: List<LiveHrSample>,
    color: Color,
    modifier: Modifier,
) {
    Box(modifier = modifier.fillMaxWidth().clipToBounds()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (samples.size < 2 || size.width <= 0f || size.height <= 0f) {
                drawHrBaseline()
                return@Canvas
            }

            val strokePx = 2.5f
            val topPad = strokePx + 4f
            // Reserve a strip at the bottom for the time labels.
            val axisHeight = 26f
            val plotBottom = (size.height - axisHeight).coerceAtLeast(1f)
            val usableH = (plotBottom - topPad).coerceAtLeast(1f)

            val tMin = samples.first().timeMs
            val tMax = samples.last().timeMs
            val tSpan = (tMax - tMin).coerceAtLeast(1L)

            val values = samples.map { it.bpm }
            val vMin = values.min()
            val vMax = values.max()
            val vSpan = (vMax - vMin)
            // A little y-headroom so the trace never kisses the plot edges.
            val pad = if (vSpan > 0.0) vSpan * 0.12 else 5.0
            val lo = vMin - pad
            val hi = vMax + pad
            val span = (hi - lo).coerceAtLeast(0.0001)

            fun xFor(t: Long): Float = ((t - tMin).toFloat() / tSpan.toFloat()) * size.width
            fun yFor(v: Double): Float {
                val norm = ((v - lo) / span).toFloat()
                return topPad + (1f - norm) * usableH
            }

            val pts = samples.map { Offset(xFor(it.timeMs), yFor(it.bpm)) }

            // Soft gradient fill under the curve (down to the plot baseline, above the axis strip).
            val fillPath = Path().apply {
                moveTo(pts.first().x, plotBottom)
                lineTo(pts.first().x, pts.first().y)
                for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                lineTo(pts.last().x, plotBottom)
                close()
            }
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        color.copy(alpha = StrandAlpha.chartFillStrong),
                        color.copy(alpha = StrandAlpha.chartFillSoft),
                        Color.Transparent,
                    ),
                    startY = 0f,
                    endY = plotBottom,
                ),
            )

            // The line itself.
            val linePath = Path().apply {
                moveTo(pts.first().x, pts.first().y)
                for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
            }
            drawPath(
                path = linePath,
                color = color,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // Time x-axis: a faint baseline + evenly-spaced clock labels across the time span.
            drawLine(
                color = Palette.hairline.copy(alpha = 0.4f),
                start = Offset(0f, plotBottom),
                end = Offset(size.width, plotBottom),
                strokeWidth = 1f,
                cap = StrokeCap.Round,
            )
            val tickCount = 4
            drawContext.canvas.nativeCanvas.apply {
                val paint = android.graphics.Paint().apply {
                    isAntiAlias = true
                    textSize = 24f
                    this.color = Palette.textTertiary.toArgb()
                }
                val baselineY = size.height - 6f
                for (i in 0 until tickCount) {
                    val frac = i.toFloat() / (tickCount - 1)
                    val t = tMin + (tSpan * frac).toLong()
                    val label = liveHrAxisFormatter.format(Instant.ofEpochMilli(t))
                    val labelWidth = paint.measureText(label)
                    // Keep the first/last labels inside the plot bounds.
                    val rawX = frac * size.width
                    val x = rawX.coerceIn(0f, (size.width - labelWidth).coerceAtLeast(0f))
                    drawText(label, x, baselineY, paint)
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHrBaseline() {
    val y = size.height / 2f
    drawLine(
        color = Palette.hairline.copy(alpha = StrandAlpha.subtleLine),
        start = Offset(0f, y),
        end = Offset(size.width, y),
        strokeWidth = 1f,
        cap = StrokeCap.Round,
    )
}

// MARK: - Vitals grid (uniform StatTiles)

@Composable
private fun VitalsSection(
    title: String,
    overline: String,
    trailing: String? = null,
    vitals: List<Vital>,
    onVitalClick: (String) -> Unit,
    footer: Boolean = true,
    captionMode: VitalCaptionMode = VitalCaptionMode.AS_OF,
) {
    // Temperature display preference (D#103). Skin temp is stored in °C; the toggle re-labels it to °F.
    // Display-only — banding still runs on the stored °C value.
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        SectionHeader(title = title, overline = overline, trailing = trailing)

        // A uniform 2-column grid of fixed-height tiles. The macOS LazyVGrid is
        // adaptive(min: 168); on phones two columns is the faithful equivalent.
        vitals.chunked(2).forEach { rowVitals ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Metrics.gap),
            ) {
                rowVitals.forEach { v ->
                    // liquidPress on the tappable vital tile — the SAME interactionSource drives its
                    // clickable + the press so the whole tile settles inward on tap (the pilot feel).
                    // Keyed on the vital key so each tile keeps a stable source across recomposition.
                    // The detail route (onVitalClick) is unchanged.
                    val tileInteraction = remember(v.key) { MutableInteractionSource() }
                    val localizedAsOf = localizedAsOfLabel(v.readingDay)
                    val localizedState = localizedStateCaption(v)
                    val localizedA11y = vitalAccessibilityText(v, localizedAsOf, localizedState)
                    VitalTile(
                        modifier = Modifier
                            .weight(1f)
                            .liquidPress(tileInteraction)
                            .clickable(
                                interactionSource = tileInteraction,
                                indication = null,
                            ) { onVitalClick(v.key) }
                            .semantics { contentDescription = localizedA11y },
                        vital = v,
                        value = v.formattedValue ?: "—",
                        caption = when (captionMode) {
                            VitalCaptionMode.AS_OF -> localizedAsOf ?: localizedState
                            VitalCaptionMode.RANGE -> v.rangeCaption ?: localizedState
                        },
                        accent = v.accent,
                    )
                }
                // Pad an odd final row so the tile keeps half-width, matching the grid.
                if (rowVitals.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        if (footer) {
            Text(
                text = uiString(R.string.l10n_health_screen_spo_respiratory_rate_and_skin_temperature_0ae0ad8f),
                style = NoopType.footnote,
                color = Palette.textTertiary,
            )
        }
    }
}

// MARK: - Vital model

@Composable
private fun localizedAsOfLabel(day: String?): String? {
    if (day.isNullOrBlank()) return null
    val date = runCatching { LocalDate.parse(day) }.getOrNull()
        ?: return stringResource(R.string.l10n_health_screen_as_of_latest_first_726f20bb, day)
    val today = LocalDate.now()
    return when (date) {
        today -> stringResource(R.string.ja_ext_g04_as_of_today)
        today.minusDays(1) -> stringResource(R.string.ja_ext_g04_as_of_yesterday)
        else -> {
            val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
            val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd")
            val formatted = date.format(DateTimeFormatter.ofPattern(pattern, locale))
            stringResource(R.string.l10n_health_screen_as_of_latest_first_726f20bb, formatted)
        }
    }
}

@Composable
private fun localizedStateCaption(vital: Vital): String {
    val base = vital.baseCaptionRes?.let { stringResource(it) } ?: vital.missingCaption
    val withCaveat = if (vital.caveat != null && vital.banding.band != VitalBands.Band.NO_DATA) {
        stringResource(R.string.today_source_count_joiner, base, vital.caveat)
    } else {
        base
    }
    return if (vital.secondary != null && vital.banding.band != VitalBands.Band.NO_DATA) {
        stringResource(R.string.today_source_count_joiner, vital.secondary, withCaveat)
    } else {
        withCaveat
    }
}

@Composable
private fun vitalAccessibilityText(vital: Vital, asOf: String?, stateCaption: String): String {
    val fv = vital.formattedValue
    return if (fv != null) {
        val head = stringResource(R.string.l10n_health_screen_item_label_item_detail_5985e927, vital.label, fv)
        listOfNotNull(head, asOf, stateCaption).joinToString(", ")
    } else {
        stringResource(R.string.ja_ext_g04_vital_no_data_a11y, vital.label)
    }
}

@Composable
private fun VitalTile(
    vital: Vital,
    modifier: Modifier = Modifier,
    value: String = vital.formattedValue ?: "—",
    caption: String = localizedStateCaption(vital),
    accent: Color = vital.accent,
) {
    // The tile borrows its accent as a faint card wash, so each vital reads as part of its colour
    // world while staying legible on the deep blue-black — matching Today's StatTile.
    NoopCard(modifier = modifier.height(Metrics.tileHeight), padding = Metrics.space14, tint = accent) {
        Column {
            Overline(vital.label)
            Spacer(Modifier.weight(1f))
            Text(
                text = value,
                style = NoopType.tileValueLarge,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // A metric-tinted sparkline trail with a glowing "now" end-cap, mirroring Today's tiles.
            // Hidden below two points so a sparse vital shows the caption with no flat trail.
            if (vital.sparkline.size > 1) {
                TileSparkline(
                    values = vital.sparkline,
                    color = vital.metricColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(20.dp)
                        .padding(top = Metrics.space4),
                )
            }
            Text(
                text = caption,
                style = NoopType.footnote,
                color = Palette.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = Metrics.space2),
            )
        }
    }
}

/**
 * A compact metric-tinted sparkline for a tile trail: a soft gradient fill under a coloured line,
 * capped with a glowing end-cap (a halo + white core) at the latest point so it reads as "now".
 * Built locally with Canvas + Palette colours (there is no shared tile-spark composable), mirroring
 * the Bevel chart end-cap used on the macOS sparkline and the Today HR chart. Decorative — the tile
 * already carries a combined contentDescription, so the spark is not separately announced.
 */
@Composable
private fun TileSparkline(values: List<Double>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.clipToBounds()) {
        if (values.size < 2 || size.width <= 0f || size.height <= 0f) return@Canvas
        val strokePx = 2f
        val pad = strokePx + 2f
        val usableH = (size.height - pad * 2).coerceAtLeast(1f)
        val lo = values.min()
        val hi = values.max()
        val span = (hi - lo).takeIf { it > 0.0 } ?: 1.0
        val n = values.size
        fun xFor(i: Int): Float = if (n > 1) size.width * i / (n - 1) else 0f
        fun yFor(v: Double): Float {
            val norm = ((v - lo) / span).toFloat().coerceIn(0f, 1f)
            return pad + (1f - norm) * usableH
        }
        val pts = values.mapIndexed { i, v -> Offset(xFor(i), yFor(v)) }

        // Soft gradient fill under the curve.
        val fillPath = Path().apply {
            moveTo(pts.first().x, size.height)
            lineTo(pts.first().x, pts.first().y)
            for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
            lineTo(pts.last().x, size.height)
            close()
        }
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    color.copy(alpha = StrandAlpha.chartFillSoft),
                    Color.Transparent,
                ),
                startY = 0f,
                endY = size.height,
            ),
        )

        // The line, tinted lighter → full at the leading edge so it reads as building toward "now".
        val linePath = Path().apply {
            moveTo(pts.first().x, pts.first().y)
            for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
        }
        drawPath(
            path = linePath,
            brush = Brush.horizontalGradient(
                colors = listOf(color.copy(alpha = 0.5f), color),
                startX = 0f,
                endX = size.width,
            ),
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Glowing "now" end-cap at the latest point: a soft halo + white core.
        val end = pts.last()
        drawCircle(color = color.copy(alpha = 0.30f), radius = 6f, center = end)
        drawCircle(color = color.copy(alpha = 0.65f), radius = 3.5f, center = end)
        drawCircle(color = Palette.tipCore, radius = 1.6f, center = end)
    }
}

internal data class VitalDetailModel(
    val key: String,
    val title: String,
    val unit: String,
    val color: Color,
    val readings: List<VitalReading>,
    val format: (Double) -> String,
    /** #1847: why the screen is not showing what Settings asked for. Null when it is. */
    val fallbackNote: String? = null,
) {
    /** (day, value) projection the trend chart + range helpers consume — SAME order as [readings], so the
     *  chart, the header count, and the table can never drift apart. */
    val points: List<Pair<String, Double>> get() = readings.map { it.day to it.value }
}

/** Metric-detail keys that are NOT plain DailyMetric columns but series the engines/importers persist
 *  (Fitness Age + Vitality under the computed strap, Steps estimate, Apple active energy). Each Today
 *  dashboard card taps through to ITS OWN focused trend here (2026-07-03), so these load their
 *  series from the repo on demand rather than off the cached `days` columns. Mirrors iOS metricDetail. */
// #1391/#1404: vo2max_est is a COMPUTED weekly series under the "-noop" spine, like fitness_age/vitality —
// so its detail must route to buildSeriesVitalDetail (which reads metricSeriesComputedUnion), NOT the
// DailyMetric-backed buildVitalDetail. #1404 added the vo2max_est CASE to the series builder but omitted it
// here, so isSeriesBacked was false and the tap-through fell to the DailyMetric builder → empty trend.
private val SERIES_BACKED_VITAL_KEYS = setOf("fitness_age", "vitality", "steps_est", "active_kcal", "rest", "vo2max_est")

/**
 * #1617: which empty-state copy a vital with fewer than two readings should show.
 *
 * The default ("not enough history yet") is honest for any vital NOOP can actually chart from this
 * strap - keep wearing it and readings accumulate. Note the test is chartable, NOT measured: a WHOOP
 * 4.0 measures blood oxygen and still cannot fill that card. For Blood Oxygen the default can be a
 * countdown that never completes:
 *
 *  - **WHOOP 4.0.** What is missing is a second CHANNEL, not a conversion. `HIST_V24` declares
 *    `spo2RedOff = 68` / `spo2IrOff = 70` and both fields carry plausible varying values, which is why
 *    this originally read as "the maths is simply unimplemented". Three captures from two contributors
 *    on two platforms say otherwise - two of them overnight (11.2 h and 7.9 h, worn and asleep) and one
 *    spanning a full 22 h day and night: `ir` is `red` plus a constant. Across 1172 consecutive
 *    sample transitions in one 22-hour capture, both moved by the IDENTICAL amount 1171 times - the only
 *    exception being the single moment the offset itself stepped (110 -> 132) - and within each segment
 *    `corr(red, ir)` is exactly +1.000. The offset also differs between captures (100 / 110 / 132), so
 *    `k` is a property of the DATA rather than a constant our decode introduced.
 *
 *    What that does not settle - and does not need to - is WHY the two track. A second emitter locked to
 *    the first, or a strap-derived value at offset 70 computed from the one at 68, fit the evidence
 *    equally well, and nothing here can separate them. It does not matter: either way offset 70 carries
 *    no information offset 68 lacks, which is the only question a percentage depends on. Resist the urge
 *    to resolve it before concluding, since the conclusion does not turn on it.
 *
 *    Ratio-of-ratios needs two INDEPENDENT wavelengths. When `ir = red + k` the ratio is a deterministic
 *    function of `red` alone and carries no oxygenation information, so anything computed from it would
 *    restate the red channel while looking like a percentage - the exact failure #194 was withdrawn for.
 *    A scan of every u16 offset in the 104-byte record found no independent channel either: the best
 *    candidate by variety correlates +0.975 and +0.874 with `ir` (one figure per offset segment), and
 *    the genuinely uncorrelated fields
 *    have 0-65331 ranges (counters or CRC material, not optical magnitudes).
 *
 *    So waiting cannot help and importing can - and the reason is the banked record, NOT an absent
 *    sensor and NOT missing arithmetic. The strap-computed `@82` percentage that does exist is gated to
 *    `hist_version == 18`, a 5/MG layout. This bounds the record type examined, not the hardware: a live
 *    stream or another record type remains untested (#1617).
 *  - **5/MG with the estimate off.** The candidate exists but ships default-off and unverified, so the
 *    screen stays empty until the user turns it on. Naming the switch beats implying more nights.
 *  - **5/MG with it on.** Genuinely just needs nights, so the default copy is right.
 *
 * [family] must come from the REGISTRY (`DeviceFamily.forRegistryDevice`), never a live-connection
 * flag: such a flag reads false for a 4.0, for an Oura ring and for nothing-connected alike, and an
 * Oura DOES produce SpO2 (`nightlySpo2CeilingMean`'s 0x6F ceiling@100). Telling that user their
 * WHOOP 4.0 lacks the sensor would be worse than the countdown this replaces. A null family - a
 * positively non-WHOOP brand, or a row not yet loaded - therefore falls through to the neutral copy
 * rather than claiming a generation that has not been established (#1086/#171).
 *
 * Pure and Compose-free so the decision is unit-tested without a device or a strap. Android-only:
 * iOS's metric detail already points at import rather than promising accumulation.
 */
internal data class VitalEmptyState(@StringRes val titleRes: Int, @StringRes val bodyRes: Int)

internal fun spo2EmptyState(
    key: String,
    family: com.noop.protocol.DeviceFamily?,
    candidateDisplayOn: Boolean,
): VitalEmptyState {
    val default = VitalEmptyState(
        R.string.l10n_health_screen_not_enough_history_yet_0e2f93b6,
        R.string.l10n_health_screen_this_vital_needs_at_least_two_0e41b8b0,
    )
    if (key != "spo2") return default
    return when {
        family == com.noop.protocol.DeviceFamily.WHOOP4 -> VitalEmptyState(
            R.string.l10n_health_screen_no_blood_oxygen_percentage_from_a_1d3d383e,
            R.string.l10n_health_screen_your_strap_banks_the_raw_optical_b52a0f80,
        )
        family == com.noop.protocol.DeviceFamily.WHOOP5 && !candidateDisplayOn -> VitalEmptyState(
            R.string.l10n_health_screen_the_blood_oxygen_estimate_is_turned_4c403ab2,
            R.string.l10n_health_screen_your_strap_reports_a_blood_oxygen_349fe34a,
        )
        else -> default
    }
}

@Composable
fun VitalDetailScreen(vm: AppViewModel, key: String) {
    val days by vm.recentDays.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val tempUnit = UnitPrefs.temperature(context)
    // The Effort detail renders per the user's Effort display scale (0-100 vs 0-21), like the Today tile.
    val effortScale = UnitPrefs.effortScale(context)
    // #103/queue-11a follow-up: same reactive source the Key Metrics tile already collects (empty when
    // the toggle is OFF, since the engine writes nothing) — reused here so this screen's spo2 candidate
    // fallback (in buildVitalDetail) stays in sync with the tile it drills in from.
    //
    // The FLOW is swapped per metric, not the collect call. Only the Blood Oxygen detail reads this map,
    // but this composable serves every vital, and subscribing the real flow runs a database union
    // (`metricSeriesComputedUnion`) that Resting HR / HRV / Skin Temp would pay for and discard —
    // `WhileSubscribed(5_000)` means arriving more than five seconds after the tile unsubscribed re-runs
    // it, which is the normal Today → Health → tap path. Gating the CALL instead (`key == "spo2" && …`)
    // would put a composable in a conditionally-evaluated position and corrupt the slot table when the
    // key changes; swapping the flow keeps exactly one unconditional call site. It also keeps the
    // `remember` below stable for every other vital, since the map is then a constant.
    val candidateFlow: StateFlow<Map<String, Double>> = remember(key) {
        if (key == "spo2") vm.spo2CandidateByDay else MutableStateFlow(emptyMap())
    }
    val spo2CandidateByDay by candidateFlow.collectAsStateWithLifecycle()
    // Profile drives the Fitness Age readiness/countdown shown when that vital has no value yet.
    val profile = remember { ProfileStore.from(context.applicationContext) }
    val isSeriesBacked = key in SERIES_BACKED_VITAL_KEYS
    val isStepsDetail = key == "steps_est"
    // #1617: the ACTIVE strap's family, resolved brand-aware from the registry rather than from a live
    // flag. Null until the row loads, and null for a non-WHOOP device; both fall through to the neutral
    // empty-state copy, so this never claims a generation it has not established.
    //
    // Collected from activeStrapIdFlow, NOT the `activeStrapId` getter: that getter is documented as
    // source-compatibility for existing call sites, and reading it here would not re-key this on a strap
    // switch, so the copy could keep describing the previous device.
    //
    // The registry read is skipped for every other vital. Only the Blood Oxygen empty state consults the
    // family, and a DB round-trip that Resting HR / HRV / Skin Temp pay for and discard is the same waste
    // the candidateFlow above is shaped to avoid. The produceState CALL stays unconditional - gating the
    // call would put a composable in a conditionally-evaluated position and corrupt the slot table when
    // the key changes - so only the work inside it is conditional.
    val activeStrapId by vm.activeStrapIdFlow.collectAsStateWithLifecycle()
    val strapFamily by produceState<com.noop.protocol.DeviceFamily?>(null, activeStrapId, key) {
        value = if (key != "spo2" || activeStrapId == null) {
            null
        } else {
            val row = runCatching { vm.pairedDevices() }.getOrDefault(emptyList())
                .firstOrNull { it.id == activeStrapId }
            com.noop.protocol.DeviceFamily.forRegistryDevice(row?.model, row?.brand)
        }
    }

    // Series-backed metrics are loaded async from metricSeries; the plain daily vitals build synchronously
    // off the cached `days`. `seriesLoaded` guards the empty-state so a still-loading trend doesn't flash
    // "not enough history" before its rows arrive.
    var seriesDetail by remember(key) { mutableStateOf<VitalDetailModel?>(null) }
    var seriesLoaded by remember(key) { mutableStateOf(false) }
    // Manual-refresh plumbing for the Fitness Age not-ready state (readiness branch below): the refresh
    // button recomputes then bumps this tick, re-running the series read so a fresh value shows at once.
    var refreshTick by remember { mutableStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    val activeLocale = LocalConfiguration.current.locales[0]
    if (isSeriesBacked) {
        LaunchedEffect(key, refreshTick, activeLocale) {
            seriesDetail = buildSeriesVitalDetail(vm, key)
            seriesLoaded = true
        }
    }
    // #1846: read the preference OUTSIDE remember (a Composable call is not allowed in its calculation)
    // and make it a KEY, so flipping the setting rebuilds the model instead of serving a cached one.
    val skinTempPreferred = UnitPrefs.skinTempPreferred(LocalContext.current)
    val detail = if (isSeriesBacked) seriesDetail
    else remember(days, key, tempUnit, effortScale, spo2CandidateByDay, skinTempPreferred, activeLocale) {
        buildVitalDetail(days, key, tempUnit, effortScale, spo2CandidateByDay, skinTempPreferred)
    }
    var range by remember { mutableStateOf(VitalDetailRange.MONTH) }

    // The subtitle tracks how much history the metric has, so we never promise a "historical trend" the
    // view isn't showing: Fitness Age with no reading yet -> what it still needs; ANY metric with a single
    // reading -> that reading (trend to follow); two+ -> the trend. Pre-load falls through to trend.
    val loadedPoints = if (seriesLoaded) (detail?.points?.size ?: 0) else -1
    // #430 parity: the detail carries the SAME backdrop as the screen that pushed it — the day-cycle sky
    // when the setting is on (full-viewport when "Sky behind cards" is also on, so the transparent cards
    // reveal it the whole way down; the top band otherwise), the plain canvas when off. Same gates the
    // Today screen uses.
    val showDayCycleBackground = remember { NoopPrefs.showDayCycleBackground(context) }
    val skyBehindCards = remember { NoopPrefs.skyBehindCards(context) }
    ScreenScaffold(
        title = detail?.title ?: stringResource(if (isStepsDetail) R.string.l10n_health_screen_steps_cdde4f20 else R.string.nav_vital_signs),
        subtitle = stringResource(
            when {
                isStepsDetail -> R.string.steps_history
                key == "fitness_age" && loadedPoints == 0 -> R.string.ja_ext_g04_detail_fa_needs
                loadedPoints == 1 -> R.string.ja_ext_g04_detail_single_reading_subtitle
                else -> R.string.ja_ext_g04_detail_trend_subtitle
            },
        ),
        topBackground = screenBackdropSlot(showDayCycleBackground, skyBehindCards),
        // Sky-behind-cards needs the full-viewport container too — the band container's status-bar
        // offset left the lower cards on plain canvas (tester report).
        fullBleedBackground = screenBackdropFullBleed(showDayCycleBackground, skyBehindCards),
    ) {
        if (isSeriesBacked && !seriesLoaded) {
            DataPendingNote(
                title = stringResource(if (isStepsDetail) R.string.steps_loading_title else R.string.l10n_health_screen_loading_33ce4174),
                body = stringResource(if (isStepsDetail) R.string.steps_loading else R.string.ja_ext_g04_detail_fetching_history),
            )
            return@ScreenScaffold
        }
        if (detail == null || detail.points.isEmpty()) {
            if (isStepsDetail) {
                DataPendingNote(title = uiString(R.string.steps_empty_title), body = uiString(R.string.steps_empty_body))
                return@ScreenScaffold
            }
            // Fitness Age with NO value yet (zero points): show the readiness checklist + the "N more
            // nights of wear" countdown — what it actually needs — instead of the generic "needs two
            // readings to chart" note, which describes the trend line and left the Today card's tap-through
            // a dead end. (A single reading is handled below, generically, for every metric.)
            if (key == "fitness_age" && (detail?.points?.isEmpty() != false)) {
                val (rhrDays, readiness) = rememberFitnessReadiness(days, profile)
                FitnessReadinessCard(
                    readiness = readiness, headed = true,
                    lead = fitnessReadyLead(rhrDays, profile.age > 0, profile.sex.isNotBlank()),
                    refreshing = refreshing,
                    onRefresh = {
                        refreshing = true
                        vm.refreshFitnessAgeNow { wrote ->
                            refreshing = false
                            refreshTick++
                            Toast.makeText(
                                context,
                                context.getString(
                                    if (wrote) R.string.ja_ext_g04_health_fitness_age_updated
                                    else R.string.ja_ext_g04_health_fitness_age_not_enough_wear,
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                )
                return@ScreenScaffold
            }
            // ANY metric with exactly ONE reading: the Today card already shows this value, so the generic
            // "Not enough history yet" note read as a contradiction on tap-through — only the TREND CHART
            // needs a second point. Show the value + when the chart fills in, never a no-data dead end.
            // Matches iOS, which renders the value hero at a single point. First hit on Fitness Age, then
            // Vitality — both weekly-ish computed scores that sit at one reading for a while.
            if (!isStepsDetail && detail != null && detail.points.size == 1) {
                val one = detail.points.last()   // size 1: the single reading (last == the latest)
                NoopCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Overline(stringResource(R.string.explore_latest))
                        Text(
                            text = uiString(R.string.l10n_health_screen_detail_format_one_second_detail_unit_6fde90d3, detail.format(one.second), detail.unit).trim(),
                            style = NoopType.chartValueLarge,
                            color = detail.color,
                        )
                        Text(
                            text = uiString(R.string.l10n_health_screen_as_of_one_first_2b409612, one.first),
                            style = NoopType.footnote,
                            color = Palette.textTertiary,
                        )
                        Text(
                            text = uiString(R.string.l10n_health_screen_one_reading_so_far_your_trend_eaad57f2),
                            style = NoopType.subhead,
                            color = Palette.textSecondary,
                        )
                    }
                }
                return@ScreenScaffold
            }
            // #1617: "Not enough history yet" is a countdown, and on a WHOOP 4.0 Blood Oxygen is a
            // countdown that never completes. See spo2EmptyState for why. Copy only; nothing about what
            // is stored or scored moves.
            val emptyState = spo2EmptyState(
                key = key,
                family = strapFamily,
                candidateDisplayOn = NoopPrefs.spo2CandidateDisplay(context),
            )
            DataPendingNote(
                title = uiString(emptyState.titleRes),
                body = uiString(emptyState.bodyRes),
            )
            return@ScreenScaffold
        }

        // #943 (ryanbr): gate the range chips by available history so short history can't draw six
        // byte-identical charts. A locked selection (e.g. the MONTH default during the first week)
        // coerces DOWN to the largest unlocked range so a calibrating user always has a live chart.
        val unlockedRanges = remember(detail) { unlockedVitalRanges(vitalHistorySpanDays(detail.points)) }
        val effectiveRange = coercedVitalRange(range, unlockedRanges)
        // The trend chart, the "N readings" header, AND the readings table all derive from this ONE
        // windowed list, so the count and the rows can never disagree (task #8). filteredPoints is just
        // its (day, value) projection for the existing chart/stat code.
        val filteredReadings = remember(detail, effectiveRange, isStepsDetail) {
            if (isStepsDetail) filterStepReadings(detail.readings, effectiveRange)
            else filterVitalReadings(detail.readings, effectiveRange)
        }
        val stepsSeries = remember(detail, effectiveRange, isStepsDetail) {
            if (isStepsDetail) projectStepsDetail(detail.readings, effectiveRange) else null
        }
        val filteredPoints = stepsSeries?.points ?: filteredReadings.map { it.day to it.value }
        if (filteredPoints.isEmpty() || (!isStepsDetail && filteredPoints.size < 2)) {
            DataPendingNote(
                title = stringResource(R.string.l10n_health_screen_not_enough_history_in_this_range_2da72f80),
                body = stringResource(if (isStepsDetail) R.string.steps_empty_range else R.string.ja_ext_g04_detail_try_longer_range),
            )
            return@ScreenScaffold
        }

        val values = filteredPoints.map { it.second }
        // #1600: remembered, unlike the plain projections above it. `shortDayLabel` parses a LocalDate and
        // runs a DateTimeFormatter PER POINT, so leaving it inline would re-parse every day in the window
        // on every recomposition — and the recompositions that matter are the ones a finger dragging
        // across this chart produces. Keyed on `filteredPoints`, whose structural equality holds it stable
        // across recompositions that do not change the window.
        val dayLabels = remember(filteredPoints) { filteredPoints.map { shortDayLabel(it.first) } }
        val latest = filteredPoints.last()
        val latestLabel = stepsSeries?.selectionLabels?.lastOrNull() ?: latest.first
        val min = values.minOrNull()
        val max = values.maxOrNull()
        val avg = values.average()

        if (!isStepsDetail) SectionHeader(
            detail.title,
            overline = stringResource(R.string.nav_vital_signs),
            trailing = stepsSeries?.let {
                stringResource(R.string.ja_ext_g04_detail_n_bars, it.buckets.size)
            } ?: stringResource(
                if (filteredReadings.size == 1) R.string.ja_ext_g04_detail_readings_one
                else R.string.ja_ext_g04_detail_readings_other,
                filteredReadings.size,
            ),
        )
        NoopCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Overline(uiString(R.string.steps_latest))
                        Text(
                            text = uiString(R.string.l10n_health_screen_detail_format_latest_second_detail_unit_9664278b, detail.format(latest.second), detail.unit).trim(),
                            style = NoopType.chartValueLarge,
                            color = detail.color,
                        )
                        Text(
                            text = uiString(if (isStepsDetail) R.string.steps_as_of else R.string.l10n_health_screen_as_of_latest_first_726f20bb, latestLabel),
                            style = NoopType.footnote,
                            color = Palette.textTertiary,
                        )
                        detail.fallbackNote?.let { note ->
                            Text(
                                text = note,
                                style = NoopType.footnote,
                                color = Palette.textTertiary,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }
                val stepsRangeLabels = remember(activeLocale) { context.resources.getStringArray(R.array.steps_ranges) }
                val vitalRangeLabels = VitalDetailRange.entries.associateWith { stringResource(it.labelRes) }
                SegmentedPillControl(
                    items = VitalDetailRange.entries,
                    selection = effectiveRange,
                    label = { if (isStepsDetail) stepsRangeLabels[it.ordinal] else vitalRangeLabels.getValue(it) },
                    onSelect = { range = it },
                    adaptsToAvailableWidth = true,
                    enabled = { it in unlockedRanges },
                )
                if (unlockedRanges.size < VitalDetailRange.entries.size) {
                    Text(
                        uiString(if (isStepsDetail) R.string.steps_ranges_hint else R.string.l10n_health_screen_longer_ranges_unlock_as_more_history_d7da5fee),
                        style = NoopType.footnote,
                        color = Palette.textTertiary,
                    )
                }
                // BARS or a line is the user's chart-style setting, and nothing else. #2008's follow-up
                // decided it per METRIC here, forcing bars for the daily scores because a line asserts a
                // continuity a daily score never travelled. That reasoning holds and the slot layout below
                // is unchanged, but this screen had never read the setting, so a chosen LINE drew bars and
                // a chosen BAR drew lines for every other metric. Trends applies the same preference to
                // every metric, so a detail chart reached from a Today ring now agrees with the trend chart
                // for that metric instead of contradicting it. See `vitalChartIsBars`.
                //
                // Read on recompose exactly as Trends reads it: SharedPreferences is not reactive, and
                // reaching Settings means leaving this screen, so returning re-reads it. `chartStyle` is a
                // remember key so flipping the setting rebuilds or drops the slots rather than serving the
                // previous shape.
                //
                // One slot per DAY positions bars by date and turns a missing day into an empty slot.
                // Remembered like `dayLabels` beside it: densifying rebuilds a slot per day and formats a
                // label for each, and on the ALL range that is hundreds of both. The slot count follows the
                // RANGE rather than the metric, so a sparse series costs no more than a daily one.
                val chartStyle = UnitPrefs.trendChartStyle(LocalContext.current)
                // Folded over the FULL history, not the visible window: the reference is the reader's
                // normal, which does not change because they narrowed the range to a week. Null for every
                // metric but HRV and resting HR, and null until the baseline is trusted.
                val baseline = remember(detail.readings, key) { vitalBaseline(key, detail.readings) }
                val bars = remember(filteredReadings, stepsSeries, key, chartStyle) {
                    when {
                        stepsSeries != null -> stepsSeries.points
                        vitalChartIsBars(key, chartStyle) -> densifyByDay(filteredReadings)
                        else -> null
                    }
                }
                val barValues = remember(bars) { bars?.map { it.second } }
                val barLabels = remember(bars, stepsSeries) {
                    stepsSeries?.selectionLabels ?: bars?.map { shortDayLabel(it.first) }
                }
                if (barValues != null && barLabels != null) {
                    val chart: @Composable () -> Unit = {
                        BarChart(
                            baselineValue = baseline,
                            values = barValues,
                            modifier = Modifier.height(if (isStepsDetail) 300.dp else Metrics.chartHeight),
                            color = detail.color,
                            selectionEnabled = true,
                            selectionLabels = barLabels,
                            axisStep = if (isStepsDetail) 5000.0 else null,
                            showValueLabels = isStepsDetail && (effectiveRange == VitalDetailRange.WEEK || effectiveRange == VitalDetailRange.TWO_WEEK),
                            largeSelectionReadout = isStepsDetail,
                            formatValue = { value ->
                                stepsSeries?.let {
                                    if (it.granularity == com.noop.analytics.StepsDetailGranularity.DAILY) stepsBucketValueLabel(value, it.granularity)
                                    else uiString(R.string.steps_chart_mean, java.text.NumberFormat.getIntegerInstance().format(value))
                                }
                                    ?: "${detail.format(value)} ${detail.unit}".trim()
                            },
                        )
                    }
                    if (stepsSeries != null) {
                        Box(
                            modifier = Modifier.clearAndSetSemantics {
                                contentDescription = stepsSeries.accessibilitySummary
                            },
                        ) { chart() }
                    } else {
                        chart()
                    }
                } else {
                LineChart(
                    values = values,
                    modifier = Modifier.height(Metrics.chartHeight),
                    color = detail.color,
                    fill = true,
                    selectionEnabled = true, // the Vital Signs detail chart is meant to be tappable
                    // #1600: name the DAY on the scrub readout. `lineChartSelectionLabel` prints
                    // "label · value" when given one and the bare value otherwise, so a chart that opts
                    // into selection without labels answers "96" — a number with nothing to say which day
                    // it belongs to, against a Trends chart that reads "16 Jul · 92" beside it.
                    //
                    // Derived from `filteredPoints`, the same (day, value) list `values` comes from, so the
                    // two are equal in length by construction rather than by luck — `LineChart` drops
                    // mismatched labels SILENTLY, which is a failure that looks exactly like doing nothing.
                    selectionLabels = dayLabels,
                    // Position by DATE, not by reading index: a four-day gap now occupies four days of
                    // width, which is what makes the break across it read as "nothing measured here"
                    // rather than as a chopped line. Days that do not parse fall back to index spacing.
                    timestamps = dayEpochSeconds(filteredReadings),
                    // #1662: the metric's OWN formatter AND unit — byte-for-byte what the Min/Avg/Max
                    // row below renders. Without it the scrub read-out falls back to LineChart's
                    // default, which prints a decimal for any non-integer, so a rounded metric answered
                    // "72.4" on tap with "72 ms" written directly underneath.
                    formatValue = { "${detail.format(it)} ${detail.unit}".trim() },
                    // VO2max breaks on an estimator change; every other metric breaks on a missing day,
                    // so the line stops asserting a value for days that were never measured.
                    // Only VO2max breaks, on an estimator change. Breaking on a missing DAY was tried and
                    // removed: with points positioned by date a gap already shows as a longer run between
                    // two readings, and breaking as well fragmented the line into pieces with the odd
                    // orphan dot, which reads as a rendering fault rather than as missing data.
                    segmentIds = if (key == "vo2max_est") vo2MaxTrendSegmentIds(filteredReadings) else null,
                    // Anchor the metrics whose natural range IS their interesting range, so a calm one
                    // stops being drawn as violently as a wild one.
                    yDomain = vitalChartYDomain(key),
                    baselineValue = baseline,
                    // A daily trend has few enough readings for a marker each, and they are what say where
                    // the measurements actually are once gaps stretch the line between them.
                    showsPoints = true,
                )
                }
                // #1662: the VO2max line is SPLIT on purpose wherever the estimator changes, so two
                // non-adjacent Nes runs are never joined across an incompatible Uth stretch. Nothing said
                // so, and a silent gap in a trend is indistinguishable from a rendering fault - it was
                // reported as "something weird with a broken line". Shown only when a break actually
                // exists, so it explains the chart in front of the reader rather than describing a
                // behaviour they cannot see.
                if (key == "vo2max_est" && vo2MaxTrendHasBreak(filteredReadings)) {
                    Text(
                        text = uiString(R.string.vo2max_method_change_caption),
                        style = NoopType.footnote,
                        color = Palette.textTertiary,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Metrics.divider)
                        .background(Palette.hairline),
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        uiString(R.string.steps_min) to min,
                        uiString(R.string.steps_avg) to avg,
                        uiString(R.string.steps_max) to max,
                    ).forEach { (label, metric) ->
                        Column(modifier = Modifier.weight(1f)) {
                            Overline(label, color = Palette.textTertiary)
                            Text(
                                text = metric?.let { "${detail.format(it)} ${detail.unit}".trim() } ?: "—",
                                style = NoopType.bodyNumber,
                                color = Palette.textPrimary,
                            )
                        }
                    }
                }
            }
        }

        // Per-reading breakdown so the provenance behind the trend is visible — whether each reading came
        // from the WHOOP strap, a Health Connect / Apple Health import, or the on-device pipeline — not
        // just the "N readings" count. Rows derive from the SAME [filteredReadings] the header counts,
        // newest first, and reuse [provenanceDisplayLabel] for the source words (task #8).
        val strapId = vm.activeStrapId
        val todayWord = stringResource(R.string.nav_today)
        val yesterdayWord = stringResource(R.string.today_day_yesterday)
        val datePattern = remember(activeLocale) {
            android.text.format.DateFormat.getBestDateTimePattern(activeLocale, "EEEMMMd")
        }
        val readingRows = remember(filteredReadings, detail, strapId, todayWord, yesterdayWord, datePattern) {
            vitalReadingRows(
                filteredReadings,
                detail.unit,
                strapId,
                detail.format,
                todayWord = todayWord,
                yesterdayWord = yesterdayWord,
                datePattern = datePattern,
            )
        }
        VitalReadingsTable(rows = readingRows)
    }
}

/** The readings table below a vital's chart: one row per windowed reading (newest first), each showing
 *  its day, formatted value, and source (tinted by [provenanceLabelTint], so the same source reads the
 *  same colour as the Today rings). Empty [rows] render nothing. */
@Composable
private fun VitalReadingsTable(rows: List<VitalReadingRow>) {
    if (rows.isEmpty()) return
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline(uiString(R.string.steps_readings))
            // Slim column header naming the three columns — SAME weights as the data rows below so each
            // label sits over its column. Swift twin (MetricExplorerView.readingsTable) mirrors this.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    uiString(R.string.l10n_health_screen_date_eb9a4bc1),
                    style = NoopType.footnote,
                    color = Palette.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    uiString(R.string.l10n_health_screen_value_8dce170d),
                    style = NoopType.footnote,
                    color = Palette.textSecondary,
                )
                Text(
                    uiString(R.string.l10n_health_screen_source_6da13add),
                    style = NoopType.footnote,
                    color = Palette.textSecondary,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
            rows.forEachIndexed { index, row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        row.time,
                        style = NoopType.subhead,
                        color = Palette.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        row.value,
                        style = NoopType.bodyNumber,
                        color = Palette.textPrimary,
                    )
                    val sourceLabel = when (val source = row.source) {
                        is DisplayText.Resource -> uiString(source.id, *source.args.toTypedArray())
                        is DisplayText.Dynamic -> source.value
                    }
                    Text(
                        sourceLabel,
                        style = NoopType.footnote,
                        color = provenanceLabelTint(row.source),
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (index < rows.size - 1) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(Metrics.divider)
                            .background(Palette.hairline),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentDaySelectorBar(selectedOffset: Int, onSelect: (Int) -> Unit) {
    ThreeDaySelectorBar(selectedOffset = selectedOffset, onSelect = onSelect)
}

private fun buildVitalDetail(
    days: List<DailyMetric>,
    key: String,
    tempUnit: TemperatureUnit,
    effortScale: EffortScale = EffortScale.HUNDRED,
    spo2CandidateByDay: Map<String, Double> = emptyMap(),
    // #1846: travels like tempUnit — read from prefs by the caller, never defaulted quietly here, so the
    // setting cannot look wired while doing nothing.
    skinTempPreferred: SkinTempDisplay.Kind = SkinTempDisplay.Kind.ABSOLUTE,
): VitalDetailModel? {
    return when (key) {
    // The Today Key-Metrics Recovery tile's drill-in: the Recovery (Charge) trend timeline, matching the
    // Sleep night-detail pattern. Today's DRIVERS stay on the hero ring's breakdown sheet; this is history.
    "recovery" -> VitalDetailModel(
        key = key,
        title = uiString(R.string.l10n_health_screen_recovery_ea924f72),
        unit = "%",
        color = Palette.chargeColor,
        readings = days.mapNotNull { row -> row.recovery?.let { VitalReading(row.day, it, row.deviceId) } },
        format = { it.roundToInt().toString() },
    )
    // The Today Key-Metrics Effort tile's drill-in: the day-strain trend, rendered per the user's Effort
    // display scale like the tile itself. Readings store the RAW 0-100 composite; only format() scales.
    "strain" -> VitalDetailModel(
        key = key,
        title = uiString(R.string.l10n_health_screen_effort_8c974bc6),
        unit = if (effortScale == EffortScale.HUNDRED) "%" else "",
        color = Palette.effortColor,
        readings = days.mapNotNull { row -> row.strain?.let { VitalReading(row.day, it, row.deviceId) } },
        format = { UnitFormatter.effortDisplay(it, effortScale) },
    )
    "resp" -> VitalDetailModel(
        key = key,
        title = uiString(R.string.l10n_health_screen_respiratory_rate_3fbb532f),
        unit = "rpm",
        color = Palette.metricCyan,
        readings = days.mapNotNull { row -> row.respRateBpm?.let { VitalReading(row.day, it, row.deviceId) } },
        format = { String.format(Locale.US, "%.1f", it) },
    )
    "spo2" -> {
        // #103/queue-11a follow-up: fill in the spo2 candidate fallback for any day with no calibrated
        // spo2Pct — the SAME fallback the Key Metrics tile already shows (found 2026-08-24: an
        // Oura-only or WHOOP-4.0-only install with the toggle ON saw a real number on the tile but an
        // empty/stale screen here, since this branch never got #1568's candidate wiring). Calibrated
        // days always win; this only ADDS days the calibrated column is missing, never overwrites one.
        val calibrated = days.mapNotNull { row -> row.spo2Pct?.let { row.day to VitalReading(row.day, it, row.deviceId) } }.toMap()
        val candidateOnly = spo2CandidateByDay
            .filterKeys { it !in calibrated }
            .map { (day, value) -> day to VitalReading(day, value, SPO2_CANDIDATE_ATTRIBUTION_SOURCE) }
        VitalDetailModel(
            key = key,
            title = uiString(R.string.l10n_health_screen_blood_oxygen_a8ad9ff5),
            unit = "%",
            color = Palette.metricCyan,
            readings = (calibrated.values + candidateOnly.map { it.second }).sortedBy { it.day },
            format = { String.format(Locale.US, "%.0f", it) },
        )
    }
    "rhr" -> VitalDetailModel(
        key = key,
        title = uiString(R.string.l10n_health_screen_resting_heart_rate_9700f4d8),
        unit = "bpm",
        color = Palette.metricRose,
        readings = days.mapNotNull { row -> row.restingHr?.toDouble()?.let { VitalReading(row.day, it, row.deviceId) } },
        format = { it.roundToInt().toString() },
    )
    "hrv" -> VitalDetailModel(
        key = key,
        title = uiString(R.string.l10n_health_screen_heart_rate_variability_20f0069e),
        unit = "ms",
        color = Palette.metricPurple,
        readings = days.mapNotNull { row -> row.avgHrv?.let { VitalReading(row.day, it, row.deviceId) } },
        format = { it.roundToInt().toString() },
    )
    "skin" -> {
        val fahrenheit = tempUnit == TemperatureUnit.FAHRENHEIT
        // #1850: the preference applies across the WINDOW, not just the newest row. Keying the whole
        // screen off the newest night meant a wearer with twenty stored temperatures and one recent night
        // without saw twenty-three deltas — the setting says Temperature and the app HAS temperatures.
        // `leadReading`'s rule lifted to the window: the chosen kind wins whenever any night carries it,
        // the other is still the fallback, so a choice can never empty the screen.
        //
        // An absolute may live in EITHER column (#622: a WHOOP CSV import writes absolute °C into
        // skinTempDevC), so both count here and in the series below.
        val anyAbsolute = days.any { row ->
            row.skinTempC != null || row.skinTempDevC?.let { VitalBands.isAbsoluteSkinTemp(it) } == true
        }
        val anyDeviation = days.any { row ->
            row.skinTempDevC?.let { !VitalBands.isAbsoluteSkinTemp(it) } == true
        }
        if (!anyAbsolute && !anyDeviation) return null
        val leadsAbsolute = when (skinTempPreferred) {
            SkinTempDisplay.Kind.ABSOLUTE -> anyAbsolute
            SkinTempDisplay.Kind.DEVIATION -> !anyDeviation && anyAbsolute
        }
        val kind = if (leadsAbsolute) SkinTempDisplay.Kind.ABSOLUTE else SkinTempDisplay.Kind.DEVIATION
        val unit = SkinTempDisplay.unitSymbol(kind, fahrenheit)
        val skinReadings = if (leadsAbsolute) {
            // An absolute-led series takes EVERY absolute reading, whichever column holds it. A WHOOP CSV
            // import writes absolute °C straight into skinTempDevC (`skin_temp_celsius`, #622 bimodal), so
            // reading skinTempC alone hid a wearer's imported temperatures from a temperature chart — and
            // made the shortened-series note call them "a baseline difference only", which they are not.
            // Mixing is only unsound ACROSS scales; these are the same scale.
            days.mapNotNull { row ->
                (row.skinTempC ?: row.skinTempDevC?.takeIf { VitalBands.isAbsoluteSkinTemp(it) })
                    ?.let { VitalReading(row.day, it, row.deviceId) }
            }
        } else {
            // Genuine deviations only — an imported absolute sitting in this column belongs to the other
            // scale and is excluded, exactly as before.
            days.mapNotNull { row ->
                row.skinTempDevC
                    ?.takeIf { !VitalBands.isAbsoluteSkinTemp(it) }
                    ?.let { value -> VitalReading(row.day, value, row.deviceId) }
            }
        }
        val title = if (kind == SkinTempDisplay.Kind.ABSOLUTE) {
            uiString(R.string.l10n_health_screen_skin_temperature_f59127f6)
        } else {
            uiString(R.string.skin_temp_delta_title)
        }
        VitalDetailModel(
            key = key,
            title = title,
            unit = unit,
            color = Palette.metricAmber,
            readings = skinReadings,
            format = { c -> SkinTempDisplay.numberString(c, kind, fahrenheit, decimals = 1) },
            // #1847: Settings asked for a temperature and none of these nights has one, so the screen shows
            // the deviation instead. Say so — silently falling back is why the setting reads as broken.
            // Nights scored before skinTempC shipped kept only the deviation; a scoring pass refills them.
            fallbackNote = when {
                shouldExplainSkinTempFallback(
                    skinTempPreferred, leadsAbsolute, anyAbsolute,
                ) ->
                    uiString(R.string.l10n_health_screen_no_measured_temperature_for_these_nights_showing_the_differe_69d4efae)
                // Leading with the absolute drops deviation-only nights from the series — which can now
                // include the most recent one. Say why rather than letting history look like it vanished.
                shouldExplainShortenedSkinTempSeries(
                    leadsAbsolute = leadsAbsolute,
                    shownReadings = skinReadings.size,
                    rowsWithEitherNumber = days.count { it.skinTempC != null || it.skinTempDevC != null },
                ) -> uiString(R.string.l10n_health_screen_only_nights_with_a_measured_temperature_are_shown_the_others_b6f7c45b)
                else -> null
            },
        )
    }
    else -> null
    }
}

/** Build a metric-detail trend for a [SERIES_BACKED_VITAL_KEYS] key by reading its persisted series from
 *  the repo (async): Fitness Age + Vitality off the computed strap the IntelligenceEngine writes, Steps
 *  off the resolved step series (imported ∪ estimated), Active Energy off the Apple-Health import. Colours
 *  match each card's dashboard tint. Returns null for an unknown key. */
internal suspend fun buildSeriesVitalDetail(vm: AppViewModel, key: String): VitalDetailModel? = when (key) {
    // The Today Key-Metrics Rest tile's drill-in: the Rest composite (sleep_performance) trend, read via
    // the SAME imported-wins resolvedSeries merge the tile's score/sparkline use, so the detail can never
    // disagree with the tile (#248 lineage). Each reading names its winning source for the caption.
    "rest" -> VitalDetailModel(
        key = key,
        title = uiString(R.string.l10n_health_screen_rest_b79e5f48),
        unit = "%",
        color = Palette.restColor,
        readings = vm.repo.resolvedSeries("sleep_performance", "my-whoop", "0000-00-00", "9999-99-99",
            strapDeviceId = vm.activeStrapId)
            .points.map { VitalReading(it.day, it.value, it.source) },
        format = { it.roundToInt().toString() },
    )
    "fitness_age" -> VitalDetailModel(
        key = key,
        title = uiString(R.string.l10n_health_screen_fitness_age_12383b4a),
        unit = uiString(R.string.ja_ext_g04_unit_yrs),
        color = Palette.chargeColor,
        readings = vm.repo.metricSeriesComputedUnion(vm.activeStrapId, "fitness_age", "0000-01-01", "9999-12-31")
            .map { VitalReading(it.day, it.value, it.deviceId) },
        format = { it.roundToInt().toString() },
    )
    "vitality" -> VitalDetailModel(
        key = key,
        title = uiString(R.string.l10n_health_screen_vitality_be320b06),
        unit = "",
        color = Palette.metricPurple,
        readings = vm.repo.metricSeriesComputedUnion(vm.activeStrapId, "vitality", "0000-01-01", "9999-12-31")
            .map { VitalReading(it.day, it.value, it.deviceId) },
        format = { it.roundToInt().toString() },
    )
    // #1391: the VO₂max card (opt-in, #1393) taps through here. Like its sibling computed metrics
    // (fitness_age / vitality above), the weekly estimate is persisted under the "-noop" computed spine
    // (IntelligenceEngine writes "vo2max_est"), so its trend reads the COMPUTED union — not the raw
    // resolvedSeries the imported vitals use, which carries no vo2max_est. Without this case the tap-through
    // fell to the default and the trend chart was empty (the reported bug). Parity with iOS, which handles
    // `.vo2max` alongside `.fitnessAge` / `.vitality` and reads `exploreSeries("vo2max_est")`.
    "vo2max_est" -> {
        val points = vm.repo.metricSeriesComputedUnion(
            vm.activeStrapId, "vo2max_est", "0000-01-01", "9999-12-31",
        )
        VitalDetailModel(
            key = key,
            title = uiString(R.string.l10n_health_screen_vo2max_21214fb6),
            unit = "ml/kg",
            color = Palette.chargeColor,
            readings = points.map { point ->
                val estimator = Vo2MaxEstimator.fromProvenanceId(
                    vm.repo.scoreInputSource(point.deviceId, point.day, point.key),
                )
                VitalReading(point.day, point.value, vo2MaxAttributionSource(estimator))
            },
            // #1662: ONE decimal, matching the iOS catalog's `decimals: 1` for this key. Android rounded
            // to an integer, so a chart plotted at full precision sat under labels that could not move
            // with it: VO2max shifts well under 1 ml/kg between weekly points, so the line visibly sloped
            // while every read-out, the Min/Avg/Max row and the readings table all printed the same
            // number. #1664 made those text surfaces agree with each other; it could not make them agree
            // with the LINE, because the precision was too coarse to express what the line draws.
            format = { String.format(Locale.US, "%.1f", it) },
        )
    }
    "steps_est" -> {
        // #377: the Today Steps tile resolves a REAL step count FIRST — the WHOOP 5/MG on-device @57
        // counter (DailyMetric.steps) ?: imported Health Connect / Apple Health ?: the motion-model
        // estimate (TodayScreen: `day?.steps ?: importedStepsForDay ?: estimatedStepsForDay`). This
        // detail read the estimate ALONE, so a WHOOP 5.0 with a real count saw the estimate history —
        // clamped flat at StepsEstimateEngine.MAX_DAILY_STEPS = 60,000 when the motion fit over-shoots —
        // instead of its real steps. Resolve per day with the SAME precedence so the graph + Readings
        // match the card. iOS already routes this detail through the real "steps" metric (not the
        // estimate); this brings Android to parity. Real strap steps live in DailyMetric.steps; imported
        // steps in AppleDaily; the estimate in the "steps_est" series — three disjoint stores, so the
        // per-day `?:` chain never double-counts.
        val real = vm.repo.resolvedSeries("steps", "my-whoop", "0000-00-00", "9999-99-99",
            strapDeviceId = vm.activeStrapId)
            .points.asSequence()
            .filter { it.value.isFinite() && it.value >= 0.0 }
            .associateBy({ it.day }, { VitalReading(it.day, it.value, it.source) })
        val imported = LinkedHashMap<String, VitalReading>()
        for (r in vm.repo.appleDaily("apple-health", "0000-01-01", "9999-12-31") +
            vm.repo.appleDaily("health-connect", "0000-01-01", "9999-12-31")) {
            val s = r.steps
            if (s != null && s >= 0) imported.putIfAbsent(r.day, VitalReading(r.day, s.toDouble(), r.deviceId))
        }
        val est = vm.repo.resolvedSeries("steps_est", "my-whoop", "0000-00-00", "9999-99-99",
            strapDeviceId = vm.activeStrapId)
            .points.asSequence()
            .filter { it.value.isFinite() && it.value >= 0.0 }
            .associateBy({ it.day }, { VitalReading(it.day, it.value, it.source) })
        VitalDetailModel(
            key = key,
            title = uiString(R.string.l10n_health_screen_steps_cdde4f20),
            unit = uiString(R.string.steps_unit),
            color = Palette.metricCyan,
            readings = mergeStepsReadings(real, imported, est),
            format = { java.text.NumberFormat.getIntegerInstance().format(it.roundToInt()) },
        )
    }
    "active_kcal" -> {
        // #616: calories, like steps (#377), come from TWO disjoint stores — the on-device HR estimate
        // (DailyMetric.activeKcalEst, exposed by resolvedSeries("active_kcal")) and imported Apple/Health-
        // Connect active energy (AppleDaily.activeKcal, where Health Connect writes it — NOT an active_kcal
        // metricSeries row). Reading imports ALONE opened an empty / HealthConnect-only detail for a WHOOP
        // 5.0 user whose calories are on-device, and disagreed with the Key-Metrics tile. Resolve per day
        // IMPORTED-FIRST (the phone's activeKcal, else NOOP's on-device estimate) — matching the tile + card
        // so the chart + Readings agree, while keeping every imported day in the union.
        val real = vm.repo.resolvedSeries("active_kcal", "my-whoop", "0000-00-00", "9999-99-99",
            strapDeviceId = vm.activeStrapId)
            .points.associateBy({ it.day }, { VitalReading(it.day, it.value, it.source) })
        val imported = LinkedHashMap<String, VitalReading>()
        for (r in vm.repo.appleDaily("apple-health", "0000-01-01", "9999-12-31") +
            vm.repo.appleDaily("health-connect", "0000-01-01", "9999-12-31")) {
            val k = r.activeKcal
            if (k != null && k > 0) imported.putIfAbsent(r.day, VitalReading(r.day, k, r.deviceId))
        }
        VitalDetailModel(
            key = key,
            title = uiString(R.string.l10n_health_screen_active_energy_2d3288f9),
            unit = "kcal",
            color = Palette.metricAmber,
            readings = mergeReadings(imported, real),   // imported wins its day, else on-device estimate
            format = { it.roundToInt().toString() },
        )
    }
    else -> null
}

// MARK: - Empty state

@Composable
private fun HealthEmptyState() {
    DataPendingNote(
        title = stringResource(R.string.l10n_health_screen_no_biometrics_yet_7c594a6c),
        body = stringResource(R.string.ja_ext_g04_health_empty_body),
    )
}
