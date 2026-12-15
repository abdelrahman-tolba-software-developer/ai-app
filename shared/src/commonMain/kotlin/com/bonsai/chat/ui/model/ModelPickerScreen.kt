package com.bonsai.chat.ui.model

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToLong
import com.bonsai.chat.AppGraph
import com.bonsai.chat.download.DownloadEvent
import com.bonsai.chat.download.ModelState
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.models.BonsaiModel
import com.bonsai.chat.models.ModelCatalog
import com.bonsai.chat.platform.deviceRamGb
import com.bonsai.chat.platform.isNetworkUnmetered
import com.bonsai.chat.settings.AppSettings

/**
 * First-launch catalog picker (requirement #2): one card per model with
 * size, RAM badge and live download state; the recommended model is
 * preselected. Selecting a model makes it the active one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerScreen(onContinue: () -> Unit, onOpenSettings: () -> Unit) {
    val states by AppGraph.downloadRepo.states.collectAsState()
    val settings = AppGraph.settings()
    val ram = deviceRamGb()
    val recommended = ModelCatalog.recommendedFor(ram)
    var showLarge by remember { mutableStateOf(settings.showLargeModels) }
    var cellularAck by remember { mutableStateOf(false) }
    var preflightError by remember { mutableStateOf<String?>(null) }

    val visible = ModelCatalog.visibleFor(ram, showLarge)

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Choose a model", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "Downloads run on-device over Wi-Fi and can be paused any time. " +
                "Detected RAM: ${ram} GB",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        visible.forEach { model ->
            ModelCard(
                model = model,
                state = states[model.id],
                selected = settings.activeModelId == model.id.name,
                recommended = model.id == recommended.id,
                cellularAck = cellularAck,
                onSelect = {
                    AppGraph.updateSettings(settings.copy(activeModelId = model.id.name))
                    AppGraph.chat.refreshSettings()
                },
                onDownload = {
                    val metered = !isNetworkUnmetered()
                    if (metered && !cellularAck) {
                        cellularAck = true // first tap on cellular only confirms
                    } else {
                        AppGraph.downloadRepo.start(model) { msg -> preflightError = msg }
                    }
                },
                onPause = { AppGraph.downloadRepo.pause(model.id) },
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = showLarge,
                onCheckedChange = {
                    showLarge = it
                    AppGraph.updateSettings(settings.copy(showLargeModels = it))
                },
            )
            Spacer(Modifier.width(8.dp))
            Text("Show large models (27B)", style = MaterialTheme.typography.bodyMedium)
        }

        preflightError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onContinue, enabled = AppGraph.activeModelReady()) {
                Text("Continue to chat")
            }
            OutlinedButton(onClick = onOpenSettings) { Text("Settings") }
        }
        if (!isNetworkUnmetered() && states.values.any { it.status == ModelStatus.DOWNLOADING }) {
            Text(
                "On a metered network — downloads will use mobile data.",
                color = MaterialTheme.colorScheme.tertiary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun ModelCard(
    model: BonsaiModel,
    state: ModelState?,
    selected: Boolean,
    recommended: Boolean,
    cellularAck: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onPause: () -> Unit,
) {
    val status = state?.status ?: ModelStatus.NOT_DOWNLOADED
    Card(onClick = onSelect, Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(model.displayName, style = MaterialTheme.typography.titleMedium)
                if (recommended) {
                    Spacer(Modifier.width(8.dp))
                    FilterChip(selected = true, onClick = onSelect, label = { Text("recommended") })
                }
            }
            Text(
                buildString {
                    append("${model.stockFile.sizeBytes / 1_000_000} MB")
                    append(" · needs ≥ ${model.minRamGb} GB RAM")
                    if (model.mtpAvailable) append(" · speculative-decoding ready")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (status) {
                ModelStatus.READY -> Text(
                    "Downloaded",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )

                ModelStatus.DOWNLOADING -> {
                    val event = state?.event
                    if (event is DownloadEvent.Progress && event.totalBytes > 0) {
                        LinearProgressIndicator(
                            progress = { event.bytesDone.toFloat() / event.totalBytes.toFloat() },
                            Modifier.fillMaxWidth(),
                        )
                        Text(progressLabel(event), style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth()) // indeterminate
                    }
                    TextButton(onClick = onPause) { Text("Pause") }
                }

                ModelStatus.PAUSED -> {
                    Text("Paused — partial download kept", style = MaterialTheme.typography.bodySmall)
                    Button(onClick = onDownload) { Text("Resume") }
                }

                ModelStatus.TOO_LARGE_FOR_DEVICE -> Text(
                    "Not supported on this device",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )

                else -> {
                    if (state?.event is DownloadEvent.Failed) {
                        Text(
                            (state.event as DownloadEvent.Failed).reason,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Button(onClick = onDownload) {
                        Text(if (status == ModelStatus.CORRUPT) "Redownload" else "Download")
                    }
                }
            }
        }
    }
}

private fun progressLabel(event: DownloadEvent.Progress): String {
    val mb = event.bytesDone / 1_000_000
    val total = event.totalBytes / 1_000_000
    val rate = oneDecimal(event.bytesPerSec / 1_000_000.0)
    val eta = if (event.etaSeconds >= 0) " · ~${event.etaSeconds / 60}m${event.etaSeconds % 60}s left" else ""
    return "${mb} / ${total} MB · ${rate} MB/s$eta"
}

/** Multiplatform-safe single-decimal formatting (String.format is JVM-only). */
internal fun oneDecimal(value: Double): String {
    val scaled = (value * 10).roundToLong()
    val sign = if (scaled < 0) "-" else ""
    val abs = if (scaled < 0) -scaled else scaled
    return "$sign${abs / 10}.${abs % 10}"
}
