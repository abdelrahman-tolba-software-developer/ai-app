package com.bonsai.chat.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bonsai.chat.chat.ChatRoleDto
import com.bonsai.chat.chat.StoredMessage
import com.bonsai.chat.search.SearchHit
import com.bonsai.chat.thinking.ReasoningLevel
import com.bonsai.chat.ui.common.Tag
import com.bonsai.chat.ui.common.clockLabel
import com.bonsai.chat.ui.theme.CheckIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.SpeakerIcon
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.WarningIcon

/**
 * Persisted message bubble.
 *
 * User and assistant differ on three axes at once — side, fill colour and which
 * corner is squared — so a glance is enough to tell them apart even at high
 * system font scales. Assistant rows are surface + hairline border rather than
 * a tinted fill, which keeps them visually lighter than the model's own
 * chain-of-thought card sitting above them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageBubble(
    message: StoredMessage,
    onToggleThinking: () -> Unit,
    thinkingCollapsed: Boolean,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    /** Assistant rows with real text can be read aloud through the OS voice. */
    speakable: Boolean = false,
    /** True when *this* message is the one currently playing. */
    speaking: Boolean = false,
    onSpeakToggle: () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val isUser = message.role == ChatRoleDto.USER

    Column(
        modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xs),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        // thinking rides above the answer inside the assistant group
        if (!isUser && message.thinking.isNotEmpty()) {
            ThinkingSection(
                text = message.thinking,
                collapsed = thinkingCollapsed,
                streaming = false,
                onToggle = onToggleThinking,
            )
            Spacer(Modifier.height(Spacing.xs))
        }

        // This foundation-layout build exposes fillMaxWidth(fraction) only — no
        // `fill` flag — so the cap is applied to a wrapper Box that shrink-wraps
        // the bubble inside it instead of stretching it to the fraction.
        Box(
            modifier = Modifier.fillMaxWidth(if (isUser) 0.82f else 0.92f),
            contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Surface(
                color = if (isUser) scheme.primaryContainer else scheme.surface,
                contentColor = if (isUser) scheme.onPrimaryContainer else scheme.onSurface,
                shape = if (isUser) Shapes.bubbleUser else Shapes.bubbleAssistant,
                border = if (isUser) null else BorderStroke(1.dp, scheme.outlineVariant),
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    // an assistant row with no text yet renders as a bare ellipsis
                    if (message.content.isEmpty() && !isUser) {
                        Text(
                            "…",
                            style = MaterialTheme.typography.bodyLarge,
                            color = scheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            message.content,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }

        message.error?.let {
            Row(
                Modifier.padding(top = Spacing.xs, start = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.Top,
            ) {
                WarningIcon(size = 14.dp, tint = scheme.error)
                Text(
                    it,
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.width(260.dp),
                )
            }
        }

        if (message.sources.isNotEmpty()) {
            SourceChips(message.sources)
        }

        AnimatedVisibility(
            visible = !isUser && !streaming && message.content.isNotEmpty(),
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(120)),
        ) {
            Row(
                Modifier.padding(top = Spacing.xs, start = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val clock = clockLabel(message.timestampMs)
                if (clock.isNotEmpty()) {
                    Text(clock, style = MaterialTheme.typography.labelSmall, color = scheme.outline)
                }
                if (message.reasoningLevel.isNotEmpty() && message.error == null) {
                    ReasoningTag(message.reasoningLevel)
                }
                if (speakable) {
                    // Reads as "stop" while playing and "read" otherwise, so the
                    // same control handles both halves of a barge-in.
                    Surface(
                        onClick = onSpeakToggle,
                        color = Color.Transparent,
                        contentColor = if (speaking) scheme.primary else scheme.outline,
                        shape = CircleShape,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            SpeakerIcon(
                                size = 17.dp,
                                tint = if (speaking) scheme.primary else scheme.outline,
                                muted = speaking,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The reasoning level that produced the answer, decoded back to a word. */
@Composable
private fun ReasoningTag(raw: String) {
    val scheme = MaterialTheme.colorScheme
    val level = ReasoningLevel.entries.firstOrNull { it.name == raw }
    Text(
        level?.name?.lowercase()?.replaceFirstChar { c -> c.uppercaseChar() } ?: raw,
        style = MaterialTheme.typography.labelSmall,
        color = scheme.outline,
    )
}

/** Citation list for RAG sources (requirement #3). */
@Composable
private fun SourceChips(sources: List<SearchHit>) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Tag(
            text = "Sources · ${sources.size}",
            container = scheme.secondaryContainer,
            contentColor = scheme.onSecondaryContainer,
            leading = { CheckIcon(size = 11.dp, tint = scheme.onSecondaryContainer, strokeWidth = 2.6.dp) },
        )
        sources.take(4).forEach { hit ->
            Row(
                Modifier.padding(start = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(
                    "—",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.outline,
                )
                Text(
                    hit.title.ifBlank { hit.url },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.primary,
                    maxLines = 1,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
    }
}
