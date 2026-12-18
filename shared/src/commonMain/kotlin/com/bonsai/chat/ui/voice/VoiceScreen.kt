package com.bonsai.chat.ui.voice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.chat.ToolStepStatus
import com.bonsai.chat.chat.summaryLabel
import com.bonsai.chat.res.Res
import com.bonsai.chat.res.lumi_portrait
import com.bonsai.chat.speech.VoiceState
import com.bonsai.chat.ui.common.StatusPill
import com.bonsai.chat.ui.theme.CloseIcon
import com.bonsai.chat.ui.theme.HearingIcon
import com.bonsai.chat.ui.theme.KeyboardIcon
import com.bonsai.chat.ui.theme.LumiType
import com.bonsai.chat.ui.theme.MicIcon
import com.bonsai.chat.ui.theme.MicOffIcon
import com.bonsai.chat.ui.theme.Motion
import com.bonsai.chat.ui.theme.PauseIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.StopIcon
import org.jetbrains.compose.resources.painterResource
import kotlin.math.PI
import kotlin.math.sin

/**
 * The Voice tab (stitch voice_first_ambient): listening status, the companion
 * portrait, the live transcript and a three-button dock. The header and the
 * bottom nav come from the shell, so this screen only draws the stage.
 *
 * Interaction contract, unchanged from the overlay it replaces:
 *  - **tap anywhere** on the stage = [com.bonsai.chat.speech.VoiceSession.interrupt]:
 *    stop talking and listen, cancel a turn that is thinking, or pause an open mic;
 *  - the primary button does the same, labelled for the current state;
 *  - captions always show something true: the partial transcript while the user
 *    talks, the streaming answer while the model thinks, the chunk being read
 *    while it speaks.
 *
 * `voice-mic-toggle` and the state pill are the only animated parts of the design;
 * the design system reserves motion for active listening, streaming and task
 * progress, so the waveform freezes outside LISTENING instead of idling.
 */
