package com.noop.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.R
import com.noop.data.LiftImportSessionRow
import com.noop.data.LiftWorkoutImportStore
import com.noop.data.WhoopDatabase
import com.noop.ingest.AlphaWorkoutCsv
import com.noop.ingest.readCapped
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class AlphaReview(
    val parsed: AlphaWorkoutCsv.Result,
    val selection: LiftWorkoutImportStore.Selection,
)

@Composable
internal fun AlphaWorkoutImport(showRecent: Boolean = true) {
    val context = LocalContext.current
    val store = remember(context) { LiftWorkoutImportStore(WhoopDatabase.get(context.applicationContext)) }
    val scope = rememberCoroutineScope()
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    var zoneText by remember { mutableStateOf(ZoneId.systemDefault().id) }
    var review by remember { mutableStateOf<AlphaReview?>(null) }
    var completed by remember { mutableStateOf<LiftWorkoutImportStore.Selection?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var historyOpen by remember { mutableStateOf(false) }
    val history by remember(store) { store.history() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var selectedHistory by remember { mutableStateOf<LiftImportSessionRow?>(null) }

    fun clearPreview() {
        bytes = null
        review = null
        error = null
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            clearPreview()
            completed = null
            busy = true
            scope.launch {
                try {
                    bytes = withContext(Dispatchers.IO) {
                        checkNotNull(context.contentResolver.openInputStream(uri)).use {
                            it.readCapped(AlphaWorkoutCsv.MAX_BYTES)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = R.string.alpha_import_read_error
                } finally {
                    busy = false
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        (if (showRecent) history.take(3) else emptyList()).forEach { row ->
            NoopCard(padding = Metrics.space12) {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                    Text(row.title, style = NoopType.headline, color = Palette.textPrimary)
                    Text(row.localStart, style = NoopType.footnote, color = Palette.textSecondary)
                    Text(stringResource(R.string.alpha_import_source), style = NoopType.footnote, color = Palette.textSecondary)
                    TextButton(onClick = { selectedHistory = row; historyOpen = true }) { Text(stringResource(R.string.lift_plans_view_sets)) }
                }
            }
        }
        NoopButton(
            text = stringResource(R.string.alpha_import_action),
            kind = NoopButtonKind.Secondary,
            onClick = { picker.launch(arrayOf("*/*")) },
            enabled = !busy,
            fullWidth = true,
        )
        NoopButton(
            text = stringResource(R.string.alpha_import_history),
            kind = NoopButtonKind.Secondary,
            onClick = { selectedHistory = null; historyOpen = true },
            enabled = !busy,
            fullWidth = true,
        )
        if (busy) Text(stringResource(R.string.l10n_settings_screen_working_13b7bfca))
        if (bytes == null) error?.let { Text(stringResource(it), color = Palette.statusCritical) }
        completed?.let {
            Text(stringResource(R.string.alpha_import_saved, it.add.size, it.duplicates, it.conflicts.size))
        }
    }

    val file = bytes
    val pending = review
    if (file != null && pending == null) {
        val zone = remember(zoneText) { runCatching { ZoneId.of(zoneText.trim()) }.getOrNull() }
        AlertDialog(
            onDismissRequest = { if (!busy) clearPreview() },
            title = { Text(stringResource(R.string.alpha_import_action)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                    Text(stringResource(R.string.alpha_import_zone_help))
                    OutlinedTextField(
                        value = zoneText,
                        onValueChange = { zoneText = it },
                        label = { Text(stringResource(R.string.alpha_import_zone)) },
                        enabled = !busy,
                        singleLine = true,
                        isError = zone == null,
                    )
                    if (busy) Text(stringResource(R.string.l10n_settings_screen_working_13b7bfca))
                    error?.let { Text(stringResource(it), color = Palette.statusCritical) }
                }
            },
            confirmButton = {
                TextButton(enabled = zone != null && !busy, onClick = {
                    val selectedZone = zone ?: return@TextButton
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val parsed = withContext(Dispatchers.Default) { AlphaWorkoutCsv.parse(file, selectedZone) }
                            review = AlphaReview(parsed, store.preview(parsed.workouts))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = R.string.alpha_import_read_error
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(stringResource(R.string.alpha_import_preview)) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = ::clearPreview) {
                    Text(stringResource(R.string.l10n_workouts_screen_cancel_77dfd213))
                }
            },
        )
    }

    if (pending != null) {
        AlphaWorkoutReview(
            review = pending,
            zone = zoneText.trim(),
            busy = busy,
            error = error,
            onDismiss = ::clearPreview,
            onSave = {
                busy = true
                error = null
                scope.launch {
                    try {
                        completed = store.save(pending.selection)
                        clearPreview()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        error = R.string.alpha_import_save_error
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }

    if (historyOpen) AlphaWorkoutHistory(store, selectedHistory) { historyOpen = false }
}

@Composable
private fun AlphaWorkoutReview(
    review: AlphaReview,
    zone: String,
    busy: Boolean,
    error: Int?,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val selection = review.selection
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.alpha_import_preview)) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.55f),
                verticalArrangement = Arrangement.spacedBy(Metrics.space8),
            ) {
                item {
                    Text(stringResource(R.string.alpha_import_source), style = NoopType.headline)
                    Text(stringResource(R.string.alpha_import_zone_value, zone))
                    Text(stringResource(R.string.alpha_import_add_count, selection.add.size, selection.add.sumOf { it.setCount }))
                    Text(stringResource(R.string.alpha_import_skip_count, selection.duplicates, review.parsed.skippedSets))
                    if (busy) Text(stringResource(R.string.l10n_settings_screen_working_13b7bfca))
                    error?.let { Text(stringResource(it), color = Palette.statusCritical) }
                }
                items(selection.conflicts) {
                    Text(stringResource(R.string.alpha_import_overlap, it.record, it.title), color = Palette.statusCritical)
                }
                items(review.parsed.warnings) {
                    Text(stringResource(R.string.alpha_import_warning, it.record, stringResource(it.problem.label())))
                }
                items(selection.add) {
                    Text(it.title, style = NoopType.headline)
                    Text(stringResource(R.string.alpha_import_review_row, it.localStart, it.setCount))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && selection.add.isNotEmpty(), onClick = onSave) {
                Text(stringResource(R.string.onboarding_import_label))
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text(stringResource(R.string.l10n_workouts_screen_cancel_77dfd213))
            }
        },
    )
}

private fun AlphaWorkoutCsv.Problem.label(): Int = when (this) {
    AlphaWorkoutCsv.Problem.WORKOUT -> R.string.alpha_import_bad_workout
    AlphaWorkoutCsv.Problem.TIME_ZONE -> R.string.alpha_import_bad_time
    AlphaWorkoutCsv.Problem.EXERCISE -> R.string.alpha_import_bad_exercise
    AlphaWorkoutCsv.Problem.COLUMNS -> R.string.alpha_import_bad_columns
    AlphaWorkoutCsv.Problem.SET -> R.string.alpha_import_bad_set
    AlphaWorkoutCsv.Problem.RECORD -> R.string.alpha_import_bad_record
    AlphaWorkoutCsv.Problem.EMPTY_WORKOUT -> R.string.alpha_import_empty_workout
}

@Composable
private fun AlphaWorkoutHistory(store: LiftWorkoutImportStore, initial: LiftImportSessionRow?, onDismiss: () -> Unit) {
    val history by remember(store) { store.history() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<LiftImportSessionRow?>(null) }
    var detail by remember { mutableStateOf<LiftWorkoutImportStore.Detail?>(null) }
    var detailLoading by remember { mutableStateOf(false) }
    var detailError by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(initial) {
        if (initial != null) {
            detailLoading = true
            try { detail = store.detail(initial.sessionId); selected = initial }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { detailError = true }
            finally { detailLoading = false }
        }
    }
    val workout = selected
    val sets = detail
    val grouped = remember(sets) { sets?.sets?.groupBy { it.importExerciseOrd }.orEmpty() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(workout?.title ?: stringResource(R.string.alpha_import_history)) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.55f),
                verticalArrangement = Arrangement.spacedBy(Metrics.space8),
            ) {
                item { Text(stringResource(R.string.alpha_import_source), style = NoopType.headline) }
                if (workout == null) {
                    if (detailLoading) item { Text(stringResource(R.string.l10n_settings_screen_working_13b7bfca)) }
                    if (detailError) item {
                        Text(stringResource(R.string.alpha_import_history_error), color = Palette.statusCritical)
                    }
                    if (history.isEmpty()) {
                        item { Text(stringResource(R.string.l10n_workouts_screen_no_workouts_yet_85a92042)) }
                    }
                    items(history, key = { it.sessionId }) { row ->
                        TextButton(enabled = !detailLoading, onClick = {
                            detailLoading = true
                            detailError = false
                            scope.launch {
                                try {
                                    detail = store.detail(row.sessionId)
                                    selected = row
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    detailError = true
                                } finally {
                                    detailLoading = false
                                }
                            }
                        }) {
                            Column {
                                Text(row.title)
                                Text(row.localStart)
                            }
                        }
                    }
                } else if (sets != null) {
                    item {
                        Text(stringResource(R.string.alpha_import_timestamp, workout.localStart, workout.zoneId))
                        sets.durationSeconds?.let {
                            Text(stringResource(R.string.alpha_import_duration, elapsedClock(it)))
                        }
                    }
                    items(sets.exercises, key = { it.ord }) { exercise ->
                        Text(exercise.heading, style = NoopType.headline)
                        exercise.note?.let { Text(it) }
                        for (set in grouped[exercise.ord].orEmpty()) {
                            val load = sets.loads[set.id]
                            val reps = set.reps ?: continue
                            Text(
                                if (load == null) stringResource(R.string.alpha_import_set, set.setIndex, reps)
                                else stringResource(R.string.alpha_import_loaded_set, set.setIndex, reps, load.valueText, load.unit)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = if (workout == null) onDismiss else ({ selected = null; detail = null })) {
                Text(stringResource(
                    if (workout == null) R.string.l10n_components_close_bbfa773e
                    else R.string.l10n_onboarding_screen_back_b52b36b7
                ))
            }
        },
    )
}
