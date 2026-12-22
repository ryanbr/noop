package com.noop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.room.invalidationTrackerFlow
import com.noop.BuildConfig
import com.noop.R
import com.noop.data.GoalProgress
import com.noop.data.GoalResult
import com.noop.data.GoalStore
import com.noop.data.GoalWeek
import com.noop.data.TrackedWorkoutGoal
import com.noop.data.WhoopDatabase
import com.noop.data.WorkoutRow
import com.noop.data.progress
import com.noop.data.weekAt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun GoalsScreen(vm: AppViewModel, focusRequest: String? = null) {
    val target = com.noop.notif.GoalAlertTarget.parse(focusRequest?.substringBefore('|'))
    val context = LocalContext.current
    val db = remember(context) { WhoopDatabase.get(context) }
    val store = remember(db) { GoalStore(db) }
    val scope = rememberCoroutineScope()
    var storeError by remember { mutableStateOf(false) }
    val flow = remember(store) { store.goals.catch { storeError = true } }
    val goals by flow.collectAsState(initial = null)
    var workouts by remember { mutableStateOf<List<WorkoutRow>?>(null) }
    var workoutsError by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(Instant.now()) }
    var busy by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by rememberSaveable { mutableStateOf<Long?>(null) }

    fun change(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        actionError = false
        scope.launch {
            try {
                action()
                now = Instant.now()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                actionError = true
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(db, vm) {
        db.invalidationTrackerFlow("workout", "dismissedWorkout").collectLatest {
            try {
                val freshHistory = vm.readWorkoutHistory()
                now = Instant.now()
                workouts = freshHistory
                workoutsError = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                workouts = null
                workoutsError = true
            }
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = Instant.now()
            delay(1000L * (60L - now.epochSecond.mod(60)))
        }
    }

    val live by vm.live.collectAsState()
    ScreenScaffold(
        title = stringResource(R.string.nav_goals),
        topPadding = Metrics.space12,
        rowSpacing = Metrics.space12,
        horizontalPadding = Metrics.space16,
    ) {
        Text(
            listOfNotNull(
                stringResource(R.string.trends_demo_source).takeIf { BuildConfig.ENABLE_DEMO },
                stringResource(if (live.connected) R.string.health_overview_connected else R.string.health_overview_offline),
            ).joinToString(" · "),
            style = NoopType.caption,
            color = Palette.textSecondary,
        )
        NoopButton(
            stringResource(R.string.goal_create),
            leadingIcon = Icons.Filled.Add,
            fullWidth = true,
            enabled = goals != null && !storeError && !busy,
            onClick = {
                actionError = false
                editing = 0
            },
        )
        when {
            storeError -> DesignStateMessage(DesignMessageKind.Error, stringResource(R.string.goal_load_error))
            goals == null -> DesignStateMessage(DesignMessageKind.Loading, stringResource(R.string.goal_loading))
            goals.orEmpty().isEmpty() -> DesignStateMessage(DesignMessageKind.Empty, stringResource(R.string.goal_empty))
        }
        if (actionError) DesignStateMessage(DesignMessageKind.Error, stringResource(R.string.goal_save_error))
        fun isTarget(tracked: TrackedWorkoutGoal): Boolean =
            target != null && target.goalId == tracked.goal.id && target.createdAt == tracked.goal.createdAt
        val ordered = goals.orEmpty().sortedWith(compareBy<TrackedWorkoutGoal> { it.paused }.thenByDescending(::isTarget))
        ordered.forEachIndexed { index, tracked ->
            androidx.compose.runtime.key(tracked.goal.id) {
                if (index == 0 || ordered[index - 1].paused != tracked.paused) {
                    Text(
                        stringResource(if (tracked.paused) R.string.goal_paused_section else R.string.goal_active_section),
                        style = NoopType.headline,
                        color = Palette.textPrimary,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                WorkoutGoalCard(
                    tracked, now, workouts, workoutsError, busy,
                    focusRequest = focusRequest.takeIf { isTarget(tracked) },
                    onEdit = {
                        actionError = false
                        editing = tracked.goal.id
                    },
                    onPause = { change { store.setPaused(tracked.goal.id, !tracked.paused, Instant.now()) } },
                    onDelete = {
                        actionError = false
                        deleting = tracked.goal.id
                    },
                )
            }
        }
    }

    editing?.let { id ->
        val existing = goals.orEmpty().firstOrNull { it.goal.id == id }
        if (id == 0L || existing != null) {
            androidx.compose.runtime.key(id) {
                GoalEditor(
                    existing,
                    onDismiss = { if (!busy) editing = null },
                    onSave = { minimum ->
                        change {
                            val savedAt = Instant.now()
                            if (id == 0L) store.create(minimum, savedAt, ZoneId.systemDefault())
                            else store.edit(id, minimum, savedAt)
                            editing = null
                        }
                    },
                    busy = busy,
                    actionError = actionError,
                )
            }
        }
    }
    deleting?.let { id ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleting = null },
            title = { Text(stringResource(R.string.goal_delete_title)) },
            text = { Text(stringResource(if (actionError) R.string.goal_save_error else R.string.goal_delete_body)) },
            confirmButton = {
                NoopButton(stringResource(R.string.goal_delete), enabled = !busy, onClick = {
                    change {
                        store.delete(id)
                        deleting = null
                    }
                })
            },
            dismissButton = {
                NoopButton(stringResource(android.R.string.cancel), kind = NoopButtonKind.Secondary,
                    enabled = !busy, onClick = { deleting = null })
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun WorkoutGoalCard(
    tracked: TrackedWorkoutGoal,
    now: Instant,
    workouts: List<WorkoutRow>?,
    workoutsError: Boolean,
    busy: Boolean,
    focusRequest: String?,
    onEdit: () -> Unit,
    onPause: () -> Unit,
    onDelete: () -> Unit,
) {
    val zone = ZoneId.of(tracked.goal.zoneId)
    val current = weekAt(now, zone)
    val first = weekAt(Instant.ofEpochMilli(tracked.goal.createdAt), zone)
    val target = tracked.targets.filter { it.effectiveAt <= current.start.toEpochMilli() }.maxByOrNull { it.effectiveAt }
        ?: return
    val next = tracked.targets.firstOrNull { it.effectiveAt == current.end.toEpochMilli() }
    val currentProgress = workouts?.let { tracked.progress(current, now, it) }
    var showMetricDetail by remember { mutableStateOf(false) }
    var historyPage by rememberSaveable { mutableStateOf(0L) }
    val requester = remember { BringIntoViewRequester() }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(focusRequest, placed) {
        if (focusRequest != null && placed) requester.bringIntoView()
    }

    NoopCard(tint = Palette.accent.takeIf { focusRequest != null }) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            Text(
                stringResource(R.string.goal_workout_type),
                style = NoopType.headline,
                color = Palette.textPrimary,
                modifier = Modifier.bringIntoViewRequester(requester)
                    .onGloballyPositioned { placed = true },
            )
            GoalText(pluralStringResource(R.plurals.goal_target, target.minimum, target.minimum))
            GoalText(weekLabel(current))
            if (tracked.paused) GoalText(stringResource(R.string.goal_paused))
            when {
                currentProgress != null -> CurrentGoalProgress(currentProgress, tracked.paused)
                workoutsError -> GoalText(stringResource(R.string.goal_workout_load_error))
                else -> GoalText(stringResource(R.string.goal_loading))
            }
            HorizontalDivider(color = Palette.hairline)
            GoalText(stringResource(R.string.goal_source_zone, stringResource(R.string.goal_source), zone.id))
            next?.let { pending ->
                val label = pluralStringResource(R.plurals.goal_target, pending.minimum, pending.minimum)
                GoalText(stringResource(R.string.goal_next_target, label))
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
                verticalArrangement = Arrangement.spacedBy(Metrics.space8),
            ) {
                NoopButton(stringResource(R.string.goal_edit), kind = NoopButtonKind.Secondary, enabled = !busy, onClick = onEdit)
                NoopButton(
                    stringResource(if (tracked.paused) R.string.goal_resume else R.string.goal_pause),
                    kind = NoopButtonKind.Secondary, enabled = !busy, onClick = onPause,
                )
                NoopButton(stringResource(R.string.goal_delete), kind = NoopButtonKind.Secondary, enabled = !busy, onClick = onDelete)
            }

            NoopButton(
                stringResource(R.string.metric_explanation_open_detail, stringResource(R.string.goal_workout_type)),
                kind = NoopButtonKind.Tertiary,
                onClick = { showMetricDetail = true },
            )
            val historyWeek = current.copy(monday = current.monday.minusWeeks(historyPage))
            if (historyPage > 0 && workouts != null && historyWeek.monday >= first.monday) {
                GoalText(weekLabel(historyWeek))
                GoalProgressDetails(tracked.progress(historyWeek, now, workouts), showTarget = true)
            }
            if (workouts != null && current.monday > first.monday) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
                    verticalArrangement = Arrangement.spacedBy(Metrics.space8),
                ) {
                    if (historyPage > 0) {
                        NoopButton(stringResource(R.string.goal_newer), kind = NoopButtonKind.Secondary,
                            onClick = { historyPage-- })
                    }
                    if (historyWeek.monday > first.monday) {
                        NoopButton(stringResource(if (historyPage == 0L) R.string.goal_history else R.string.goal_older),
                            kind = NoopButtonKind.Secondary, onClick = { historyPage++ })
                    }
                }
            }
        }
    }
    if (showMetricDetail) {
        MetricReadingDetail(
            MetricId.SessionCount,
            MetricExplanationContext(
                title = DisplayText.Resource(R.string.goal_workout_type),
                value = currentProgress?.observed?.takeIf { it > 0 }?.let { DisplayText.Dynamic(it.toString()) },
                period = DisplayText.Resource(R.string.goal_week_zone, listOf(weekLabel(current), zone.id)),
                method = MetricMethod.Calculated,
                source = DisplayText.Resource(R.string.goal_source),
                methodDetail = DisplayText.Resource(R.string.goal_count_rule),
                availability = if (currentProgress == null || currentProgress.observed == 0)
                    MetricAvailability.Missing else MetricAvailability.Available,
                limitation = currentProgress?.takeIf { it.partial }?.let {
                    DisplayText.Resource(if (it.tracked) R.string.goal_partial else R.string.goal_untracked)
                },
            ),
            onDismiss = { showMetricDetail = false },
        )
    }
}

@Composable
private fun CurrentGoalProgress(progress: GoalProgress, paused: Boolean) {
    if (paused) {
        GoalProgressDetails(progress, showTarget = false)
        return
    }
    val details: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
            GoalProgressDetails(progress, showTarget = false)
            if (progress.open && progress.observed > 0 && progress.tracked) {
                val remaining = (progress.minimum - progress.observed).coerceAtLeast(0)
                Text(
                    if (remaining == 0) stringResource(R.string.goal_met)
                    else pluralStringResource(R.plurals.goal_remaining, remaining, remaining),
                    style = NoopType.body,
                    color = Palette.accentTextOnRaised,
                )
            }
        }
    }
    if (LocalDensity.current.fontScale > 1.3f) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            if (progress.minimum > 0) GoalProgressRing(progress)
            details()
        }
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Metrics.space12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (progress.minimum > 0) GoalProgressRing(progress)
            Box(Modifier.weight(1f)) { details() }
        }
    }
}

