package com.bonsai.chat.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecureTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.download.ModelState
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.models.BonsaiModel
import com.bonsai.chat.models.ModelCatalog
import com.bonsai.chat.settings.AppSettings
import com.bonsai.chat.thinking.ReasoningLevel
import com.bonsai.chat.ui.common.IconTap
import com.bonsai.chat.ui.common.ScreenPadding
import com.bonsai.chat.ui.common.SectionCard
import com.bonsai.chat.ui.common.StatusBadge
import com.bonsai.chat.ui.common.Tag
import com.bonsai.chat.ui.common.humanBytes
import com.bonsai.chat.ui.common.pressScale
import com.bonsai.chat.ui.common.quantOf
import com.bonsai.chat.ui.common.rememberPressSource
import com.bonsai.chat.ui.theme.ChevronIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing

/**
 * Settings (plan §Compose UI): reasoning default, global web search, a
 * Hugging Face read token for the gated weight repos, large-model visibility,
 * and per-model storage management.
 *
 * Grouped into titled sections rather than a flat stack: most groups are a
 * single control each, so without containers the screen read as an
 * undifferentiated list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val states by AppGraph.downloadRepo.states.collectAsState()
    val scheme = MaterialTheme.colorScheme
    var settings by remember { mutableStateOf(AppGraph.settings()) }
    val backSource = rememberPressSource()

    fun update(next: AppSettings) {
        settings = next
        AppGraph.updateSettings(next)
        AppGraph.chat.refreshSettings()
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.xl),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTap(onClick = onBack) { ChevronIcon(size = 22.dp) }
            Spacer(Modifier.width(Spacing.sm))
            Column(Modifier.weight(1f)) {
                Text("Settings", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Everything below applies to the next reply.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }

        SectionCard(
            title = "Reasoning",
            subtitle = "How long the model thinks before answering. Deep adds a battery " +
                "guard: under 20% and unplugged it falls back to Extended.",
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                ReasoningLevel.entries.forEach { level ->
                    FilterChip(
                        selected = settings.reasoningLevel == level.name,
                        onClick = { update(settings.copy(reasoningLevel = level.name)) },
                        shape = Shapes.chip,
                        label = {
                            Text(
                                level.name.lowercase().replaceFirstChar { c -> c.uppercaseChar() },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                    )
                }
            }
        }

        SectionCard(title = "Connectivity") {
            ToggleRow(
                title = "Internet search",
                description = "DuckDuckGo, no API key. Answers cite fetched pages and fall " +
                    "back to model knowledge when a lookup fails.",
                checked = settings.webSearchEnabled,
                onChecked = {
                    AppGraph.setSearchEnabled(it)
                    update(settings.copy(webSearchEnabled = it))
                },
            )
        }

        SectionCard(
            title = "Hugging Face access",
            subtitle = "Bonsai weights sit in gated repositories: Hugging Face rejects the " +
                "download until a read token is saved here. Create one at hf.co/settings/tokens. " +
                "It is stored only in this app's private storage and sent only to huggingface.co.",
        ) {
            val saveSource = rememberPressSource()

            // Re-keyed on the stored token so saving or removing one resets the
            // field without reaching into TextFieldBuffer internals.
            key(settings.hfToken) {
                val field = rememberTextFieldState(settings.hfToken)
                val typed = field.text.toString()

                // SecureTextField rather than TextField + PasswordVisualTransformation:
                // the latter is deprecated in this Compose version, and the secure
                // variant forces a password keyboard so iOS neither autocapitalises
                // nor autocorrects the token out of validity.
                SecureTextField(
                    state = field,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("hf_…") },
                    shape = Shapes.field,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = scheme.surfaceVariant.copy(alpha = 0.55f),
                        unfocusedContainerColor = scheme.surfaceVariant.copy(alpha = 0.55f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { update(settings.copy(hfToken = typed.trim())) },
                        enabled = typed.trim() != settings.hfToken,
                        interactionSource = saveSource,
                        shape = Shapes.chip,
                        modifier = Modifier.height(44.dp).pressScale(saveSource),
                    ) { Text("Save token", style = MaterialTheme.typography.labelLarge) }

                    if (settings.hfToken.isNotBlank()) {
                        TextButton(
                            onClick = { update(settings.copy(hfToken = "")) },
                            colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
                        ) { Text("Remove", fontWeight = FontWeight.Medium) }
                    }
                }
            }

            Text(
                if (settings.hfToken.isBlank()) {
                    "No token saved — gated models fail with a 401 before any bytes move."
                } else {
                    "Token saved (${tokenHint(settings.hfToken)}). Retry the download to continue."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (settings.hfToken.isBlank()) scheme.error else scheme.primary,
            )
        }

        SectionCard(
            title = "Voice",
            subtitle = "English dictation and read-aloud through the operating system's own " +
                "speech stack. Local only: audio is never written to a file or uploaded.",
        ) {
            ToggleRow(
                title = "Read replies aloud",
                description = "Speaks each finished answer. Starting a new message, pressing " +
                    "Stop, or tapping the mic cuts it off.",
                checked = settings.autoSpeakReplies,
                onChecked = { update(settings.copy(autoSpeakReplies = it)) },
            )
            HorizontalDivider(color = scheme.outlineVariant)
            VoiceTestRow()
        }

        SectionCard(title = "Model catalogue") {
            ToggleRow(
                title = "Show large models",
                description = "Reveals Bonsai 2.5 27B, which needs at least 12 GB of RAM and " +
                    "is hidden by default on every device.",
                checked = settings.showLargeModels,
                onChecked = { update(settings.copy(showLargeModels = it)) },
            )
        }

        SectionCard(
            title = "Storage",
            subtitle = "Weights live in app-private storage and are checksum-verified on arrival.",
        ) {
            ModelCatalog.ALL.forEachIndexed { index, model ->
                if (index > 0) {
                    HorizontalDivider(color = scheme.outlineVariant)
                }
                StorageRow(
                    model = model,
                    state = states[model.id],
                    isActive = settings.activeModelId == model.id.name,
                    onUse = { update(settings.copy(activeModelId = model.id.name)) },
                )
            }
        }

        Button(
            onClick = onBack,
            interactionSource = backSource,
            shape = Shapes.field,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .pressScale(backSource),
        ) { Text("Back to chat", style = MaterialTheme.typography.labelLarge) }

        Text(
            "Nothing leaves the device except optional search queries. Models are quantized " +
                "Bonsai GGUF files pulled from Hugging Face.",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.outline,
        )
    }
}

/** Identifies a stored token without putting it on screen: "ends …4f2a". */
private fun tokenHint(token: String): String {
    val trimmed = token.trim()
    return if (trimmed.length <= 6) "short token" else "ends …${trimmed.takeLast(4)}"
}

