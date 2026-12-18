package com.bonsai.chat.ui.model

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.download.DownloadEvent
import com.bonsai.chat.download.ModelState
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.models.BonsaiModel
import com.bonsai.chat.models.ModelCatalog
import com.bonsai.chat.platform.deviceRamGb
import com.bonsai.chat.platform.isNetworkUnmetered
import com.bonsai.chat.ui.common.DownloadProgressBlock
import com.bonsai.chat.ui.common.ScreenPadding
import com.bonsai.chat.ui.common.Tag
import com.bonsai.chat.ui.common.humanBytes
import com.bonsai.chat.ui.common.pressScale
import com.bonsai.chat.ui.common.quantOf
import com.bonsai.chat.ui.common.rememberPressSource
import com.bonsai.chat.ui.theme.LeafIcon
import com.bonsai.chat.ui.theme.PauseIcon
import com.bonsai.chat.ui.theme.PlayIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.SignalIcon
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.WarningIcon
import com.bonsai.chat.ui.theme.blendOver
import com.bonsai.chat.ui.theme.tabular

/**
 * First-launch catalog picker (requirement #2): one card per model with size,
 * quant, RAM badge and live download state; the recommended model is
 * preselected. Selecting a model makes it the active one.
 */
@Composable
fun ModelPickerScreen(
    onContinue: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val states by AppGraph.downloadRepo.states.collectAsState()
    val settings = AppGraph.settings()
    val ram = deviceRamGb()
    val recommended = ModelCatalog.recommendedFor(ram)
    var showLarge by remember { mutableStateOf(settings.showLargeModels) }
    var cellularAck by remember { mutableStateOf(false) }
    var preflightError by remember { mutableStateOf<String?>(null) }

    val visible = ModelCatalog.visibleFor(ram, showLarge)
    val metered = !isNetworkUnmetered()
    val continueSource = rememberPressSource()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.cardGap),
    ) {
        Column {
            Text("Choose a model", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(Spacing.xs))
            Text(
                "Everything runs on this device. Downloads pause and resume, " +
                    "and nothing leaves the phone except the weights.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Tag(
                    text = "$ram GB RAM detected",
                    container = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                if (metered) {
                    Tag(
                        text = "Metered network",
                        container = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        leading = { SignalIcon(size = 13.dp, tint = MaterialTheme.colorScheme.onTertiaryContainer) },
                    )
                }
            }
        }

        visible.forEach { model ->
            ModelCard(
                model = model,
                state = states[model.id],
                selected = settings.activeModelId == model.id.name,
                recommended = model.id == recommended.id,
                needsCellularTap = metered && !cellularAck,
                deviceRamGb = ram,
                onSelect = {
                    AppGraph.updateSettings(settings.copy(activeModelId = model.id.name))
                    AppGraph.chat.refreshSettings()
                },
                onDownload = {
                    if (metered && !cellularAck) {
                        cellularAck = true
                        preflightError = "On mobile data — tap Download again to continue."
                    } else {
                        preflightError = null
                        AppGraph.downloadRepo.start(model) { msg -> preflightError = msg }
                    }
                },
                onPause = { AppGraph.downloadRepo.pause(model.id) },
                onForceDownload = {
                    // Lifting the gate is a deliberate, remembered choice, so do
                    // it before starting: start() itself never checks RAM.
                    AppGraph.allowOversized(model)
                    if (metered && !cellularAck) {
                        cellularAck = true
                        preflightError = "On mobile data — tap Force download again to continue."
                    } else {
                        preflightError = null
                        AppGraph.downloadRepo.start(model) { msg -> preflightError = msg }
                    }
                },
            )
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
            shape = Shapes.section,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = Spacing.lg),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Show large models", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Bonsai 2.5 27B — needs 12 GB RAM",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = showLarge,
                    onCheckedChange = {
                        showLarge = it
                        AppGraph.updateSettings(settings.copy(showLargeModels = it))
                    },
                )
            }
        }

        AnimatedVisibility(
            visible = preflightError != null,
            enter = fadeIn(tween(180)) + expandVertically(tween(180)),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(140)),
        ) {
            preflightError?.let { message ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = Shapes.chip,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(Spacing.md),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        verticalAlignment = Alignment.Top,
                    ) {
                        WarningIcon(size = 17.dp, tint = MaterialTheme.colorScheme.onErrorContainer)
                        Text(message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Button(
                onClick = onContinue,
                enabled = AppGraph.activeModelReady(),
                interactionSource = continueSource,
                shape = Shapes.field,
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp)
                    .pressScale(continueSource),
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            ) {
                Text("Continue to chat", style = MaterialTheme.typography.labelLarge)
            }
            OutlinedButton(
                onClick = onOpenSettings,
                shape = Shapes.field,
                modifier = Modifier.height(52.dp),
            ) { Text("Settings") }
        }

        Spacer(Modifier.height(Spacing.sm))
    }
}

