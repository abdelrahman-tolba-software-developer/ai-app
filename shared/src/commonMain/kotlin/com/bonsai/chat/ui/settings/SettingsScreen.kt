package com.bonsai.chat.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SecureTextField
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.agent.schedule.SchedulePhrases
import com.bonsai.chat.download.ModelState
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.models.BonsaiModel
import com.bonsai.chat.models.ModelCatalog
import com.bonsai.chat.settings.AppSettings
import com.bonsai.chat.speech.PhononVoicePack
import com.bonsai.chat.speech.VoiceMode
import com.bonsai.chat.speech.VoicePackState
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
import com.bonsai.chat.ui.theme.statusColors
import com.bonsai.chat.ui.theme.tabular
import kotlinx.coroutines.launch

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
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenMemory: () -> Unit = {},
    onOpenSchedules: () -> Unit = {},
    onOpenActionLog: () -> Unit = {},
) {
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
            subtitle = "English dictation and read-aloud. Local only: audio is never written to " +
                "a file or uploaded.",
        ) {
            VoiceModePicker(
                mode = settings.voice,
                onMode = { update(settings.copy(voiceMode = it.name)) },
            )
            HorizontalDivider(color = scheme.outlineVariant)
            ToggleRow(
                title = "Read replies aloud",
                description = "Speaks each finished answer. Starting a new message, pressing " +
                    "Stop, or tapping the mic cuts it off.",
                checked = settings.autoSpeakReplies,
                onChecked = { update(settings.copy(autoSpeakReplies = it)) },
            )
            HorizontalDivider(color = scheme.outlineVariant)
            VoiceTestRow(settings.voice)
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

        // The Assistant and Permissions sections sit AFTER the settings every
        // user already knows — reasoning, connectivity, token, voice, catalogue
        // and storage — so an upgrade does not push the familiar controls below
        // two new sections. They are the newest additions and the least used, so
        // they come last rather than first.
        SectionCard(
            title = "Assistant",
            subtitle = "Off by default — with it off this is a plain chat app and nothing acts " +
                "on your behalf. Turning it on adds tools that can open other apps (dialler, " +
                "WhatsApp, Maps, calendar), memory that keeps the facts you ask it to remember, " +
                "plans that survive interruption, and reminders. It asks for nothing when you " +
                "switch it on, and switching it off again never deletes anything already stored.",
        ) {
            ToggleRow(
                title = "Assistant",
                description = if (settings.agentEnabled) {
                    "On. It still asks before anything leaves the app: a confirmation card names " +
                        "the action and its exact details, and nothing runs until you approve. Turn " +
                        "it off to go back to plain chat — stored plans, memories and reminders stay " +
                        "on this device and are reachable again when you turn it on."
                } else {
                    "Off. Replies are ordinary chat; nothing is created, remembered or scheduled."
                },
                checked = settings.agentEnabled,
                onChecked = {
                    AppGraph.setAgentEnabled(it)
                    // One write, not two. setAgentEnabled already persisted the
                    // switch (and the sticky engagement flag) and refreshed the
                    // chat view model, so re-read the fresh settings for the UI
                    // rather than writing a second, possibly stale, copy back.
                    settings = AppGraph.settings()
                },
            )
            HorizontalDivider(color = scheme.outlineVariant)
            NotificationPermissionRow(agentEnabled = settings.agentEnabled)
            // The inspector is reachable only with the assistant on: with it off
            // this is a plain chat app, nothing is stored or retrieved, and there
            // is no memory surface to open. Turning the assistant off never
            // deletes what is stored, so the row simply hides rather than warning.
            if (settings.agentEnabled) {
                HorizontalDivider(color = scheme.outlineVariant)
                MemoryRow(onOpen = onOpenMemory)
                HorizontalDivider(color = scheme.outlineVariant)
                SchedulesRow(onOpen = onOpenSchedules)
                HorizontalDivider(color = scheme.outlineVariant)
                ActionLogRow(onOpen = onOpenActionLog)
            }
        }

        // Every approval the assistant holds, with a Revoke action that takes
        // effect at once (ADR 0005). Shown regardless of the switch above:
        // withdrawing an approval is a user right, not an agent action.
        PermissionsSection()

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

/**
 * OS voice (default) vs. the downloaded Phonon natural voice, as two
 * selectable rows. Choosing Natural before the pack is on disk is allowed —
 * the row offers the download, and replies use the OS voice until it lands.
 */
@Composable
private fun VoiceModePicker(mode: VoiceMode, onMode: (VoiceMode) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val pack by AppGraph.voicePack.state.collectAsState()
    val unsupported = pack as? VoicePackState.Unsupported

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text("Reading voice", style = MaterialTheme.typography.titleSmall)
        ModeRow(
            title = "OS voice (default)",
            detail = "The voice already on your phone. No download, no extra memory. " +
                "For a less robotic sound, install an Enhanced or Premium voice in system settings.",
            selected = mode == VoiceMode.OS,
            onClick = { onMode(VoiceMode.OS) },
        )
        ModeRow(
            title = "Natural voice (Phonon)",
            detail = unsupported?.reason
                ?: "~${PhononVoicePack.totalBytes / 1_000_000} MB download, Apache-2.0. Loaded only while " +
                    "speaking and released after 30 s, so it does not compete with the model for memory.",
            selected = mode == VoiceMode.NATURAL,
            enabled = unsupported == null,
            onClick = { onMode(VoiceMode.NATURAL) },
        ) {
            if (unsupported == null) VoicePackControls(pack, mode)
        }
        if (mode == VoiceMode.NATURAL && pack != VoicePackState.Ready) {
            Text(
                "Using the OS voice until the natural voice is downloaded.",
                style = MaterialTheme.typography.bodySmall,
                color = statusColors.warning,
            )
        }
    }
}

