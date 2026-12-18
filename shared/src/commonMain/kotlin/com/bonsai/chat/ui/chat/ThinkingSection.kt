package com.bonsai.chat.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bonsai.chat.ui.common.VoiceWave
import com.bonsai.chat.ui.theme.ChevronIcon
import com.bonsai.chat.ui.theme.LumiType
import com.bonsai.chat.ui.theme.Motion
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.tabular

/**
 * Collapsible chain-of-thought card (requirement #4). Auto-expanded while the
 * trace streams, auto-collapsed once the answer starts — that logic lives in
 * ChatViewModel state; this composable just renders it.
 *
 * Lumi treatment: a tonal `surface-container` card with an outline, the trace
 * in mono-sm (it is a log of local work, not prose), and the live state shown
 * by the voice waveform rather than pulsing dots, which the spec avoids.
 */
@Composable
fun ThinkingSection(
    text: String,
    collapsed: Boolean,
    streaming: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (text.isEmpty()) return
    val scheme = MaterialTheme.colorScheme

    Surface(
        color = scheme.surfaceContainer,
        contentColor = scheme.onSurfaceVariant,
        shape = Shapes.thinking,
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xs),
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clickable(onClick = onToggle)
                    .padding(horizontal = Spacing.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (streaming) {
                    VoiceWave(Modifier.size(width = 18.dp, height = 14.dp), bars = 4)
                    Spacer(Modifier.width(Spacing.sm))
                }
                Text(
                    if (streaming) "Thinking" else "Reasoning trace",
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                )
                if (collapsed && !streaming) {
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        "${wordCount(text)} words",
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        color = scheme.outline,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    if (collapsed) "Show" else "Hide",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.primary,
                )
                Spacer(Modifier.width(Spacing.xs))
                ChevronIcon(
                    size = 17.dp,
                    // "<" rotated 270deg points down (tap to open), 90deg up
                    angle = if (collapsed) 270f else 90f,
                    tint = scheme.primary,
                )
            }
            AnimatedVisibility(
                visible = !collapsed,
                enter = expandVertically(tween(Motion.SURFACE_ENTER_MS, easing = Motion.enterEasing)) +
                    fadeIn(tween(Motion.SURFACE_ENTER_MS)),
                exit = shrinkVertically(tween(Motion.SURFACE_EXIT_MS, easing = Motion.exitEasing)) +
                    fadeOut(tween(Motion.SURFACE_EXIT_MS)),
            ) {
                Column(Modifier.padding(bottom = Spacing.md)) {
                    Text(
                        text = text,
                        style = LumiType.monoSm,
                        color = scheme.onSurfaceVariant,
                        maxLines = 400,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = Spacing.lg),
                    )
                }
            }
        }
    }
}

private val whitespace = Regex("\\s+")

internal fun wordCount(text: String): Int =
    text.trim().let { if (it.isEmpty()) 0 else it.split(whitespace).size }
