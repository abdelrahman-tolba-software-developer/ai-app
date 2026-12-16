package com.bonsai.chat.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bonsai.chat.ui.common.TypingDots
import com.bonsai.chat.ui.theme.ChevronIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing

/**
 * Collapsible chain-of-thought card (requirement #4). Auto-expanded while the
 * trace streams, auto-collapsed once the answer starts — that logic lives in
 * ChatViewModel state; this composable just renders it.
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
        color = scheme.surfaceVariant.copy(alpha = 0.5f),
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
                    .padding(horizontal = Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (streaming) "Thinking" else "Reasoning trace",
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                )
                if (streaming) {
                    Spacer(Modifier.width(Spacing.sm))
                    TypingDots(dotColor = scheme.primary)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    if (collapsed) "show" else "hide",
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
                enter = expandVertically(tween(200)),
                exit = shrinkVertically(tween(160)),
            ) {
                Column(Modifier.padding(bottom = Spacing.md)) {
                    Text(
                        text = text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 400,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = Spacing.md),
                    )
                }
            }
        }
    }
}