@Composable
fun VoiceScreen(onTypeInstead: (String) -> Unit, onClose: () -> Unit) {
    val session = AppGraph.voice
    val state by session.state.collectAsState()
    val transcript by session.transcript.collectAsState()
    val reply by session.reply.collectAsState()
    val caption by AppGraph.speech.caption.collectAsState()
    val chat by AppGraph.chat.state.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val tapSource = remember { MutableInteractionSource() }

    Box(
        Modifier
            .fillMaxSize()
            .background(scheme.surface)
            // a full-surface tap target, without a ripple washing the screen
            .clickable(interactionSource = tapSource, indication = null) { session.interrupt() },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = Spacing.screen, vertical = Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // ---- listening status + waveform --------------------------------
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                StatePill(state)
                ListeningWaveform(active = state == VoiceState.LISTENING)
            }

            Spacer(Modifier.weight(0.6f))

            // ---- companion portrait -----------------------------------------
            CompanionPortrait(state)

            Spacer(Modifier.weight(0.4f))

            // ---- live transcript + detected local actions --------------------
            val steps = chat.streamingSteps
            Surface(
                color = scheme.surfaceContainerLow,
                shape = Shapes.section,
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier
                        .padding(Spacing.lg)
                        .heightIn(min = 96.dp, max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    val (label, body) = captionFor(state, transcript, chat.streamingAnswer, caption, reply)
                    if (label.isNotEmpty()) {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    }
                    AnimatedContent(
                        targetState = body,
                        transitionSpec = {
                            fadeIn(tween(Motion.SURFACE_ENTER_MS)) togetherWith fadeOut(tween(Motion.SURFACE_EXIT_MS))
                        },
                        label = "caption",
                    ) { text ->
                        Text(
                            text,
                            // headline-md: the transcript is a quoted utterance, so
                            // it gets its own token rather than M3 titleLarge.
                            style = LumiType.headlineMd,
                            color = if (text == PLACEHOLDER) scheme.outline else scheme.onSurface,
                        )
                    }
                    if (steps.isNotEmpty() && state == VoiceState.THINKING) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            StatusPill(
                                text = steps.summaryLabel(),
                                container = scheme.surfaceContainerLowest,
                                contentColor = scheme.onSurface,
                                border = BorderStroke(1.dp, scheme.outlineVariant),
                                leading = {
                                    if (steps.any { it.status == ToolStepStatus.RUNNING }) {
                                        MicIcon(size = 13.dp, tint = scheme.primary, level = 1f)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(Spacing.xl))

            // ---- dock --------------------------------------------------------
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xl, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DockButton(onClick = { onTypeInstead(transcript) }, size = 48.dp) {
                    KeyboardIcon(size = 22.dp, tint = scheme.onSurface)
                }
                Surface(
                    onClick = { session.interrupt() },
                    shape = CircleShape,
                    color = scheme.primary,
                    contentColor = scheme.onPrimary,
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        when (state) {
                            VoiceState.LISTENING -> PauseIcon(size = 26.dp, tint = scheme.onPrimary)
                            VoiceState.THINKING, VoiceState.SPEAKING -> StopIcon(size = 24.dp, tint = scheme.onPrimary)
                            else -> MicIcon(size = 28.dp, tint = scheme.onPrimary, level = 1f)
                        }
                    }
                }
                DockButton(onClick = onClose, size = 48.dp) {
                    CloseIcon(size = 22.dp, tint = scheme.onSurface)
                }
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(
                hintFor(state),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private const val PLACEHOLDER = "Say something…"

/**
 * (label, body) for the transcript card. Empty label when there is nothing to caption.
 *
 * The companion is Lumi here, as in the header and the composer placeholder: "Bonsai"
 * is the model family, and a caption naming the weights would contradict the identity
 * line the shell draws two rows above.
 */
private fun captionFor(
    state: VoiceState,
    transcript: String,
    streamingAnswer: String,
    caption: String?,
    reply: String,
): Pair<String, String> = when (state) {
    VoiceState.LISTENING -> "You" to transcript.ifBlank { PLACEHOLDER }
    VoiceState.THINKING -> if (streamingAnswer.isNotBlank()) {
        "Lumi" to streamingAnswer
    } else {
        "You said" to "“${transcript.ifBlank { "…" }}”"
    }
    VoiceState.SPEAKING -> "Lumi" to (caption ?: reply).ifBlank { reply }
    VoiceState.PAUSED -> if (reply.isNotBlank()) "Lumi" to reply else "Paused" to "Tap to talk."
    VoiceState.IDLE -> "" to PLACEHOLDER
}

private fun hintFor(state: VoiceState): String = when (state) {
    VoiceState.LISTENING -> "Listening on this device · tap to pause"
    VoiceState.THINKING -> "Thinking · tap to cancel"
    VoiceState.SPEAKING -> "Tap anywhere to interrupt"
    VoiceState.PAUSED -> "Microphone off · tap to talk"
    VoiceState.IDLE -> "Tap anywhere to start talking"
}

@Composable
private fun StatePill(state: VoiceState) {
    val scheme = MaterialTheme.colorScheme
    val text: String
    val container: Color
    val content: Color
    val glyph: @Composable () -> Unit
    when (state) {
        VoiceState.LISTENING -> {
            text = "Listening locally"
            container = scheme.secondaryContainer
            content = scheme.onSecondaryContainer
            glyph = { HearingIcon(size = 16.dp, tint = content) }
        }
        VoiceState.THINKING -> {
            text = "Thinking on-device"
            container = scheme.surfaceContainerHigh
            content = scheme.onSurface
            glyph = { MicIcon(size = 16.dp, tint = content, level = 0f) }
        }
        VoiceState.SPEAKING -> {
            text = "Speaking"
            container = scheme.primary
            content = scheme.onPrimary
            glyph = { HearingIcon(size = 16.dp, tint = content) }
        }
        // `mic_off`, per the mockup's paused branch: a plain mic at level 0 reads as
        // "ready to record", which is the opposite of what the state means.
        VoiceState.PAUSED, VoiceState.IDLE -> {
            text = "Microphone paused"
            container = scheme.surfaceContainerHigh
            content = scheme.onSurfaceVariant
            glyph = { MicOffIcon(size = 16.dp, tint = content) }
        }
    }
    StatusPill(text = text, container = container, contentColor = content, leading = glyph)
}

/**
 * The mockup's five bars: 4dp wide, pill-rounded, 16/24/20/24/16dp tall, alternating
 * primary and secondary inside a 24dp-tall row.
 *
 * They breathe only while the mic is open. Every other state renders the static
 * heights — the design system keeps motion for live listening, streaming and task
 * progress, so an idle waveform would be decoration.
 */
@Composable
private fun ListeningWaveform(active: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val heights = listOf(16.dp, 24.dp, 20.dp, 24.dp, 16.dp)
    // Only read the transition while listening: an idle waveform would be
    // decoration, and the design system reserves motion for live states.
    val transition = if (active) {
        rememberInfiniteTransition(label = "voiceBars")
    } else {
        null
    }
    val phase = transition?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100)),
        label = "voiceBarPhase",
    )?.value ?: 0f
    Row(
        modifier.height(24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        heights.forEachIndexed { index, base ->
            // stagger like the mockup's 0/.15/.3/.45/.2 s delays; the wave only ever
            // shrinks a bar, so the row never overflows its 24dp box
            val wave = if (active) 0.55f + 0.45f * sin((phase + index * 0.17f) * 2f * PI.toFloat()) else 1f
            Surface(
                color = if (index % 2 == 0) scheme.primary else scheme.secondary,
                shape = Shapes.pill,
                modifier = Modifier.width(4.dp).height(base * wave),
            ) {}
        }
    }
}

/**
 * The companion portrait. `object-top` in the mockup, so the crop is anchored at
 * the top of the frame rather than centred.
 */
@Composable
private fun CompanionPortrait(state: VoiceState) {
    val scheme = MaterialTheme.colorScheme
    val ring = when (state) {
        VoiceState.LISTENING -> scheme.secondary
        VoiceState.SPEAKING -> scheme.primary
        else -> scheme.outlineVariant
    }
    Surface(
        color = scheme.surfaceContainerLow,
        shape = Shapes.section,
        border = BorderStroke(1.dp, ring),
        modifier = Modifier.size(width = 224.dp, height = 288.dp),
    ) {
        Box(Modifier.fillMaxSize().clip(Shapes.section)) {
            Image(
                painter = painterResource(Res.drawable.lumi_portrait),
                contentDescription = "Lumi listening attentively",
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun DockButton(onClick: () -> Unit, size: Dp, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = scheme.surfaceContainerLow,
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = Modifier.size(size),
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}
