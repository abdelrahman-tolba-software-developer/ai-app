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
import com.bonsai.chat.ui.shell.CompanionAvatar
import com.bonsai.chat.ui.theme.CheckIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.SpeakerIcon
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.WarningIcon
import com.bonsai.chat.ui.theme.tabular

/**
 * Persisted message bubble.
 *
 * User and assistant differ on three axes at once — side, fill colour and which
 * corner is squared — so a glance is enough to tell them apart even at high
 * system font scales. Lumi styling: the user speaks in solid indigo, the
 * assistant on white paper with a hairline outline, which keeps it lighter
 * than the tonal reasoning card and step chips sitting above it.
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

    // The mockup anchors one avatar to the whole assistant group: `flex
    // items-start gap-gutter-sm` with `mt-1` on the glyph, so the step chips, the
    // reasoning card and the answer share a column beside it rather than each
    // repeating a face. User rows stay flush-right with no avatar.
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xs),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (!isUser) {
            CompanionAvatar(
                size = 32.dp,
                modifier = Modifier.padding(top = Spacing.xs),
            )
            Spacer(Modifier.width(Spacing.sm))
        }
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            // agent work first, then the reasoning, then the answer: the order it
            // actually happened in
            if (!isUser && message.steps.isNotEmpty()) {
                ToolStepChips(message.steps, stateKey = "steps-${message.timestampMs}")
            }

            // thinking rides above the answer inside the assistant group
            if (!isUser && message.thinking.isNotEmpty()) {
                ThinkingSection(
                    text = message.thinking,
                    collapsed = thinkingCollapsed,
                    streaming = false,
                    onToggle = onToggleThinking,
                )
            }

            // This foundation-layout build exposes fillMaxWidth(fraction) only — no
            // `fill` flag — so the cap is applied to a wrapper Box that shrink-wraps
            // the bubble inside it instead of stretching it to the fraction.
            Box(
                modifier = Modifier.fillMaxWidth(if (isUser) 0.82f else 0.92f),
                contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Surface(
                    color = if (isUser) scheme.primary else scheme.surfaceContainerLowest,
                    contentColor = if (isUser) scheme.onPrimary else scheme.onSurface,
                    shape = if (isUser) Shapes.bubbleUser else Shapes.bubbleAssistant,
                    border = if (isUser) null else BorderStroke(1.dp, scheme.outlineVariant),
                ) {
                    Column(
                        Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        // an assistant row with no text (stopped mid-thinking) says
                        // so in words instead of a bare ellipsis
                        if (message.content.isEmpty() && !isUser) {
                            Text(
                                if (message.thinking.isNotEmpty()) "Stopped while thinking." else "No reply.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = scheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                message.content,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                        if (isUser) {
                            val clock = clockLabel(message.timestampMs)
                            if (clock.isNotEmpty()) {
                                Text(
                                    clock,
                                    // tabular-nums: the clock sits under a wrapping
                                    // paragraph, so its digits must not change width
                                    // between turns.
                                    style = MaterialTheme.typography.labelSmall.tabular(),
                                    color = scheme.onPrimary.copy(alpha = 0.8f),
                                    modifier = Modifier.align(Alignment.End),
                                )
                            }
                        }
                    }
                }
            }

            message.error?.let {
                Row(
                    Modifier.padding(start = Spacing.xs),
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
                    Modifier.padding(start = Spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val clock = clockLabel(message.timestampMs)
                    if (clock.isNotEmpty()) {
                        Text(
                            clock,
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = scheme.outline,
                        )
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
