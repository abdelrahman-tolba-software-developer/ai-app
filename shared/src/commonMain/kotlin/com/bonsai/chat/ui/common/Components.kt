package com.bonsai.chat.ui.common

import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bonsai.chat.download.DownloadEvent
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.tabular
import kotlin.math.PI
import kotlin.math.sin

/**
 * Shared visual vocabulary: badges, section cards, touch targets and the
 * download progress block. Everything reads from the theme, so dark mode needs
 * no per-screen branches.
 */

/** Horizontal padding every screen root uses, so margins never drift. */
val ScreenPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.lg)

/**
 * Spring-driven press feedback for primary CTAs. M3 buttons ripple; the extra
 * scale is what makes a tap feel physical on glass. Callers must hand in the
 * same [interactionSource] they passed the button — Material3 1.5 has no
 * `LocalInteractionSource` to read it back from.
 */
@Composable
fun Modifier.pressScale(interaction: MutableInteractionSource, scale: Float = 0.965f): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val animated by animateFloatAsState(
        targetValue = if (pressed) scale else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
    )
    return graphicsLayer {
        scaleX = animated
        scaleY = animated
        alpha = if (pressed) 0.9f else 1f
    }
}

@Composable
fun rememberPressSource(): MutableInteractionSource = remember { MutableInteractionSource() }

/** Circular icon button with a real 44dp touch target and ambient tinting. */
@Composable
fun IconTap(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    targetSize: Int = 44,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .size(targetSize.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides tint, content = content)
    }
}

/**
 * Compact pill: label plus an optional leading glyph.
 *
 * `tabular()` is installed here rather than at each call site because this pill is
 * how most figures reach the screen — RAM detected, quant, file size, source counts
 * — and `tnum` only alters digit glyphs, so the word-only pills ("Active",
 * "Recommended") are untouched while the numeric ones stop reflowing.
 */
@Composable
fun Tag(
    text: String,
    container: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    shape: Shape = Shapes.chip,
    leading: (@Composable () -> Unit)? = null,
) {
    Surface(color = container, contentColor = contentColor, shape = shape, modifier = modifier) {
        Row(
            Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            leading?.invoke()
            Text(
                text,
                style = MaterialTheme.typography.labelMedium.tabular(),
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** ModelStatus -> a badge a user can read without learning the enum. */
@Composable
fun StatusBadge(status: ModelStatus, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val label: String
    val container: Color
    val onContainer: Color
    when (status) {
        ModelStatus.NOT_DOWNLOADED -> { label = "Not downloaded"; container = scheme.surfaceVariant; onContainer = scheme.onSurfaceVariant }
        ModelStatus.DOWNLOADING -> { label = "Downloading"; container = scheme.primaryContainer; onContainer = scheme.onPrimaryContainer }
        ModelStatus.PAUSED -> { label = "Paused"; container = scheme.tertiaryContainer; onContainer = scheme.onTertiaryContainer }
        ModelStatus.READY -> { label = "Ready"; container = scheme.primaryContainer; onContainer = scheme.onPrimaryContainer }
        ModelStatus.CORRUPT -> { label = "Corrupt"; container = scheme.errorContainer; onContainer = scheme.onErrorContainer }
        ModelStatus.TOO_LARGE_FOR_DEVICE -> { label = "Needs more RAM"; container = scheme.errorContainer; onContainer = scheme.onErrorContainer }
    }
    Tag(text = label, container = container, contentColor = onContainer, modifier = modifier)
}

/** Settings/picker section: consistent header typography + container in one call. */
@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = if (subtitle != null) 0.dp else Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = Spacing.sm),
            )
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = Shapes.card,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
                content = content,
            )
        }
    }
}

/**
 * The single download readout, used on both the model card and the full
 * download screen: animated bar, labelled phase, percent, and — when the
 * downloader has samples — downloaded / speed / remaining.
 */
