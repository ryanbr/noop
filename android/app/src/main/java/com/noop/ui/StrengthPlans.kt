package com.noop.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.R
import com.noop.data.LiftPlanRow
import com.noop.data.LiftPlanStore
import com.noop.data.LiftProgramRow
import com.noop.data.LiftSessionRow
import com.noop.data.LiftSetEntity
import com.noop.data.WhoopDatabase
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.flowOf

private sealed interface PlanPage {
    data object Home : PlanPage
    data class Plan(val id: String) : PlanPage
    data object EditTemplate : PlanPage
    data object Active : PlanPage
    data object History : PlanPage
    data class Completed(val row: LiftSessionRow) : PlanPage
}

private data class TemplateEdit(
    val planId: String,
    val id: String?,
    val name: String,
    val targets: List<LiftPlanStore.Target>,
)

private data class TargetPrompt(val index: Int?, val target: LiftPlanStore.Target?, val names: List<String>)
private data class ActualPrompt(val exercise: String, val index: Int?, val saved: LiftSetEntity? = null)
private data class Confirmation(val title: Int, val action: suspend () -> Unit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StrengthPlansAction() {
    val context = LocalContext.current.applicationContext
    val store = remember(context) {
        LiftPlanStore(WhoopDatabase.get(context), context.getSharedPreferences("noop-strength-draft", Context.MODE_PRIVATE))
    }
    val plans by remember(store) { store.plans() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var open by remember { mutableStateOf(false) }
    var initialPage by remember { mutableStateOf<PlanPage>(PlanPage.Home) }
    val first = plans.firstOrNull()
    val programs by remember(store, first?.id) { first?.let { store.templates(it.id) } ?: flowOf(emptyList()) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val next = programs.firstOrNull()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<LiftPlanStore.Draft?>(null) }
    var ready by remember { mutableStateOf(false) }
    var exerciseCount by remember(next?.id, next?.updatedAt) { mutableStateOf<Int?>(null) }
    LaunchedEffect(next?.id, next?.updatedAt) {
        if (next != null) try { exerciseCount = store.targets(next.id).size }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = true }
    }
    LaunchedEffect(open) {
        if (!open) try { active = store.activeDraft(); ready = true; error = false }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = true }
    }
    NoopCard(padding = Metrics.space12) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            Overline(stringResource(R.string.lift_plans_title), color = Palette.accent)
            (active?.name ?: first?.name)?.let { Text(it, style = NoopType.headline, color = Palette.textPrimary) }
            if (active == null && next != null) {
                Text(exerciseCount?.let { stringResource(R.string.lift_plans_template_count, next.name, it) } ?: next.name,
                    style = NoopType.body, color = Palette.textSecondary)
            }
            if (error) Text(stringResource(R.string.lift_plans_error), color = Palette.statusCritical)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Metrics.space8), verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
            NoopButton(
                text = when {
                    active != null -> stringResource(R.string.lift_plans_resume)
                    next != null -> stringResource(R.string.lift_plans_start_named, next.name)
                    first != null -> stringResource(R.string.lift_plans_add_template)
                    else -> stringResource(R.string.lift_plans_title)
                },
                enabled = !busy && (ready || error),
                kind = NoopButtonKind.Primary,
                onClick = {
                    if (active != null) { initialPage = PlanPage.Active; open = true }
                    else if (first != null && next != null) {
                        busy = true
                        error = false
                        scope.launch {
                            try {
                                active = store.activeDraft() ?: store.start(first.id, next.id)
                                initialPage = PlanPage.Active
                                open = true
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { error = true }
                            finally { busy = false }
                        }
                    } else { initialPage = first?.let { PlanPage.Plan(it.id) } ?: PlanPage.Home; open = true }
                },
            )
            if (first != null || active != null) NoopButton(text = stringResource(R.string.workout_plans_short), kind = NoopButtonKind.Secondary,
                enabled = !busy, onClick = { initialPage = PlanPage.Home; open = true })
            }
        }
    }
    if (open) StrengthPlansDialog(store, initialPage) { open = false }
}

