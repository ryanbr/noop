package com.noop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.noop.R

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TodayNavigationActions(
    coachEnabled: Boolean,
    onCoach: () -> Unit,
    onInsights: () -> Unit,
    onMore: () -> Unit,
    showMore: Boolean = true,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
        verticalArrangement = Arrangement.spacedBy(Metrics.space8),
    ) {
        if (coachEnabled) {
            NoopButton(stringResource(R.string.nav_coach), kind = NoopButtonKind.Secondary, onClick = onCoach)
        }
        NoopButton(stringResource(R.string.nav_insights), kind = NoopButtonKind.Secondary, onClick = onInsights)
        if (showMore) NoopButton(stringResource(R.string.nav_more), kind = NoopButtonKind.Secondary, onClick = onMore)
    }
}

@Composable
internal fun HealthNavigationScreen(
    hydrationEnabled: Boolean,
    onSelect: (Destination) -> Unit,
) {
    ScreenScaffold(title = stringResource(R.string.nav_health)) {
        HealthEntry(Destination.Sleep, onSelect)
        HealthEntry(Destination.Stress, onSelect)
        if (hydrationEnabled) {
            HealthEntry(Destination.Hydration, onSelect)
        } else {
            DesignStateMessage(
                kind = DesignMessageKind.Empty,
                title = stringResource(R.string.nav_hydration),
                body = stringResource(R.string.nav_hydration_enable_in_settings),
                actionLabel = stringResource(R.string.nav_settings),
                onAction = { onSelect(Destination.Settings) },
            )
        }
        HealthEntry(Destination.VitalSigns, onSelect)
        HealthEntry(Destination.Health, onSelect, R.string.l10n_health_screen_health_monitor_c4abc3fc)
    }
}

@Composable
private fun HealthEntry(
    destination: Destination,
    onSelect: (Destination) -> Unit,
    titleRes: Int = destination.titleRes,
) {
    NoopButton(
        text = stringResource(titleRes),
        leadingIcon = destination.icon,
        kind = NoopButtonKind.Secondary,
        fullWidth = true,
        onClick = { onSelect(destination) },
    )
}
