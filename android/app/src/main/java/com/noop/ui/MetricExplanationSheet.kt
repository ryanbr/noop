package com.noop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.noop.R
import kotlinx.coroutines.flow.first

@Stable
internal class MetricExplanationState {
    internal data class Selection(
        val metric: MetricId,
        val context: MetricExplanationContext,
        val opener: FocusRequester,
    )

    var selection by mutableStateOf<Selection?>(null)
        private set
    var restoreFocusTo by mutableStateOf<FocusRequester?>(null)
        private set

    fun open(metric: MetricId, context: MetricExplanationContext, opener: FocusRequester) {
        restoreFocusTo = null
        selection = Selection(metric, context, opener)
    }

    fun dismiss() {
        restoreFocusTo = selection?.opener ?: return
        selection = null
    }

    fun focusRestored() {
        restoreFocusTo = null
    }
}

@Composable
internal fun rememberMetricExplanationState(): MetricExplanationState =
    remember { MetricExplanationState() }

@Composable
internal fun MetricExplanationAction(
    metric: MetricId,
    context: MetricExplanationContext,
    state: MetricExplanationState,
    modifier: Modifier = Modifier,
) {
    val opener = remember { FocusRequester() }
    val name = context.title?.resolve() ?: stringResource(MetricExplanationRegistry[metric].name)
    IconButton(
        onClick = { state.open(metric, context, opener) },
        modifier = modifier
            .sizeIn(minWidth = Metrics.minTouchTarget, minHeight = Metrics.minTouchTarget)
            .focusRequester(opener),
    ) {
        Icon(
            Icons.Outlined.Info,
            contentDescription = stringResource(R.string.metric_explanation_about, name),
            tint = Palette.textSecondary,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MetricExplanationSheet(
    state: MetricExplanationState,
    fallbackFocus: FocusRequester? = null,
) {
    val restoreFocusTo = state.restoreFocusTo
    val hostWindow = LocalWindowInfo.current
    LaunchedEffect(restoreFocusTo, hostWindow) {
        if (restoreFocusTo != null) {
            // The modal has its own Android window. Wait until it gives focus back to the host.
            snapshotFlow { hostWindow.isWindowFocused }.first { it }
            if (restoreFocusTo !== state.restoreFocusTo) return@LaunchedEffect
            // A lazy item can leave composition while its explanation is open.
            if (runCatching { restoreFocusTo.requestFocus() }.isFailure) {
                runCatching { fallbackFocus?.requestFocus() }
            }
            state.focusRestored()
        }
    }

    val selection = state.selection ?: return
    val entry = MetricExplanationRegistry[selection.metric]
    val context = selection.context
    val closeFocus = remember { FocusRequester() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = state::dismiss,
        sheetState = sheetState,
        containerColor = Palette.surfaceRaised,
        contentColor = Palette.textPrimary,
    ) {
        Column(
            Modifier.weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Metrics.space24, vertical = Metrics.space16),
            verticalArrangement = Arrangement.spacedBy(Metrics.space12),
        ) {
            Text(
                context.title?.resolve() ?: stringResource(entry.name),
                Modifier.semantics { heading() },
                style = NoopType.headline,
            )
            Text(stringResource(entry.meaning), style = NoopType.body)

            val unit = context.unit?.resolve() ?: stringResource(entry.unit)
            val reading = context.value.takeIf { context.availability == MetricAvailability.Available }
            reading?.let {
                ExplanationSection(stringResource(R.string.metric_explanation_reading), it.resolve())
            }
            ExplanationSection(stringResource(R.string.metric_explanation_scale), unit)
            context.availability.label?.let { Text(stringResource(it), style = NoopType.body) }
            if (context.stale) Text(stringResource(R.string.metric_explanation_stale), style = NoopType.body)
            if (context.demo) Text(stringResource(R.string.metric_explanation_demo), style = NoopType.body)

            context.period?.let {
                ExplanationSection(stringResource(R.string.metric_explanation_period), it.resolve())
            }
            ExplanationSection(
                stringResource(R.string.metric_explanation_source),
                context.source?.resolve() ?: stringResource(R.string.metric_explanation_unknown_source),
            )
            context.sourceAccessNote?.let { Text(it.resolve(), style = NoopType.body) }
            ExplanationSection(
                stringResource(R.string.metric_explanation_method),
                context.methodDetail?.resolve()
                    ?: stringResource(context.evidenceFor(selection.metric)?.detail ?: R.string.metric_explanation_unknown_method),
                qualifier = context.methodFor(selection.metric)?.let { stringResource(it.label) },
            )
            ExplanationSection(
                stringResource(R.string.metric_explanation_direction),
                stringResource(entry.interpretation),
                qualifier = stringResource(entry.direction.label),
            )
            ExplanationSection(
                stringResource(R.string.metric_explanation_baseline),
                context.baseline?.resolve() ?: stringResource(R.string.metric_explanation_unknown_baseline),
            )
            ExplanationSection(
                stringResource(R.string.metric_explanation_limits),
                context.limitation?.resolve() ?: stringResource(entry.limitation),
            )
        }
        NoopButton(
            text = stringResource(R.string.metric_explanation_close),
            fullWidth = true,
            modifier = Modifier.padding(horizontal = Metrics.space24, vertical = Metrics.space16)
                .focusRequester(closeFocus),
            onClick = state::dismiss,
        )
        val sheetWindow = LocalWindowInfo.current
        LaunchedEffect(closeFocus, sheetWindow) {
            snapshotFlow { sheetWindow.isWindowFocused }.first { it }
            closeFocus.requestFocus()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MetricReadingDetail(
    metric: MetricId,
    context: MetricExplanationContext,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Palette.surfaceRaised) {
        val explanation = rememberMetricExplanationState()
        Column(Modifier.fillMaxWidth().padding(Metrics.space24)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    context.title?.resolve() ?: stringResource(MetricExplanationRegistry[metric].name),
                    Modifier.weight(1f), style = NoopType.title2, color = Palette.textPrimary,
                )
                MetricExplanationAction(metric, context, explanation)
            }
            context.value?.let { Text(it.resolve(), style = NoopType.chartValue, color = Palette.textPrimary) }
            context.period?.let { Text(it.resolve(), style = NoopType.footnote, color = Palette.textSecondary) }
            context.availability.label?.let {
                Text(stringResource(it), style = NoopType.body, color = Palette.textSecondary)
            }
        }
        MetricExplanationSheet(explanation)
    }
}

@Composable
private fun ExplanationSection(title: String, text: String, qualifier: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
        Text(title, Modifier.semantics { heading() }, style = NoopType.subhead)
        qualifier?.let { Text(it, style = NoopType.body) }
        Text(text, style = NoopType.body, color = Palette.textSecondary)
    }
}

@Composable
internal fun DisplayText.resolve(): String = when (this) {
    is DisplayText.Resource -> stringResource(id, *args.toTypedArray())
    is DisplayText.Dynamic -> value
}
