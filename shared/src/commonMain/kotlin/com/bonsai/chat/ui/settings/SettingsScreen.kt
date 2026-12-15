package com.bonsai.chat.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.models.ModelCatalog
import com.bonsai.chat.thinking.ReasoningLevel

/**
 * Settings (plan §Compose UI): reasoning default, global web search,
 * large-model visibility, and per-model storage management.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val states by AppGraph.downloadRepo.states.collectAsState()
    var settings by remember { mutableStateOf(AppGraph.settings()) }

    fun update(next: com.bonsai.chat.settings.AppSettings) {
        settings = next
        AppGraph.updateSettings(next)
        AppGraph.chat.refreshSettings()
    }

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        // reasoning default
        Column {
            Text("Default reasoning level", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                ReasoningLevel.entries.forEach { level ->
                    FilterChip(
                        selected = settings.reasoningLevel == level.name,
                        onClick = { update(settings.copy(reasoningLevel = level.name)) },
                        label = {
                            Text(
                                level.name.lowercase().replaceFirstChar { c -> c.uppercaseChar() },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                    )
                }
            }
            Text(
                "Deep adds a battery guard: under 20% and unplugged it falls back to Extended.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // web search
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("Internet search", style = MaterialTheme.typography.titleSmall)
                Text(
                    "DuckDuckGo (no API key). Answers cite fetched pages; falls back to model knowledge.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = settings.webSearchEnabled,
                onCheckedChange = { AppGraph.setSearchEnabled(it); update(settings.copy(webSearchEnabled = it)) },
            )
        }

        // large models
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("Show large models", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Bonsai 2.5 27B requires ≥ 12 GB RAM and is hidden by default.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = settings.showLargeModels,
                onCheckedChange = { update(settings.copy(showLargeModels = it)) },
            )
        }

        Text("Model storage", style = MaterialTheme.typography.titleMedium)
        ModelCatalog.ALL.forEach { model ->
            val state = states[model.id]
            val status = state?.status ?: ModelStatus.NOT_DOWNLOADED
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(
                        model.displayName + if (settings.activeModelId == model.id.name) "  (active)" else "",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        status.name.lowercase() +
                            if (model.stockFile.sizeBytes > 0) " · ${model.stockFile.sizeBytes / 1_000_000} MB" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row {
                    if (status == ModelStatus.READY && settings.activeModelId != model.id.name) {
                        TextButton(onClick = {
                            update(settings.copy(activeModelId = model.id.name))
                        }) { Text("Use") }
                    }
                    if (status == ModelStatus.READY) {
                        OutlinedButton(onClick = { AppGraph.downloadRepo.deleteDownloaded(model) }) {
                            Text("Delete")
                        }
                    } else if (status != ModelStatus.TOO_LARGE_FOR_DEVICE) {
                        OutlinedButton(onClick = { AppGraph.downloadRepo.start(model) }) {
                            Text(if (status == ModelStatus.PAUSED) "Resume" else "Download")
                        }
                    }
                }
            }
        }

        Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to chat") }
        Text(
            "About: models are quantized Bonsai GGUF files from Hugging Face, stored in app-private " +
                "storage and verified with SHA-256. Nothing leaves the device except optional search queries.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}