@Composable
internal fun StrengthHistorySection() {
    val context = LocalContext.current.applicationContext
    val store = remember(context) {
        LiftPlanStore(WhoopDatabase.get(context), context.getSharedPreferences("noop-strength-draft", Context.MODE_PRIVATE))
    }
    val sessions by remember(store) { store.completed() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var selected by remember { mutableStateOf<PlanPage?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        if (sessions.isEmpty()) Text(stringResource(R.string.lift_plans_empty), color = Palette.textSecondary)
        sessions.take(3).forEach { row ->
            NoopCard(padding = Metrics.space12) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                        Text(row.programName ?: row.sport, style = NoopType.headline, color = Palette.textPrimary)
                        Text(formatPlanTime(row.startTs), style = NoopType.footnote, color = Palette.textSecondary)
                        Text(stringResource(R.string.lift_plans_local_source), style = NoopType.footnote, color = Palette.textSecondary)
                    }
                    TextButton(onClick = { selected = PlanPage.Completed(row) }) { Text(stringResource(R.string.lift_plans_view_sets)) }
                }
            }
        }
        NoopButton(text = stringResource(R.string.lift_plans_completed), kind = NoopButtonKind.Secondary,
            fullWidth = true, onClick = { selected = PlanPage.History })
    }
    selected?.let { StrengthPlansDialog(store, it) { selected = null } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StrengthPlansDialog(store: LiftPlanStore, initialPage: PlanPage, onClose: () -> Unit) {
    val plans by remember(store) { store.plans() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<PlanPage>(initialPage) }
    var draft by remember { mutableStateOf<LiftPlanStore.Draft?>(null) }
    var templateEdit by remember { mutableStateOf<TemplateEdit?>(null) }
    var editingPlan by remember { mutableStateOf(false) }
    var planToRename by remember { mutableStateOf<LiftPlanRow?>(null) }
    var targetPrompt by remember { mutableStateOf<TargetPrompt?>(null) }
    var actualPrompt by remember { mutableStateOf<ActualPrompt?>(null) }
    var completedSets by remember { mutableStateOf<List<LiftSetEntity>>(emptyList()) }
    var confirmation by remember { mutableStateOf<Confirmation?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = false
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = true
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(store) {
        if (initialPage is PlanPage.Completed) run { completedSets = store.actualSets(initialPage.row.id) }
        else run { draft = store.activeDraft() }
    }

    fun openComplete(row: LiftSessionRow) {
        run {
            completedSets = store.actualSets(row.id)
            page = PlanPage.Completed(row)
        }
    }

    fun editTemplate(planId: String, program: LiftProgramRow?) {
        run {
            templateEdit = TemplateEdit(planId, program?.id, program?.name.orEmpty(),
                program?.let { store.targets(it.id) }.orEmpty())
            page = PlanPage.EditTemplate
        }
    }

    fun back() {
        if (busy) return
        error = false
        page = when (page) {
            PlanPage.Home -> { onClose(); return }
            PlanPage.History -> {
                if (initialPage == PlanPage.History || initialPage is PlanPage.Completed) { onClose(); return }
                PlanPage.Home
            }
            PlanPage.Active, is PlanPage.Plan -> PlanPage.Home
            is PlanPage.Completed -> PlanPage.History
            PlanPage.EditTemplate -> PlanPage.Plan(checkNotNull(templateEdit).planId)
        }
    }

    val shown = page
    val currentPlan = (shown as? PlanPage.Plan)?.let { plan -> plans.firstOrNull { it.id == plan.id } }
    val currentDraft = draft
    val edit = templateEdit
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Palette.surfaceBase).statusBarsPadding().navigationBarsPadding().padding(Metrics.space16), verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Text(when (shown) {
                PlanPage.Home -> stringResource(R.string.lift_plans_title)
                is PlanPage.Plan -> currentPlan?.name ?: stringResource(R.string.lift_plans_title)
                PlanPage.EditTemplate -> stringResource(R.string.lift_plans_template)
                PlanPage.Active -> currentDraft?.name.orEmpty()
                PlanPage.History -> stringResource(R.string.lift_plans_completed)
                is PlanPage.Completed -> shown.row.programName.orEmpty()
            }, style = NoopType.title1, color = Palette.textPrimary)
            val scroll = remember(shown) { androidx.compose.foundation.ScrollState(0) }
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(Metrics.space8),
            ) {
                if (error) Text(stringResource(R.string.lift_plans_error), color = Palette.statusCritical)
                if (busy) Text(stringResource(R.string.l10n_settings_screen_working_13b7bfca))
                if (currentDraft != null && (shown == PlanPage.Home || shown is PlanPage.Plan)) {
                    PlanAction(R.string.lift_plans_resume, !busy) { page = PlanPage.Active }
                }
                when (shown) {
                    PlanPage.Home -> {
                        PlanAction(R.string.lift_plans_new, !busy) { planToRename = null; editingPlan = true }
                        PlanAction(R.string.lift_plans_completed, !busy) { page = PlanPage.History }
                        for (row in plans) {
                            val templates by remember(store, row.id) { store.templates(row.id) }.collectAsStateWithLifecycle(initialValue = emptyList())
                            NoopCard(padding = Metrics.space12) {
                                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                                    Text(row.name, style = NoopType.headline, color = Palette.textPrimary)
                                    templates.forEach { Text(it.name, color = Palette.textSecondary, style = NoopType.body) }
                                    TextButton(enabled = !busy, onClick = { page = PlanPage.Plan(row.id) }) { Text(stringResource(R.string.workout_plans_short)) }
                                }
                            }
                        }
                    }
                    is PlanPage.Plan -> {
                        val programs by remember(store, shown.id) { store.templates(shown.id) }
                            .collectAsStateWithLifecycle(initialValue = emptyList())
                        if (currentPlan != null) {
                            PlanAction(R.string.lift_plans_add_template, !busy) { editTemplate(shown.id, null) }
                            Row {
                                PlanAction(R.string.l10n_devices_screen_rename_d3f4cb89, !busy) {
                                    planToRename = currentPlan
                                    editingPlan = true
                                }
                                PlanAction(R.string.l10n_workouts_screen_delete_f6fdbe48, !busy) {
                                    confirmation = Confirmation(R.string.lift_plans_delete_confirm) {
                                        store.deletePlan(shown.id)
                                        page = PlanPage.Home
                                    }
                                }
                            }
                            programs.forEachIndexed { index, program ->
                                NoopCard(padding = Metrics.space12) { Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                                Text(program.name, style = NoopType.headline)
                                var count by remember(program.id, program.updatedAt) { mutableStateOf<Int?>(null) }
                                LaunchedEffect(program.id, program.updatedAt) {
                                    try { count = store.targets(program.id).size }
                                    catch (cancelled: CancellationException) { throw cancelled }
                                    catch (_: Exception) { error = true }
                                }
                                count?.let { Text(stringResource(R.string.lift_plans_exercise_count, it), color = Palette.textSecondary) }
                                FlowRow {
                                    PlanMoveButtons(program.name, index, programs.size, !busy) { step ->
                                        run { store.moveTemplate(shown.id, program.id, step) }
                                    }
                                    PlanAction(R.string.l10n_today_screen_edit_5301648d, !busy) {
                                        editTemplate(shown.id, program)
                                    }
                                    PlanAction(R.string.lift_plans_remove, !busy) {
                                        confirmation = Confirmation(R.string.lift_plans_remove_confirm) {
                                            store.removeTemplate(shown.id, program.id)
                                        }
                                    }
                                }
                                NoopButton(text = stringResource(R.string.lift_plans_start_named, program.name),
                                    enabled = !busy && currentDraft == null, fullWidth = true, onClick = {
                                        run { draft = store.start(shown.id, program.id); page = PlanPage.Active }
                                    })
                                } }
                            }
                        }
                    }
                    PlanPage.EditTemplate -> if (edit != null) {
                        PlanField(edit.name, { templateEdit = edit.copy(name = it) }, R.string.lift_plans_template)
                        edit.targets.forEachIndexed { index, target ->
                            NoopCard(padding = Metrics.space12) { Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                            TargetDescription(target)
                            FlowRow {
                                PlanMoveButtons(target.exercise, index, edit.targets.size, !busy) { step ->
                                    val reordered = edit.targets.toMutableList()
                                    reordered.add(index + step, reordered.removeAt(index))
                                    templateEdit = edit.copy(targets = reordered)
                                }
                                PlanAction(R.string.l10n_today_screen_edit_5301648d, !busy) {
                                    run { targetPrompt = TargetPrompt(index, target, store.exerciseNames()) }
                                }
                                PlanAction(R.string.lift_plans_remove, !busy) {
                                    templateEdit = edit.copy(targets = edit.targets.filterIndexed { i, _ -> i != index })
                                }
                            }
                            } }
                        }
                        PlanAction(R.string.lift_plans_add_exercise, !busy) {
                            run { targetPrompt = TargetPrompt(null, null, store.exerciseNames()) }
                        }
                    }
                    PlanPage.Active -> if (currentDraft != null) {
                        Text(stringResource(R.string.lift_plans_progress, currentDraft.targets.indices.sumOf { index -> minOf(currentDraft.targets[index].sets, currentDraft.actual.count { it.exercise == index }) }, currentDraft.targets.sumOf { it.sets }),
                            style = NoopType.headline, color = Palette.accent)
                        var selectedExercise by remember(currentDraft.id) { mutableStateOf(0) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                            currentDraft.targets.forEachIndexed { index, target ->
                                NoopButton(text = target.exercise, kind = if (selectedExercise == index) NoopButtonKind.Primary else NoopButtonKind.Secondary,
                                    modifier = Modifier.semantics { selected = selectedExercise == index },
                                    onClick = { selectedExercise = index })
                            }
                        }
                        currentDraft.targets.forEachIndexed { index, target ->
                            if (index != selectedExercise) return@forEachIndexed
                            NoopCard(padding = Metrics.space12) { Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                            TargetDescription(target)
                            val performed = currentDraft.actual.filter { it.exercise == index }
                            Text(stringResource(R.string.lift_plans_progress, minOf(performed.size, target.sets), target.sets), color = Palette.textSecondary)
                            performed.forEachIndexed { set, actual ->
                                ActualDescription(set + 1, actual.reps, actual.kg)
                            }
                            if (performed.size < target.sets) Text(stringResource(R.string.lift_plans_pending, target.sets - performed.size),
                                style = NoopType.footnote, color = Palette.textSecondary)
                            NoopButton(text = stringResource(R.string.lift_plans_log_set), enabled = !busy,
                                fullWidth = true, onClick = { actualPrompt = ActualPrompt(target.exercise, index) })
                            } }
                        }
                        PlanAction(R.string.lift_plans_discard, !busy) {
                            confirmation = Confirmation(R.string.lift_plans_discard_confirm) {
                                store.discard(currentDraft.id)
                                draft = null
                                page = PlanPage.Home
                            }
                        }
                    }
                    PlanPage.History -> {
                        val sessions by remember(store) { store.completed() }
                            .collectAsStateWithLifecycle(initialValue = emptyList())
                        if (sessions.isEmpty()) Text(stringResource(R.string.l10n_workouts_screen_no_workouts_yet_85a92042))
                        for (row in sessions) {
                            TextButton(enabled = !busy, onClick = { openComplete(row) }) {
                                Column {
                                    Text(row.programName.orEmpty(), style = NoopType.headline)
                                    Text(formatPlanTime(row.startTs))
                                }
                            }
                        }
                    }
                    is PlanPage.Completed -> {
                        Text(formatPlanTime(shown.row.startTs))
                        Text(stringResource(R.string.lift_plans_local_source), color = Palette.textSecondary)
                        if (!busy && !error) Text(stringResource(R.string.lift_plans_saved_sets, completedSets.size), color = Palette.textSecondary)
                        shown.row.endTs?.let { Text(stringResource(R.string.alpha_import_duration, elapsedClock(it - shown.row.startTs)), color = Palette.textSecondary) }
                        completedSets.forEach { set ->
                            NoopCard(padding = Metrics.space12) {
                                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                                    Text(set.exercise, style = NoopType.headline, color = Palette.textPrimary)
                                    set.reps?.let { reps ->
                                        ActualDescription(set.setIndex, reps, set.weightKg)
                                        PlanAction(R.string.l10n_today_screen_edit_5301648d, !busy) {
                                            actualPrompt = ActualPrompt(set.exercise, null, set)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            when {
                shown == PlanPage.EditTemplate && edit != null -> {
                    NoopButton(text = stringResource(R.string.l10n_devices_screen_save_efc007a3),
                        enabled = !busy && edit.name.isNotBlank() && edit.targets.isNotEmpty(), onClick = {
                        run {
                            store.saveTemplate(edit.planId, edit.id, edit.name, edit.targets)
                            page = PlanPage.Plan(edit.planId)
                        }
                    })
                }
                shown == PlanPage.Active && currentDraft != null -> {
                    NoopButton(text = stringResource(R.string.lift_plans_finish), enabled = !busy && currentDraft.actual.isNotEmpty(), onClick = {
                        confirmation = Confirmation(R.string.lift_plans_finish_confirm) {
                            val row = store.finish(currentDraft.id)
                            draft = null
                            page = PlanPage.History
                            completedSets = store.actualSets(row.id)
                            page = PlanPage.Completed(row)
                        }
                    })
                }
                else -> PlanAction(
                    if (shown == PlanPage.Home) R.string.l10n_components_close_bbfa773e
                    else R.string.l10n_onboarding_screen_back_b52b36b7, !busy, ::back
                )
            }
            if (shown == PlanPage.EditTemplate || shown == PlanPage.Active) {
                PlanAction(R.string.l10n_onboarding_screen_back_b52b36b7, !busy, ::back)
            }
        }
        }
    }

    if (editingPlan) {
        var name by remember { mutableStateOf(planToRename?.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { if (!busy) editingPlan = false },
            title = { Text(stringResource(R.string.lift_plans_name)) },
            text = {
                Column {
                    PlanField(name, { name = it }, R.string.lift_plans_name)
                    if (error) Text(stringResource(R.string.lift_plans_error), color = Palette.statusCritical)
                }
            },
            confirmButton = {
                PlanAction(R.string.l10n_devices_screen_save_efc007a3, !busy && name.isNotBlank()) {
                    val id = planToRename?.id
                    run {
                        val saved = store.savePlan(id, name)
                        editingPlan = false
                        page = PlanPage.Plan(saved)
                    }
                }
            },
            dismissButton = {
                PlanAction(R.string.l10n_workouts_screen_cancel_77dfd213, !busy) { editingPlan = false }
            },
        )
    }

    targetPrompt?.let { prompt ->
        TargetEditor(prompt, { targetPrompt = null }) { saved ->
            val previous = checkNotNull(templateEdit)
            val targets = previous.targets.toMutableList()
            if (prompt.index == null) targets += saved else targets[prompt.index] = saved
            templateEdit = previous.copy(targets = targets)
            targetPrompt = null
        }
    }

    actualPrompt?.let { prompt ->
        ActualEditor(prompt, { actualPrompt = null }) { reps, kg ->
            actualPrompt = null
            run {
                val saved = prompt.saved
                if (saved != null) {
                    store.editActual(saved.id, reps, kg)
                    completedSets = store.actualSets(saved.sessionId)
                } else {
                    val active = checkNotNull(draft)
                    draft = store.log(active.id, LiftPlanStore.Actual(checkNotNull(prompt.index), reps, kg))
                }
            }
        }
    }

    confirmation?.let { pending ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(stringResource(pending.title)) },
            confirmButton = {
                PlanAction(R.string.lift_plans_confirm, !busy) {
                    confirmation = null
                    run(pending.action)
                }
            },
            dismissButton = {
                PlanAction(R.string.l10n_workouts_screen_cancel_77dfd213, !busy) { confirmation = null }
            },
        )
    }
}