/**
 * One catalog entry. Elevation and border carry selection; the meta row uses
 * chips instead of a prose sentence so the numbers scan at a glance; the
 * oversized path is deliberately *not* a normal button.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(
    model: BonsaiModel,
    state: ModelState?,
    selected: Boolean,
    recommended: Boolean,
    needsCellularTap: Boolean,
    deviceRamGb: Int,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onForceDownload: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = state?.status ?: ModelStatus.NOT_DOWNLOADED
    val oversized = deviceRamGb < model.minRamGb
    val downloadSource = rememberPressSource()
    val pauseSource = rememberPressSource()
    // Destructive actions get an explicit second tap rather than a dialog.
    var forceArmed by remember(model.id) { mutableStateOf(false) }

    Card(
        onClick = onSelect,
        modifier = Modifier.fillMaxWidth(),
        shape = Shapes.card,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                scheme.primaryContainer.blendOver(scheme.surface, 0.32f)
            } else {
                scheme.surface
            },
            contentColor = scheme.onSurface,
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = if (selected) 3.dp else 1.dp,
            pressedElevation = 6.dp,
            // Material3 defaults hoveredElevation to 8dp; a stuck hover would
            // read as a permanently lifted card on touch-only devices.
            hoveredElevation = 0.dp,
            focusedElevation = 0.dp,
        ),
        border = BorderStroke(
            if (selected) 1.6.dp else 1.dp,
            if (selected) scheme.primary else scheme.outlineVariant,
        ),
    ) {
        Column(Modifier.padding(Spacing.card), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            // ---- identity row ------------------------------------------------
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(model.displayName, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        model.hfRepo,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                if (recommended) {
                    Tag(
                        text = "Recommended",
                        container = scheme.tertiaryContainer,
                        contentColor = scheme.onTertiaryContainer,
                        leading = { LeafIcon(size = 12.dp, tint = scheme.onTertiaryContainer) },
                    )
                }
            }

            // ---- facts as chips -------------------------------------------
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Tag(quantOf(model.stockFile), scheme.secondaryContainer, scheme.onSecondaryContainer)
                Tag(humanBytes(model.stockFile.sizeBytes), scheme.secondaryContainer, scheme.onSecondaryContainer)
                Tag("Needs ${model.minRamGb} GB", if (oversized) scheme.errorContainer else scheme.surfaceVariant, if (oversized) scheme.onErrorContainer else scheme.onSurfaceVariant)
                if (model.mtpAvailable) {
                    Tag("Speculative decoding", scheme.primaryContainer, scheme.onPrimaryContainer)
                }
            }

            // ---- oversize warning -----------------------------------------
            AnimatedVisibility(visible = oversized && status != ModelStatus.READY) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = Spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.Top,
                ) {
                    WarningIcon(size = 17.dp, tint = scheme.error)
                    Text(
                        "This device reports $deviceRamGb GB of usable RAM. The model needs " +
                            "${model.minRamGb} GB — generation may be killed under memory pressure.",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = scheme.error,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // ---- live download state --------------------------------------
            if (status == ModelStatus.DOWNLOADING || status == ModelStatus.PAUSED ||
                status == ModelStatus.CORRUPT || state?.event is DownloadEvent.Failed
            ) {
                DownloadProgressBlock(event = state?.event, status = status)
            }

            // ---- actions ---------------------------------------------------
            when (status) {
                ModelStatus.READY -> Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Downloaded and verified",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    if (selected) {
                        Tag("Active", scheme.primaryContainer, scheme.onPrimaryContainer)
                    }
                }

                ModelStatus.DOWNLOADING -> Button(
                    onClick = onPause,
                    interactionSource = pauseSource,
                    shape = Shapes.field,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .pressScale(pauseSource),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = scheme.secondaryContainer,
                        contentColor = scheme.onSecondaryContainer,
                    ),
                ) {
                    PauseIcon(size = 16.dp, tint = scheme.onSecondaryContainer)
                    Spacer(Modifier.width(Spacing.sm))
                    Text("Pause download")
                }

                ModelStatus.TOO_LARGE_FOR_DEVICE -> ForceRow(
                    armed = forceArmed,
                    onArm = { forceArmed = true },
                    onConfirm = {
                        forceArmed = false
                        onForceDownload()
                    },
                    onCancelArm = { forceArmed = false },
                )

                else -> Button(
                    onClick = {
                        forceArmed = false
                        onDownload()
                    },
                    interactionSource = downloadSource,
                    shape = Shapes.field,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .pressScale(downloadSource),
                ) {
                    when (status) {
                        ModelStatus.PAUSED -> {
                            PlayIcon(size = 16.dp)
                            Spacer(Modifier.width(Spacing.sm))
                            Text("Resume download")
                        }

                        ModelStatus.CORRUPT -> {
                            WarningIcon(size = 16.dp)
                            Spacer(Modifier.width(Spacing.sm))
                            Text("Redownload")
                        }

                        else -> {
                            Text(if (needsCellularTap) "Download on mobile data" else "Download")
                        }
                    }
                }
            }
        }
    }
}

/**
 * The oversized path: outlined-error rather than a filled button, so it can
 * never be mistaken for the normal download, and armed once before it acts.
 */
@Composable
private fun ForceRow(
    armed: Boolean,
    onArm: () -> Unit,
    onConfirm: () -> Unit,
    onCancelArm: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val source = rememberPressSource()
    AnimatedVisibility(visible = !armed) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Not supported on this device",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = onArm, shape = Shapes.field, border = BorderStroke(1.dp, scheme.error)) {
                Text("Force download", color = scheme.error)
            }
        }
    }
    AnimatedVisibility(visible = armed) {
        Surface(
            color = scheme.errorContainer.copy(alpha = 0.5f),
            shape = Shapes.section,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    "Download anyway? The weights will fit, but the KV cache may not. " +
                        "iOS can terminate the app mid-reply.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onErrorContainer,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Button(
                        onClick = onConfirm,
                        interactionSource = source,
                        shape = Shapes.field,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .pressScale(source),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = scheme.error,
                            contentColor = scheme.onError,
                        ),
                    ) { Text("Download anyway") }
                    OutlinedButton(
                        onClick = onCancelArm,
                        shape = Shapes.field,
                        modifier = Modifier.height(44.dp),
                    ) { Text("Cancel") }
                }
            }
        }
    }
}
