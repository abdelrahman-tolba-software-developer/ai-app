package com.bonsai.chat.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bonsai.chat.chat.ToolStep
import com.bonsai.chat.chat.ToolStepOutcome
import com.bonsai.chat.chat.summaryLabel
import com.bonsai.chat.ui.common.VoiceWave
import com.bonsai.chat.ui.theme.CheckIcon
import com.bonsai.chat.ui.theme.ChevronIcon
import com.bonsai.chat.ui.theme.CloseIcon
import com.bonsai.chat.ui.theme.LumiType
import com.bonsai.chat.ui.theme.Motion
import com.bonsai.chat.ui.theme.RetryIcon
import com.bonsai.chat.ui.theme.SendIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.ShieldLockIcon
import com.bonsai.chat.ui.theme.SignalIcon
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.TuneIcon
import com.bonsai.chat.ui.theme.WarningIcon
import com.bonsai.chat.ui.theme.statusColors
import com.bonsai.chat.ui.theme.tabular

/**
 * Agent work for one turn as a single collapsed chip — "Loaded model · Read 3
 * pages" — that expands on tap into one row per step with its detail in
 * mono-sm (the design's "local transparency" rule: show what actually ran).
 *
 * Every row renders the step's [ToolStep.renderedOutcome], so the honest
 * distinctions the outcome model makes survive all the way to the pixel: a
 * hand-off ([ToolStepOutcome.LAUNCHED], [ToolStepOutcome.UNVERIFIABLE]) never
 * wears the green check reserved for [ToolStepOutcome.VERIFIED], and a
 * user-declined step ([ToolStepOutcome.SKIPPED]) never looks like a
 * [ToolStepOutcome.FAILED] one. The collapsed pill rolls the strip up to a
 * single glyph by the same rule — see [rollupOutcome].
 */