@Composable
private fun PlanAction(label: Int, enabled: Boolean = true, action: () -> Unit) {
    TextButton(onClick = action, enabled = enabled) { Text(stringResource(label)) }
}

@Composable
private fun PlanMoveButtons(name: String, index: Int, size: Int, enabled: Boolean, move: (Int) -> Unit) {
    IconButton(onClick = { move(-1) }, enabled = enabled && index > 0) {
        Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.lift_plans_up, name))
    }
    IconButton(onClick = { move(1) }, enabled = enabled && index < size - 1) {
        Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.lift_plans_down, name))
    }
}

@Composable
private fun PlanField(value: String, edit: (String) -> Unit, label: Int, keyboard: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(
        value, edit, modifier = Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(stringResource(label)) }, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
    )
}

@Composable
private fun TargetDescription(target: LiftPlanStore.Target) {
    Text(target.exercise, style = NoopType.headline)
    val reps = if (target.low == target.high) target.low.toString() else "${target.low}–${target.high}"
    Text(stringResource(R.string.lift_plans_target_summary, target.sets, reps))
    target.kg?.let { Text(stringResource(R.string.lift_plans_kg_value, formatPlanWeight(it))) }
    target.rest?.let { Text(stringResource(R.string.lift_plans_rest_value, it)) }
}