@Composable
private fun GoalProgressRing(progress: GoalProgress) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.clearAndSetSemantics {}) {
        GlowRing(
            fraction = progress.observed.toFloat() / progress.minimum,
            value = progress.observed.toDouble(),
            color = Palette.accent,
            diameter = Metrics.todayGaugeDiameter,
            lineWidth = Metrics.space6,
            showsLabel = false,
            subtleHalo = true,
        )
        // The text column carries the complete reading at every font scale.
        if (LocalDensity.current.fontScale <= 1.3f && progress.observed in 1..999 && progress.minimum <= 999) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(progress.observed.toString(), style = NoopType.display(28f), color = Palette.textPrimary)
                Text(stringResource(R.string.goal_ring_target, progress.minimum), style = NoopType.caption, color = Palette.textSecondary)
            }
        }
    }
}

@Composable
private fun GoalProgressDetails(progress: GoalProgress, showTarget: Boolean) {
    if (showTarget) GoalText(pluralStringResource(R.plurals.goal_target, progress.minimum, progress.minimum))
    if (progress.observed > 0) {
        Text(pluralStringResource(R.plurals.goal_observed, progress.observed, progress.observed),
            style = NoopType.headline, color = Palette.textPrimary)
    }
    if (progress.open) GoalText(stringResource(R.string.goal_in_progress))
    if (progress.partial) GoalText(stringResource(if (progress.tracked) R.string.goal_partial else R.string.goal_untracked))
    when (progress.result) {
        GoalResult.NoRecords -> GoalText(stringResource(R.string.goal_no_records))
        GoalResult.Met -> GoalText(stringResource(R.string.goal_met))
        GoalResult.Missed -> GoalText(stringResource(R.string.goal_missed))
        GoalResult.Open, GoalResult.Partial -> Unit
    }
}