@Composable
fun ToolStepChips(
    steps: List<ToolStep>,
    modifier: Modifier = Modifier,
    /** Stable key so the expanded state survives list recycling. */
    stateKey: String = "",
) {
    if (steps.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    var expanded by rememberSaveable(stateKey) { mutableStateOf(false) }
    val rollup = steps.rollupOutcome()
    val alarmed = rollup == ToolStepOutcome.FAILED ||
        rollup == ToolStepOutcome.UNKNOWN ||
        rollup == ToolStepOutcome.AWAITING_USER

    Column(modifier.padding(vertical = Spacing.xs)) {
        Surface(
            onClick = { expanded = !expanded },
            shape = Shapes.pill,
            color = if (alarmed) status.warningContainer else scheme.surfaceContainerLow,
            contentColor = if (alarmed) status.onWarningContainer else scheme.onSurface,
            border = BorderStroke(1.dp, scheme.outlineVariant),
            // Merge the icon, the summary label and the chevron into one
            // accessibility node, so a screen reader announces the chip as a
            // single tappable "agent work" control rather than an unlabeled icon.
            modifier = Modifier.semantics(mergeDescendants = true) {},
        ) {
            Row(
                Modifier.padding(horizontal = Spacing.md, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                StepGlyph(rollup, size = 13.dp)
                Text(
                    steps.summaryLabel(),
                    // Counts live inside these labels ("Read 3 pages"), and the chip
                    // re-renders as each step lands — the digits must hold width.
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                ChevronIcon(
                    size = 13.dp,
                    angle = if (expanded) 90f else 270f,
                    tint = scheme.onSurfaceVariant,
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(Motion.SURFACE_ENTER_MS, easing = Motion.enterEasing)) +
                fadeIn(tween(Motion.SURFACE_ENTER_MS)),
            exit = shrinkVertically(tween(Motion.SURFACE_EXIT_MS, easing = Motion.exitEasing)) +
                fadeOut(tween(Motion.SURFACE_EXIT_MS)),
        ) {
            Surface(
                color = scheme.surfaceContainerLowest,
                shape = Shapes.chip,
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Spacing.xs),
            ) {
                Column(
                    Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    steps.forEach { step -> StepRow(step) }
                }
            }
        }
    }
}

@Composable
private fun StepRow(step: ToolStep) {
    val scheme = MaterialTheme.colorScheme
    Row(
        // One accessibility node per step: the status icon, the label and the
        // mono-sm detail (which is where the honesty lives — "handed off; nothing
        // after that can be read back") are read together, never split.
        Modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.Top,
    ) {
        StepGlyph(
            step.renderedOutcome,
            Modifier.padding(top = if (step.renderedOutcome == ToolStepOutcome.RUNNING) 3.dp else 2.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(step.label, style = MaterialTheme.typography.labelLarge, color = scheme.onSurface)
            if (step.detail.isNotBlank()) {
                Text(step.detail, style = LumiType.monoSm, color = scheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * The one glyph-and-tint per outcome, so a hand-off, a decline, a failure and
 * a verified effect are each visually distinct. The green success tint is
 * reserved for [ToolStepOutcome.VERIFIED] — the only state where the effect was
 * independently read back — so no other outcome can imply a confirmation that
 * did not occur. [ToolStepOutcome.COMPLETED] (the target reported success, not
 * re-read) uses the neutral primary tint; hand-offs use the muted
 * on-surface-variant; the unverifiable and unknown states borrow the warning
 * tokens the spec reserves for task state.
 */
@Composable
internal fun StepGlyph(outcome: ToolStepOutcome, modifier: Modifier = Modifier, size: Dp = 14.dp) {
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    when (outcome) {
        ToolStepOutcome.RUNNING ->
            VoiceWave(modifier.size(width = size, height = size * 0.86f), bars = 3)
        ToolStepOutcome.VERIFIED ->
            CheckIcon(modifier, size = size, tint = status.success, strokeWidth = 2.4.dp)
        ToolStepOutcome.COMPLETED ->
            CheckIcon(modifier, size = size, tint = scheme.primary, strokeWidth = 2.2.dp)
        ToolStepOutcome.PREPARED ->
            TuneIcon(modifier, size = size, tint = scheme.onSurfaceVariant)
        ToolStepOutcome.LAUNCHED ->
            SendIcon(modifier, size = size, tint = scheme.onSurfaceVariant)
        ToolStepOutcome.UNVERIFIABLE ->
            SignalIcon(modifier, size = size, tint = status.warning)
        ToolStepOutcome.FAILED ->
            WarningIcon(modifier, size = size, tint = scheme.error)
        ToolStepOutcome.UNKNOWN ->
            RetryIcon(modifier, size = size, tint = status.warning)
        ToolStepOutcome.SKIPPED ->
            CloseIcon(modifier, size = size, tint = scheme.onSurfaceVariant)
        ToolStepOutcome.AWAITING_USER ->
            ShieldLockIcon(modifier, size = size, tint = status.warning)
    }
}

/**
 * The single outcome the collapsed pill represents, chosen by a fixed
 * precedence so a strip containing a hand-off, a decline or a failure never
 * reads as a clean green success. The pill shows [ToolStepOutcome.VERIFIED]
 * only when *every* step verified; a mix of verified and merely-completed steps
 * rolls up to the weaker [ToolStepOutcome.COMPLETED].
 */
internal fun List<ToolStep>.rollupOutcome(): ToolStepOutcome {
    val outcomes = map { it.renderedOutcome }
    return when {
        outcomes.any { it == ToolStepOutcome.RUNNING } -> ToolStepOutcome.RUNNING
        outcomes.any { it == ToolStepOutcome.FAILED } -> ToolStepOutcome.FAILED
        outcomes.any { it == ToolStepOutcome.UNKNOWN } -> ToolStepOutcome.UNKNOWN
        outcomes.any { it == ToolStepOutcome.AWAITING_USER } -> ToolStepOutcome.AWAITING_USER
        outcomes.any { it == ToolStepOutcome.UNVERIFIABLE } -> ToolStepOutcome.UNVERIFIABLE
        outcomes.any { it == ToolStepOutcome.LAUNCHED } -> ToolStepOutcome.LAUNCHED
        outcomes.any { it == ToolStepOutcome.SKIPPED } -> ToolStepOutcome.SKIPPED
        outcomes.any { it == ToolStepOutcome.PREPARED } -> ToolStepOutcome.PREPARED
        outcomes.isNotEmpty() && outcomes.all { it == ToolStepOutcome.VERIFIED } -> ToolStepOutcome.VERIFIED
        else -> ToolStepOutcome.COMPLETED
    }
}