@Composable
private fun ActualDescription(set: Int, reps: Int, kg: Double?) {
    Text(if (kg == null) stringResource(R.string.alpha_import_set, set, reps)
        else stringResource(R.string.alpha_import_loaded_set, set, reps, formatPlanWeight(kg), "kg"))
}

@Composable
private fun TargetEditor(prompt: TargetPrompt, cancel: () -> Unit, save: (LiftPlanStore.Target) -> Unit) {
    val current = prompt.target
    var name by remember { mutableStateOf(current?.exercise.orEmpty()) }
    var sets by remember { mutableStateOf(current?.sets?.toString().orEmpty()) }
    var low by remember { mutableStateOf(current?.low?.toString().orEmpty()) }
    var high by remember { mutableStateOf(current?.high?.takeIf { it != current.low }?.toString().orEmpty()) }
    var kg by remember { mutableStateOf(current?.kg?.let(::formatPlanWeight).orEmpty()) }
    var rest by remember { mutableStateOf(current?.rest?.toString().orEmpty()) }
    val parsed = runCatching {
        LiftPlanStore.Target(name.trim(), sets.trim().toInt(), low.trim().toInt(),
            high.trim().takeIf(String::isNotEmpty)?.toInt() ?: low.trim().toInt(),
            optionalKg(kg), rest.trim().takeIf(String::isNotEmpty)?.toInt())
    }.getOrNull()
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(stringResource(R.string.lift_plans_exercise)) },
        text = {
            Column(
                Modifier.fillMaxHeight(0.55f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Metrics.space8),
            ) {
                PlanField(name, { name = it }, R.string.lift_plans_exercise)
                prompt.names.filter { it != name && it.contains(name.trim(), ignoreCase = true) }.take(4).forEach {
                    TextButton(onClick = { name = it }) { Text(it) }
                }
                PlanField(sets, { sets = it }, R.string.lift_plans_sets, KeyboardType.Number)
                PlanField(low, { low = it }, R.string.lift_plans_reps_low, KeyboardType.Number)
                PlanField(high, { high = it }, R.string.lift_plans_reps_high, KeyboardType.Number)
                PlanField(kg, { kg = it }, R.string.lift_plans_weight, KeyboardType.Decimal)
                PlanField(rest, { rest = it }, R.string.lift_plans_rest, KeyboardType.Number)
            }
        },
        confirmButton = {
            PlanAction(R.string.l10n_devices_screen_save_efc007a3, parsed != null) { parsed?.let(save) }
        },
        dismissButton = { PlanAction(R.string.l10n_workouts_screen_cancel_77dfd213, action = cancel) },
    )
}