@Composable
fun DownloadProgressBlock(
    event: DownloadEvent?,
    status: ModelStatus,
    modifier: Modifier = Modifier,
    showStats: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val fraction = progressFraction(event)
    val failed = status == ModelStatus.CORRUPT || event is DownloadEvent.Failed
    val ready = status == ModelStatus.READY
    val animated by animateFloatAsState(
        targetValue = when {
            ready -> 1f
            fraction != null -> fraction
            else -> 0f
        },
        animationSpec = tween(durationMillis = 420),
    )
    // Once the downloader has announced a total — which `Started` does, before a
    // single byte moves — the bar is determinate. Only the HEAD-probe window
    // stays indeterminate, and a paused download keeps its last known position.
    val determinate = ready || fraction != null || status == ModelStatus.PAUSED
    val total = totalBytesOf(event)
    val percent = displayPercentLabel(status, event)
    val barColor = when {
        failed -> scheme.error
        event == DownloadEvent.Verifying -> scheme.tertiary
        else -> scheme.primary
    }
    val trackColor = scheme.surfaceVariant
    val barShape = RoundedCornerShape(percent = 50)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (determinate && animated <= 0f) {
            // Nothing downloaded yet, so paint the bare track: Material3 still
            // draws something for a zero-progress determinate bar, and it lands at
            // the *far* end of the track — which reads as 100%.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(barShape)
                    .background(trackColor),
            )
        } else if (determinate) {
            LinearProgressIndicator(
                progress = { animated },
                modifier = Modifier.fillMaxWidth().height(10.dp).clip(barShape),
                color = barColor,
                trackColor = trackColor,
                strokeCap = StrokeCap.Round,
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(10.dp).clip(barShape),
                color = barColor,
                trackColor = trackColor,
                strokeCap = StrokeCap.Round,
            )
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                // A partial restored at launch has no event, so phaseLabel would
                // say "Queued"; the status is the truth here.
                if (event == null && status == ModelStatus.PAUSED) {
                    "Paused"
                } else {
                    phaseLabel(event) + if (status == ModelStatus.PAUSED) " · paused" else ""
                },
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    failed -> scheme.error
                    status == ModelStatus.PAUSED -> scheme.tertiary
                    else -> scheme.onSurface
                },
            )
            if (percent != null) {
                Text(
                    percent,
                    // tabular-nums: this counter ticks every progress event, so the
                    // digits must not change width as 9% walks to 10%.
                    style = MaterialTheme.typography.labelLarge.tabular(),
                    fontWeight = FontWeight.Bold,
                    color = if (failed) scheme.error else scheme.primary,
                )
            }
        }

        // The reason is the only place a user learns *what to do* — a gated repo
        // says "add an access token in Settings", which the phase word alone hides.
        if (event is DownloadEvent.Failed) {
            Text(
                event.reason,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.error,
            )
        }

        if (showStats && !failed && total > 0L) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                Stat("Downloaded", "${bytesDoneOf(event) / 1_000_000L} / ${total / 1_000_000L} MB")
                Stat("Speed", speedLabel(speedOf(event)))
                Stat("Remaining", etaLabel(etaOf(event)))
            }
        } else if (showStats && event == DownloadEvent.Verifying) {
            Text(
                "Checking SHA-256 across the whole file…",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * One labelled figure in the progress strip. `tabular()` because every value here
 * is a live number — bytes, MB/s, seconds — re-rendered on each progress event.
 */
@Composable
private fun RowScope.Stat(label: String, value: String) {
    Column(Modifier.weight(1f)) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            value,
            style = MaterialTheme.typography.titleSmall.tabular(),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** Three dots pulsing left-to-right — the "assistant is composing" cue. */
@Composable
fun TypingDots(
    modifier: Modifier = Modifier,
    dotColor: Color = MaterialTheme.colorScheme.primary,
) {
    val transition: InfiniteTransition = rememberInfiniteTransition(label = "typing")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1100), RepeatMode.Restart),
        label = "phase",
    )
    Canvas(modifier.size(width = 34.dp, height = 12.dp)) {
        val radius = this.size.height * 0.20f
        val travel = this.size.width - radius * 2f
        for (i in 0..2) {
            // one shared ramp, phase-shifted per dot, so the pulse sweeps across
            val t = (phase + i * 0.18f) % 1f
            val lift = sin(t * PI.toFloat())
            drawCircle(
                color = dotColor.copy(alpha = 0.35f + 0.65f * lift),
                radius = radius * (0.78f + 0.22f * lift),
                center = Offset(
                    x = radius + travel * (i / 2f),
                    y = this.size.height * 0.5f - lift * this.size.height * 0.14f,
                ),
            )
        }
    }
}

/**
 * Lumi voice waveform: [bars] rounded bars breathing out of phase. The design
 * reserves motion for live voice, streaming and task progress, so this is the
 * single "something is happening" glyph across the app. [active] false
 * settles the bars flat (a paused mic) instead of removing them, so the
 * layout never jumps between states.
 */
@Composable
fun VoiceWave(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    accent: Color = MaterialTheme.colorScheme.secondary,
    bars: Int = 5,
    active: Boolean = true,
    periodMs: Int = 1100,
) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = periodMs), RepeatMode.Restart),
        label = "wavePhase",
    )
    val energy by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = tween(240),
        label = "waveEnergy",
    )
    Canvas(modifier) {
        val gap = size.width / (bars * 2f - 1f)
        val barW = gap
        for (i in 0 until bars) {
            // staggered like the mockup's 0/.15/.3/.45/.2 s delays
            val t = (phase + i * 0.17f) % 1f
            val wave = 0.5f + 0.5f * sin(t * 2f * PI.toFloat())
            val scale = 0.28f + energy * (0.17f + 0.55f * wave)
            val h = size.height * scale
            drawRoundRect(
                color = if (i % 2 == 0) color else accent,
                topLeft = Offset(i * gap * 2f, (size.height - h) / 2f),
                size = androidx.compose.ui.geometry.Size(barW, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW / 2f, barW / 2f),
            )
        }
    }
}

/** Rounded pill used for status chips ("On-device · Ready", "Needs approval"). */
@Composable
fun StatusPill(
    text: String,
    container: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    border: BorderStroke? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    Surface(color = container, contentColor = contentColor, shape = Shapes.pill, border = border, modifier = modifier) {
        Row(
            Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            leading?.invoke()
            Text(text, style = MaterialTheme.typography.labelMedium.tabular())
        }
    }
}