@Composable
private fun ModeRow(
    title: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    trailing: @Composable () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = Shapes.chip,
        color = if (selected) scheme.secondaryContainer.copy(alpha = 0.45f) else scheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, if (selected) scheme.secondary else scheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            verticalAlignment = Alignment.Top,
        ) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) scheme.onSurface else scheme.outline,
                )
                Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                trailing()
            }
        }
    }
}

@Composable
private fun VoicePackControls(pack: VoicePackState, mode: VoiceMode) {
    val scheme = MaterialTheme.colorScheme
    val store = AppGraph.voicePack
    when (pack) {
        VoicePackState.Ready -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Tag("Downloaded", statusColors.successContainer, statusColors.onSuccessContainer)
            TextButton(
                onClick = { store.delete() },
                colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
            ) { Text("Delete voice") }
        }

        is VoicePackState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            LinearProgressIndicator(
                progress = { if (pack.totalBytes > 0) pack.bytesDone.toFloat() / pack.totalBytes else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${humanBytes(pack.bytesDone)} / ${humanBytes(pack.totalBytes)}",
                    // tabular-nums: this line is rewritten on every progress event,
                    // so the "Pause" button must not slide as the digit count shifts.
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { store.cancel() }) { Text("Pause") }
            }
        }

        is VoicePackState.Failed -> Column {
            Text(pack.reason, style = MaterialTheme.typography.bodySmall, color = scheme.error)
            TextButton(onClick = { store.download() }) { Text("Retry download") }
        }

        VoicePackState.NotDownloaded -> Button(
            onClick = { store.download() },
            shape = Shapes.pill,
            modifier = Modifier.height(40.dp),
        ) {
            Text(
                if (mode == VoiceMode.NATURAL) "Download voice" else "Download voice (${humanBytes(PhononVoicePack.totalBytes)})",
                style = MaterialTheme.typography.labelLarge,
            )
        }

        is VoicePackState.Unsupported -> Unit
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
private fun VoiceTestRow(mode: VoiceMode) {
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
                        speech.speakNow(
                            if (mode == VoiceMode.NATURAL) {
                                "This is the natural voice. It runs on your phone and lets go of its memory when it stops talking."
                            } else {
                                "Bonsai reads answers with the English voice already on your phone."
                            },
                        )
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

/**
 * The deliberate, gated foreground path to notification authorization.
 *
 * The row is the only place the app asks for permission to post notifications,
 * and it asks only when the user taps Allow with the assistant on. Nothing is
 * requested from a background pass and nothing is requested as a side effect of
 * arming a reminder — with the assistant off the row explains that notifications
 * belong to the assistant and offers no button. A reminder that cannot post a
 * notification still fires as an in-app banner, so allowing is optional.
 */
@Composable
private fun NotificationPermissionRow(agentEnabled: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val authorized by AppGraph.notificationAuthorized.collectAsState()

    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text("Notifications", style = MaterialTheme.typography.titleSmall)
                if (agentEnabled) {
                    // Reflect the real authorization state at a glance, not only in
                    // body copy: green once the OS has granted posting, neutral when
                    // it has not. The Allow button is the deliberate, foreground path
                    // from one to the other — so the pill and the button never disagree.
                    Tag(
                        text = if (authorized) "Allowed" else "Not allowed",
                        container = if (authorized) statusColors.successContainer else scheme.surfaceVariant,
                        contentColor = if (authorized) statusColors.onSuccessContainer else scheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                if (agentEnabled) {
                    SchedulePhrases.notificationsBody(authorized)
                } else {
                    "Turn the assistant on to allow reminder notifications."
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
        // The button appears only with the assistant on and only while
        // unauthorized, so the request is always a deliberate foreground tap.
        if (agentEnabled && !authorized) {
            Button(
                onClick = { scope.launch { AppGraph.requestNotificationAuthorization() } },
                shape = Shapes.chip,
                modifier = Modifier.height(40.dp),
            ) { Text("Allow", style = MaterialTheme.typography.labelMedium) }
        }
    }
}

/**
 * The tappable row into the memory inspector. Shown only with the assistant on
 * (see the Assistant section), so it never opens a surface over a store the gate
 * has not been asked to build. It states plainly that opening it changes nothing
 * — the inspector is where you look, edit and forget, and forgetting there is a
 * restorable tombstone, never an erasure.
 */
@Composable
private fun MemoryRow(onOpen: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Memory", style = MaterialTheme.typography.titleSmall)
            Text(
                "See, edit, forget and export everything the assistant remembers about you. " +
                    "Forgetting here is restorable for 30 days, never an erasure.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
        ChevronIcon(size = 20.dp)
    }
}

/**
 * Navigation row to the schedules screen. Shown only while the assistant is on,
 * matching the memory row's gating: with the assistant off there is nothing armed
 * and no schedule surface to open.
 */
@Composable
private fun SchedulesRow(onOpen: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Schedules", style = MaterialTheme.typography.titleSmall)
            Text(
                "Every reminder and automation the assistant has armed, with its " +
                    "mode, next fire time and state. Cancel is immediate.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
        ChevronIcon(size = 20.dp)
    }
}

/**
 * Navigation row to the action log. Shown only while the assistant is on: the
 * log is derived from persisted plans, and with the assistant off no plan is
 * created or dispatched, so there is nothing to show.
 */
@Composable
private fun ActionLogRow(onOpen: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Action log", style = MaterialTheme.typography.titleSmall)
            Text(
                "Everything the assistant attempted, grouped by day. Each line " +
                    "says what actually happened — an unverifiable hand-off is " +
                    "never shown as completed.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
        ChevronIcon(size = 20.dp)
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
                // tabular-nums: a row of three measurements, so the digits hold
                // width and the line reads as a spec sheet rather than prose.
                style = MaterialTheme.typography.bodySmall.tabular(),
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