@Composable
private fun ActualEditor(prompt: ActualPrompt, cancel: () -> Unit, save: (Int, Double?) -> Unit) {
    var reps by remember { mutableStateOf(prompt.saved?.reps?.toString().orEmpty()) }
    var kg by remember { mutableStateOf(prompt.saved?.weightKg?.let(::formatPlanWeight).orEmpty()) }
    val parsed = runCatching { LiftPlanStore.Actual(0, reps.trim().toInt(), optionalKg(kg)) }.getOrNull()
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(prompt.exercise) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                PlanField(reps, { reps = it }, R.string.lift_plans_actual_reps, KeyboardType.Number)
                PlanField(kg, { kg = it }, R.string.lift_plans_weight, KeyboardType.Decimal)
            }
        },
        confirmButton = {
            PlanAction(R.string.l10n_devices_screen_save_efc007a3, parsed != null) {
                parsed?.let { save(it.reps, it.kg) }
            }
        },
        dismissButton = { PlanAction(R.string.l10n_workouts_screen_cancel_77dfd213, action = cancel) },
    )
}

private fun optionalKg(text: String): Double? =
    text.trim().takeIf(String::isNotEmpty)?.replace(',', '.')?.toDouble()

private fun formatPlanWeight(value: Double): String =
    java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

private fun formatPlanTime(seconds: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(seconds))