/**
 * Live check of both OS voices without needing a model loaded: say one sample
 * sentence, or dictate one line back. The transcripts and any failure land as
 * text here, since Settings has no snackbar host of its own.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoiceTestRow() {
    val scheme = MaterialTheme.colorScheme
    val speech = AppGraph.speech
    val speaking by speech.isSpeaking.collectAsState()
    val listening by speech.isListening.collectAsState()
    val notice by speech.notice.collectAsState()
    var heard by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(notice) {
        notice?.let {
            status = it
            speech.consumeNotice()
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text("Test on this device", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            OutlinedButton(
                onClick = {
                    if (speaking) {
                        speech.stopSpeaking()
                    } else {
                        heard = ""
                        speech.speakNow("Bonsai reads answers with the English voice already on your phone.")
                    }
                },
                shape = Shapes.field,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
            ) { Text(if (speaking) "Stop" else "Speak sample", style = MaterialTheme.typography.labelMedium) }
            OutlinedButton(
                onClick = {
                    if (listening) {
                        speech.stopListening()
                    } else {
                        heard = ""
                        speech.startListening(
                            onPartial = { text -> heard = text },
                            onResult = { text -> heard = text },
                        )
                    }
                },
                shape = Shapes.field,
                colors = if (listening) {
                    ButtonDefaults.outlinedButtonColors(containerColor = scheme.primaryContainer)
                } else {
                    ButtonDefaults.outlinedButtonColors()
                },
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
            ) { Text(if (listening) "Stop" else "Dictate", style = MaterialTheme.typography.labelMedium) }
        }
        when {
            listening -> Text("Listening — speak now.", style = MaterialTheme.typography.bodySmall, color = scheme.primary)
            heard.isNotEmpty() -> Text("Heard: “$heard”", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            status != null -> Text(status.orEmpty(), style = MaterialTheme.typography.bodySmall, color = scheme.error)
            speaking -> Text("Reading the sample aloud.", style = MaterialTheme.typography.bodySmall, color = scheme.primary)
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StorageRow(
    model: BonsaiModel,
    state: ModelState?,
    isActive: Boolean,
    onUse: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = state?.status ?: ModelStatus.NOT_DOWNLOADED
    val actionSource = rememberPressSource()

    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.md)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                model.displayName,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            if (isActive) {
                Tag("Active", scheme.primaryContainer, scheme.onPrimaryContainer)
                Spacer(Modifier.width(Spacing.sm))
            }
            StatusBadge(status)
        }
        Spacer(Modifier.height(Spacing.xs))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${quantOf(model.stockFile)} · ${humanBytes(model.stockFile.sizeBytes)} · " +
                    "needs ${model.minRamGb} GB",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            when (status) {
                ModelStatus.READY -> {
                    if (!isActive) {
                        TextButton(onClick = onUse) { Text("Use") }
                    }
                    Spacer(Modifier.width(Spacing.xs))
                    TextButton(
                        onClick = { AppGraph.downloadRepo.deleteDownloaded(model) },
                        colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
                    ) { Text("Delete") }
                }

                ModelStatus.TOO_LARGE_FOR_DEVICE -> TextButton(
                    onClick = {
                        AppGraph.allowOversized(model)
                        AppGraph.downloadRepo.start(model)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
                ) { Text("Force download", fontWeight = FontWeight.Medium) }

                ModelStatus.DOWNLOADING -> TextButton(
                    onClick = { AppGraph.downloadRepo.pause(model.id) },
                ) { Text("Pause") }

                else -> Button(
                    onClick = { AppGraph.downloadRepo.start(model) },
                    interactionSource = actionSource,
                    shape = Shapes.chip,
                    modifier = Modifier.height(40.dp).pressScale(actionSource),
                ) {
                    Text(
                        if (status == ModelStatus.PAUSED) "Resume" else "Download",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}