@Composable
private fun GoalEditor(existing: TrackedWorkoutGoal?, onDismiss: () -> Unit, onSave: (Int) -> Unit, busy: Boolean, actionError: Boolean) {
    var input by rememberSaveable {
        mutableStateOf(existing?.targets?.maxByOrNull { it.effectiveAt }?.minimum?.toString().orEmpty())
    }
    val minimum = input.trim().toIntOrNull()?.takeIf { it > 0 }
    val invalid = input.isNotEmpty() && minimum == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.goal_create else R.string.goal_edit)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Metrics.space8),
            ) {
                GoalText(stringResource(R.string.goal_workout_type))
                GoalText(stringResource(R.string.goal_period_rule))
                if (existing != null) GoalText(stringResource(R.string.goal_edit_timing))
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(stringResource(R.string.goal_target_input)) },
                    supportingText = if (invalid) {
                        { Text(stringResource(R.string.goal_invalid_target)) }
                    } else null,
                    isError = invalid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (actionError) GoalText(stringResource(R.string.goal_save_error))
            }
        },
        confirmButton = {
            NoopButton(stringResource(R.string.goal_save), enabled = minimum != null && !busy,
                onClick = { minimum?.let(onSave) })
        },
        dismissButton = {
            NoopButton(stringResource(android.R.string.cancel), kind = NoopButtonKind.Secondary,
                enabled = !busy, onClick = onDismiss)
        },
    )
}

@Composable
private fun GoalText(value: String) {
    Text(value, style = MaterialTheme.typography.bodyMedium, color = Palette.textSecondary)
}

@Composable
private fun weekLabel(week: GoalWeek): String {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    return stringResource(R.string.goal_week_range, week.monday.format(format), week.monday.plusDays(6).format(format))
}
