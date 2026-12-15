package com.bonsai.chat.ui.model

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.download.DownloadEvent
import com.bonsai.chat.download.ModelStatus

/**
 * Dedicated download surface (requirement #1): determinate progress, MB/s,
 * ETA, pause/resume/retry and a discard escape hatch.
 */
@Composable
fun DownloadProgressScreen(onBack: () -> Unit) {
    val states by AppGraph.downloadRepo.states.collectAsState()
    val model = AppGraph.activeModel()
    val state = states[model.id]
    val event = state?.event

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Downloading ${model.displayName}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall)
        Text(
            "${model.hfRepo} · ${model.stockFile.fileName}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        when {
            state?.status == ModelStatus.READY -> {
                Text("Completed — model is ready", color = MaterialTheme.colorScheme.primary)
                Button(onClick = onBack) { Text("Start chatting") }
            }

            else -> {
                val progress: () -> Float = {
                    if (event is DownloadEvent.Progress && event.totalBytes > 0) {
                        event.bytesDone.toFloat() / event.totalBytes.toFloat()
                    } else {
                        0f
                    }
                }
                val done = event is DownloadEvent.Progress || state?.status == ModelStatus.PAUSED
                if (done) {
                    LinearProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                when (event) {
                    is DownloadEvent.Progress -> Text(
                        progressLine(event),
                        style = MaterialTheme.typography.bodyMedium,
                    )

                    DownloadEvent.Verifying -> Text("Verifying checksum…")
                    is DownloadEvent.Failed -> Column {
                        Text(
                            "Failed: ${event.reason}",
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            if (event.retryable) "Retries continue automatically." else "The catalog entry may be stale.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    else -> Text("Preparing download…")
                }

                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (state?.status) {
                        ModelStatus.DOWNLOADING -> Button(onClick = { AppGraph.downloadRepo.pause(model.id) }) {
                            Text("Pause")
                        }

                        ModelStatus.PAUSED, ModelStatus.NOT_DOWNLOADED, ModelStatus.CORRUPT ->
                            Button(onClick = { AppGraph.downloadRepo.start(model) }) {
                                Text(if (state?.status == ModelStatus.PAUSED) "Resume" else "Retry")
                            }

                        else -> Unit
                    }
                    OutlinedButton(onClick = { AppGraph.downloadRepo.discard(model); onBack() }) {
                        Text("Cancel & delete")
                    }
                }
                TextButton(onClick = onBack) { Text("Back to models") }
                Row {
                    Text(
                        "Pausing keeps the partial file; resume continues where it stopped.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(4.dp))
                }
            }
        }
    }
}

private fun progressLine(event: DownloadEvent.Progress): String {
    val mbDone = event.bytesDone / 1_000_000
    val mbTotal = event.totalBytes / 1_000_000
    val pct = if (event.totalBytes > 0) {
        (event.bytesDone * 100 / event.totalBytes).toInt()
    } else {
        0
    }
    val rate = oneDecimal(event.bytesPerSec / 1_000_000.0)
    val eta = if (event.etaSeconds >= 0) {
        " · ETA ${event.etaSeconds / 60}:${(event.etaSeconds % 60).toString().padStart(2, '0')}"
    } else {
        ""
    }
    return "$pct% · ${mbDone}/${mbTotal} MB · ${rate} MB/s$eta"
}
