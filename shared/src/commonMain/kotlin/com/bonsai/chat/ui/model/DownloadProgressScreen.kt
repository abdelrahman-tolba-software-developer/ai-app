package com.bonsai.chat.ui.model

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.download.DownloadEvent
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.platform.deviceRamGb
import com.bonsai.chat.ui.common.DownloadProgressBlock
import com.bonsai.chat.ui.common.IconTap
import com.bonsai.chat.ui.common.ScreenPadding
import com.bonsai.chat.ui.common.Tag
import com.bonsai.chat.ui.common.bytesDoneOf
import com.bonsai.chat.ui.common.displayPercent
import com.bonsai.chat.ui.common.etaLabel
import com.bonsai.chat.ui.common.etaOf
import com.bonsai.chat.ui.common.humanBytes
import com.bonsai.chat.ui.common.phaseLabel
import com.bonsai.chat.ui.common.pressScale
import com.bonsai.chat.ui.common.progressFraction
import com.bonsai.chat.ui.common.quantOf
import com.bonsai.chat.ui.common.rememberPressSource
import com.bonsai.chat.ui.common.speedLabel
import com.bonsai.chat.ui.common.speedOf
import com.bonsai.chat.ui.common.totalBytesOf
import com.bonsai.chat.ui.theme.CheckIcon
import com.bonsai.chat.ui.theme.ChevronIcon
import com.bonsai.chat.ui.theme.PauseIcon
import com.bonsai.chat.ui.theme.PlayIcon
import com.bonsai.chat.ui.theme.RetryIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.WarningIcon
import com.bonsai.chat.ui.theme.tabular

/**
 * Dedicated download surface (requirement #1).
 *
 * A 2.6 GB file is a multi-minute wait on cellular, so the state has to be
 * readable at a glance from across a room: one large dial for percent, an
 * explicit phase sentence, and throughput/remaining as first-class figures
 * rather than one buried string.
 */
