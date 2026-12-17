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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bonsai.chat.chat.ToolStep
import com.bonsai.chat.chat.ToolStepStatus
import com.bonsai.chat.chat.summaryLabel
import com.bonsai.chat.ui.common.VoiceWave
import com.bonsai.chat.ui.theme.CheckIcon
import com.bonsai.chat.ui.theme.ChevronIcon
import com.bonsai.chat.ui.theme.LumiType
import com.bonsai.chat.ui.theme.Motion
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.WarningIcon
import com.bonsai.chat.ui.theme.statusColors
import com.bonsai.chat.ui.theme.tabular

/**
 * Agent work for one turn as a single collapsed chip — "Loaded model · Read 3
 * pages" — that expands on tap into one row per step with its detail in
 * mono-sm (the design's "local transparency" rule: show what actually ran).
 *
 * A running step keeps the chip live with the waveform so the user sees work
 * happening before the first token; a failed one turns the chip to the
 * warning tokens, which the spec reserves for task state.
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
    val running = steps.any { it.status == ToolStepStatus.RUNNING }
    val failed = steps.any { it.status == ToolStepStatus.FAILED }

    Column(modifier.padding(vertical = Spacing.xs)) {
        Surface(
            onClick = { expanded = !expanded },
            shape = Shapes.pill,
            color = if (failed && !running) status.warningContainer else scheme.surfaceContainerLow,
            contentColor = if (failed && !running) status.onWarningContainer else scheme.onSurface,
            border = BorderStroke(1.dp, scheme.outlineVariant),
        ) {
            Row(
                Modifier.padding(horizontal = Spacing.md, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                when {
                    running -> VoiceWave(Modifier.size(width = 14.dp, height = 12.dp), bars = 3)
                    failed -> WarningIcon(size = 13.dp, tint = status.warning)
                    else -> CheckIcon(size = 13.dp, tint = status.success, strokeWidth = 2.2.dp)
                }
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
    val status = statusColors
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.Top) {
        when (step.status) {
            ToolStepStatus.RUNNING -> VoiceWave(Modifier.padding(top = 3.dp).size(width = 14.dp, height = 12.dp), bars = 3)
            ToolStepStatus.DONE -> CheckIcon(Modifier.padding(top = 2.dp), size = 14.dp, tint = status.success)
            ToolStepStatus.FAILED -> WarningIcon(Modifier.padding(top = 2.dp), size = 14.dp, tint = status.warning)
        }
        Column(Modifier.weight(1f)) {
            Text(step.label, style = MaterialTheme.typography.labelLarge, color = scheme.onSurface)
            if (step.detail.isNotBlank()) {
                Text(step.detail, style = LumiType.monoSm, color = scheme.onSurfaceVariant)
            }
        }
    }
}
