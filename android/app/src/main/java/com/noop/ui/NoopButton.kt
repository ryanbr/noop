package com.noop.ui

import com.noop.R
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable

// MARK: - NoopButton — the unified button system (Design Reset, 2026-06-22)
//
// Compose port of StrandDesign/NoopButton.swift. One button, four kinds, no glow. Beauty comes
// from a crisp filled accent, honest surface fills, restrained spacing and a subtle press —
// never neon, bloom or a halo. Labels are sentence-case and wrap as needed, with the
// optional leading icon as one unit, and degrade gracefully under Reduce Motion (the press scale
// drops; only the dim remains).
//
// Primary and destructive action colors follow the active palette and appearance.
// Text on filled actions uses a high-contrast palette surface or text color.

/** The four button roles. Colour + emphasis differ; geometry is identical across all four. */
enum class NoopButtonKind {
    /** Filled user-selected accent, contrasting label — the one primary action on a screen. */
    Primary,
    /** Raised-surface fill, primary-text label, hairline edge — secondary actions. */
    Secondary,
    /** No fill, readable label for low-emphasis inline actions. */
    Tertiary,
    /** Filled critical (red), white label — destructive / irreversible actions. */
    Destructive,
}

// MARK: - Shared geometry (single source of truth for button shape)

private object NoopButtonMetrics {
    /** Pressed scale (subtle 0.97). Reduce Motion collapses this to 1 (dim only). */
    const val pressedScale = 0.97f
    /** Pressed dim — a slight opacity drop, applied in BOTH motion modes. */
    const val pressedOpacity = 0.82f
    /** Disabled dim. */
    const val disabledOpacity = 0.4f
}

/** Resolves a [NoopButtonKind] to its concrete fill / label / border tokens. */
private data class NoopButtonAppearance(
    val fill: Color?,     // null = no fill (tertiary)
    val label: Color,
    val border: Color?,   // null = no hairline edge
)

@Composable
private fun appearanceFor(kind: NoopButtonKind): NoopButtonAppearance = when (kind) {
    NoopButtonKind.Primary -> NoopButtonAppearance(
        fill = Palette.accent, label = Palette.textOnAccent, border = null,
    )
    NoopButtonKind.Secondary -> NoopButtonAppearance(
        fill = Palette.surfaceRaised, label = Palette.textPrimary, border = Palette.hairline,
    )
    NoopButtonKind.Tertiary -> NoopButtonAppearance(
        fill = null, label = Palette.textPrimary, border = null,
    )
    NoopButtonKind.Destructive -> NoopButtonAppearance(
        fill = Palette.criticalAction, label = Palette.statusCriticalText, border = null,
    )
}

// MARK: - NoopButton (the convenience view)

/**
 * The unified button. A sentence-case title, an optional leading icon, a [NoopButtonKind], an
 * optional [fullWidth], and an action. Crisp, flat, glow-free; subtle press; shared 48 dp target;
 * Reduce-Motion aware. Mirrors iOS `NoopButton`.
 *
 * ```
 * NoopButton(text = uiString(R.string.l10n_noop_button_save_changes_179359b3), leadingIcon = Icons.Filled.Check, kind = NoopButtonKind.Primary, fullWidth = true) {
 *     save()
 * }
 * ```
 *
 * @param text the sentence-case label.
 * @param leadingIcon optional leading icon, 8dp before the label.
 * @param kind the button role (default Primary).
 * @param fullWidth stretch to the available width.
 * @param enabled when false the button dims and ignores taps.
 * @param onClick the tap action.
 */
@Composable
fun NoopButton(
    text: String,
    leadingIcon: ImageVector? = null,
    kind: NoopButtonKind = NoopButtonKind.Primary,
    fullWidth: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val reduced = rememberReduceMotion()
    val appearance = appearanceFor(kind)

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()

    // Reduce Motion: no scale, dim only. Otherwise subtle scale + dim. Pressed dim applies in both.
    val targetScale = if (pressed && !reduced) NoopButtonMetrics.pressedScale else 1f
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = if (reduced) tween(0) else NoopMotion.value(),
        label = uiString(R.string.l10n_noop_button_noopbutton_scale_1bee88be),
    )
    val opacity = when {
        !enabled -> NoopButtonMetrics.disabledOpacity
        pressed -> NoopButtonMetrics.pressedOpacity
        else -> 1f
    }

    val shape = RoundedCornerShape(Metrics.actionRadius)

    var box = modifier
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .alpha(opacity)
        .let { if (fullWidth) it.fillMaxWidth() else it }
        .sizeIn(minWidth = Metrics.minTouchTarget, minHeight = Metrics.minTouchTarget)
        .clip(shape)

    if (appearance.fill != null) box = box.background(appearance.fill, shape)
    val borderColor = if (focused) appearance.label else appearance.border
    if (borderColor != null) {
        box = box.border(BorderStroke(if (focused) Metrics.space2 else Metrics.divider, borderColor), shape)
    }

    box = box
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
        )
        .padding(horizontal = Metrics.space18)

    Row(
        modifier = box,
        horizontalArrangement = Arrangement.spacedBy(
            Metrics.space8, Alignment.CenterHorizontally,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null, // the text labels the button
                tint = appearance.label,
                modifier = Modifier.height(Metrics.iconSmall),
            )
        }
        Text(
            text = text,
            style = NoopType.headline.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = Metrics.actionTracking,
            ),
            color = appearance.label,
        )
    }
}

/**
 * The "an export is running" row: spinner plus a short status word, shown under a button that is
 * disabled while its work is in flight.
 *
 * Five call sites across Settings and Test Centre had this block copied verbatim, down to the 18.dp and
 * the 2.dp stroke, so a change to how a busy export reads meant editing it five times and the copies
 * could drift. The update-checker's inline spinner is deliberately NOT folded in here: it is a different
 * size, sits inside its button rather than under it, and says "Checking…".
 */
@Composable
fun NoopBusyRow() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CircularProgressIndicator(
            color = Palette.accent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(18.dp),
        )
        Text(uiString(R.string.l10n_settings_screen_working_13b7bfca), style = NoopType.footnote, color = Palette.textSecondary)
    }
}