@Composable
fun DownloadProgressScreen(onBack: () -> Unit) {
    val states by AppGraph.downloadRepo.states.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val model = AppGraph.activeModel()
    val state = states[model.id]
    val event = state?.event
    val status = state?.status ?: ModelStatus.NOT_DOWNLOADED
    val oversized = deviceRamGb() < model.minRamGb
    val done = status == ModelStatus.READY || event == DownloadEvent.Completed
    val failed = status == ModelStatus.CORRUPT || event is DownloadEvent.Failed

    // The announced total wins over the catalog estimate; the catalog value is
    // only a fallback so the readout is never blank while the HEAD probe runs.
    val fraction = progressFraction(event)
    val percent = displayPercent(status, event)
    val announced = totalBytesOf(event)
    val total = if (announced > 0L) announced else model.stockFile.sizeBytes

    val primarySource = rememberPressSource()
    val cancelSource = rememberPressSource()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        // ---- header ---------------------------------------------------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTap(onClick = onBack) { ChevronIcon(size = 22.dp) }
            Spacer(Modifier.width(Spacing.sm))
            Column(Modifier.weight(1f)) {
                Text("Model download", style = MaterialTheme.typography.titleMedium)
                Text(
                    model.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }

        // ---- dial card ------------------------------------------------------
        Surface(
            color = scheme.surface,
            shape = Shapes.card,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(Spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                Dial(
                    fraction = if (done) 1f else fraction ?: 0f,
                    indeterminate = fraction == null && !done && !failed &&
                        status == ModelStatus.DOWNLOADING,
                    color = when {
                        failed -> scheme.error
                        event == DownloadEvent.Verifying -> scheme.tertiary
                        else -> scheme.primary
                    },
                    track = scheme.surfaceVariant,
                ) {
                    when {
                        done -> CheckIcon(size = 44.dp, tint = scheme.primary, strokeWidth = 3.4.dp)
                        failed -> WarningIcon(size = 38.dp, tint = scheme.error)
                        // `Started` already knows the total, so the dial reads 0%
                        // instead of a bare word the instant the probe returns.
                        percent != null -> Text(
                            "$percent%",
                            // tabular-nums: the dial is the one number that changes
                            // every frame, and it is centred — proportional digits
                            // would make it breathe sideways as it counts.
                            style = MaterialTheme.typography.displaySmall.tabular(),
                            fontWeight = FontWeight.Bold,
                        )

                        else -> Text(
                            // A partial with no recorded total has nothing honest to
                            // show as a number, and "Queued" would be wrong — the
                            // status is the truth here.
                            if (event == null && status == ModelStatus.PAUSED) {
                                "Paused"
                            } else {
                                phaseLabel(event)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }

                PhaseLine(status = status, event = event, done = done, failed = failed)

                if (!done) {
                    HorizontalDivider(color = scheme.outlineVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        StatColumn(
                            label = "Downloaded",
                            value = "${bytesDoneOf(event) / 1_000_000L} / ${total / 1_000_000L} MB",
                        )
                        StatColumn("Speed", speedLabel(speedOf(event)))
                        StatColumn("Remaining", etaLabel(etaOf(event)))
                    }
                }
            }
        }

        // Verifying reuses the shared block so the bar and the phase agree here
        // and on the model card.
        if (event == DownloadEvent.Verifying) {
            DownloadProgressBlock(event = event, status = status, showStats = false)
        }

        // ---- what is being fetched -----------------------------------------
        Surface(
            color = scheme.surfaceVariant.copy(alpha = 0.42f),
            shape = Shapes.section,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(Spacing.lg),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${quantOf(model.stockFile)} · ${humanBytes(model.stockFile.sizeBytes)}",
                        style = MaterialTheme.typography.titleSmall.tabular(),
                    )
                    Text(
                        model.stockFile.fileName,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
                Tag(
                    text = "${model.minRamGb} GB RAM",
                    container = if (oversized) scheme.errorContainer else scheme.secondaryContainer,
                    contentColor = if (oversized) scheme.onErrorContainer else scheme.onSecondaryContainer,
                )
            }
        }

        // ---- controls -------------------------------------------------------
        when {
            done -> ActionButton(
                source = primarySource,
                onClick = onBack,
                container = scheme.primary,
                content = scheme.onPrimary,
                label = "Start chatting",
                glyph = { CheckIcon(size = 17.dp, tint = scheme.onPrimary) },
            )

            status == ModelStatus.DOWNLOADING -> ActionButton(
                source = primarySource,
                onClick = { AppGraph.downloadRepo.pause(model.id) },
                container = scheme.secondaryContainer,
                content = scheme.onSecondaryContainer,
                label = "Pause",
                glyph = { PauseIcon(size = 17.dp, tint = scheme.onSecondaryContainer) },
            )

            else -> ActionButton(
                source = primarySource,
                onClick = { AppGraph.downloadRepo.start(model) },
                container = scheme.primary,
                content = scheme.onPrimary,
                label = if (status == ModelStatus.PAUSED) "Resume download" else "Retry download",
                glyph = {
                    if (status == ModelStatus.PAUSED) {
                        PlayIcon(size = 17.dp, tint = scheme.onPrimary)
                    } else {
                        RetryIcon(size = 17.dp, tint = scheme.onPrimary)
                    }
                },
            )
        }

        TextButton(
            onClick = {
                AppGraph.downloadRepo.discard(model)
                onBack()
            },
            interactionSource = cancelSource,
            modifier = Modifier.fillMaxWidth().pressScale(cancelSource),
            colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
        ) { Text("Cancel and delete partial file") }

        Text(
            "Pausing keeps the partial file; resuming continues from the last written byte and " +
                "restarts only if the file on Hugging Face has changed.",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
    }
}

/** Large ring with a centered slot; the sweep eases between progress ticks. */
@Composable
private fun Dial(
    fraction: Float,
    indeterminate: Boolean,
    color: Color,
    track: Color,
    center: @Composable () -> Unit,
) {
    val animated by animateFloatAsState(targetValue = fraction, animationSpec = tween(420), label = "dial")
    val animatedColor by animateColorAsState(targetValue = color, animationSpec = tween(300), label = "dialColor")
    Box(contentAlignment = Alignment.Center) {
        if (indeterminate) {
            CircularProgressIndicator(
                modifier = Modifier.size(156.dp),
                color = animatedColor,
                trackColor = track,
                strokeWidth = 12.dp,
                strokeCap = StrokeCap.Round,
            )
        } else if (animated <= 0f) {
            // Bare ring. Material3 still paints a stub for a zero-progress
            // determinate indicator, which reads as a full ring.
            Box(Modifier.size(156.dp).border(12.dp, track, CircleShape))
        } else {
            CircularProgressIndicator(
                progress = { animated },
                modifier = Modifier.size(156.dp),
                color = animatedColor,
                trackColor = track,
                strokeWidth = 12.dp,
                strokeCap = StrokeCap.Round,
            )
        }
        center()
    }
}

@Composable
private fun PhaseLine(status: ModelStatus, event: DownloadEvent?, done: Boolean, failed: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val text: String
    val tone: Color
    when {
        done -> {
            text = "Complete — model verified and ready"
            tone = scheme.primary
        }

        failed -> {
            text = "Failed — " + ((event as? DownloadEvent.Failed)?.reason ?: "file did not match its checksum")
            tone = scheme.error
        }

        event == DownloadEvent.Verifying -> {
            text = "Verifying — SHA-256 over the whole file"
            tone = scheme.tertiary
        }

        status == ModelStatus.PAUSED -> {
            text = "Paused — progress saved"
            tone = scheme.tertiary
        }

        status == ModelStatus.DOWNLOADING -> {
            text = "Downloading weights"
            tone = scheme.onSurface
        }

        else -> {
            text = "Preparing download"
            tone = scheme.onSurfaceVariant
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = tone,
            fontWeight = FontWeight.SemiBold,
        )
        if (event is DownloadEvent.Failed) {
            Text(
                if (event.retryable) "Retries continue automatically." else "The catalog entry may be stale.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RowScope.StatColumn(label: String, value: String) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            value,
            style = MaterialTheme.typography.titleSmall.tabular(),
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun ActionButton(
    source: androidx.compose.foundation.interaction.MutableInteractionSource,
    onClick: () -> Unit,
    container: Color,
    content: Color,
    label: String,
    glyph: @Composable () -> Unit,
) {
    Button(
        onClick = onClick,
        interactionSource = source,
        shape = Shapes.field,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .pressScale(source),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
    ) {
        glyph()
        Spacer(Modifier.width(Spacing.sm))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}
