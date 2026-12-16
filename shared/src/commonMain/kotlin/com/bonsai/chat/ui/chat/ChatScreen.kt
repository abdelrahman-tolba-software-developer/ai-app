package com.bonsai.chat.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.chat.ChatRoleDto
import com.bonsai.chat.chat.StoredMessage
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.platform.deviceRamGb
import com.bonsai.chat.thinking.ReasoningLevel
import com.bonsai.chat.ui.common.DownloadProgressBlock
import com.bonsai.chat.ui.common.IconTap
import com.bonsai.chat.ui.common.TypingDots
import com.bonsai.chat.ui.common.humanBytes
import com.bonsai.chat.ui.common.quantOf
import com.bonsai.chat.ui.theme.ChevronIcon
import com.bonsai.chat.ui.theme.LeafIcon
import com.bonsai.chat.ui.theme.MicIcon
import com.bonsai.chat.ui.theme.SendIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.SignalIcon
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.StopIcon
import com.bonsai.chat.ui.theme.TuneIcon
import com.bonsai.chat.ui.theme.WarningIcon
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Main chat surface (requirement #6): streaming messages, reasoning-level
 * segmented control, per-message search override, stop button.
 *
 * Recomposition discipline (plan §Compose UI): the streaming row is built from
 * two mutableStateOf strings, so token deltas recompose only that one Text;
 * finished messages are immutable and keyed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    snackbar: SnackbarHostState,
    onManageModels: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val vm = AppGraph.chat
    val ui by vm.state.collectAsState()
    val downloadStates by AppGraph.downloadRepo.states.collectAsState()
    val speech = AppGraph.speech
    val listening by speech.isListening.collectAsState()
    val speakingNow by speech.isSpeaking.collectAsState()
    val voiceNotice by speech.notice.collectAsState()
    val scheme = MaterialTheme.colorScheme
    var input by remember { mutableStateOf("") }
    /**
     * Text that was in the composer when dictation started. Each partial is
     * written as `voiceBase + hypothesis`, so the live transcript can replace
     * itself freely without eating anything the user typed earlier.
     */
    var voiceBase by remember { mutableStateOf("") }
    var searchOverride by remember { mutableStateOf<Boolean?>(null) }
    val expandedThinking = remember { mutableStateListOf<String>() }
    val listState = rememberLazyListState()
    val settings = AppGraph.settings()
    val model = AppGraph.activeModel()

    val activeModelState = downloadStates[settings.activeModel]
    val bannerVisible = activeModelState != null &&
        activeModelState.status != ModelStatus.READY &&
        activeModelState.status != ModelStatus.TOO_LARGE_FOR_DEVICE

    // ---- auto-scroll that respects the reader ------------------------------
    // Unstick only when the visible window moves *up* the list. A programmatic
    // jump to the bottom never decreases firstVisibleItemIndex, so this cannot
    // fire on our own scroll and fight the user mid-stream.
    var stickToBottom by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        var previous = listState.firstVisibleItemIndex
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { index ->
                if (index < previous) stickToBottom = false
                previous = index
            }
    }
    // Restick once the user scrolls all the way back down. `canScrollForward`
    // is false exactly when the viewport already shows the last item, which is
    // cheaper and steadier than measuring the layout info by hand.
    LaunchedEffect(listState) {
        snapshotFlow { listState.canScrollForward }
            .distinctUntilChanged()
            .collect { if (!it) stickToBottom = true }
    }
    val lastLength = ui.streamingThinking.length + ui.streamingAnswer.length +
        (ui.conversation?.messages?.lastOrNull()?.content?.length ?: 0)
    LaunchedEffect(stickToBottom, lastLength, ui.conversation?.messages?.size) {
        if (stickToBottom && (ui.isGenerating || bannerVisible)) {
            // MAX_VALUE on both axes clamps to the very bottom, so a streaming
            // row taller than the viewport still tracks its newest line.
            listState.scrollToItem(index = Int.MAX_VALUE, scrollOffset = Int.MAX_VALUE)
        }
    }

    // Toasts were previously computed and silently dropped; surface them.
    ui.toast?.let { message ->
        LaunchedEffect(message) {
            snackbar.showSnackbar(message)
            vm.consumeToast()
        }
    }

    // Voice failures are the user's only clue that a tap did nothing, so they
    // get the same treatment as a toast rather than a silent return.
    voiceNotice?.let { message ->
        LaunchedEffect(message) {
            snackbar.showSnackbar(message)
            speech.consumeNotice()
        }
    }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || !AppGraph.activeModelReady()) return
        stickToBottom = true
        vm.send(text, overrideSearchEnabled = searchOverride)
        input = ""
    }

    fun startDictation() {
        voiceBase = input.trim()
        speech.startListening(
            onPartial = { text -> input = "$voiceBase $text".trim() },
            onResult = { text -> input = "$voiceBase $text".trim() },
        )
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        // ---- top bar --------------------------------------------------------
        val scrolled by remember { derivedStateOf { listState.canScrollBackward } }
        val elevation by animateDpAsState(
            targetValue = if (scrolled) 6.dp else 0.dp,
            animationSpec = tween(180),
            label = "barElevation",
        )
        Surface(
            color = scheme.surface,
            contentColor = scheme.onSurface,
            shadowElevation = elevation,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTap(onClick = onManageModels, tint = scheme.onSurface) {
                    ChevronIcon(size = 22.dp, tint = scheme.onSurface)
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = Spacing.sm),
                ) {
                    Text(model.displayName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${quantOf(model.stockFile)} · ${humanBytes(model.stockFile.sizeBytes)} · " +
                            "on-device · ${deviceRamGb()} GB",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                IconTap(onClick = onOpenSettings) { TuneIcon(size = 21.dp, tint = scheme.onSurfaceVariant) }
            }
        }

        // ---- download banner ------------------------------------------------
        AnimatedVisibility(
            visible = bannerVisible,
            enter = fadeIn(tween(200)) + slideInVertically(tween(200)) { -it },
            exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it },
        ) {
            Surface(
                onClick = onOpenDownloads,
                color = scheme.secondaryContainer,
                contentColor = scheme.onSecondaryContainer,
                shape = Shapes.section,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.md, vertical = Spacing.xs),
            ) {
                Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Model ${activeModelState?.status?.name?.lowercase()?.replace('_', ' ')}",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text("View", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                    }
                    DownloadProgressBlock(
                        event = activeModelState?.event,
                        status = activeModelState?.status ?: ModelStatus.NOT_DOWNLOADED,
                        showStats = false,
                    )
                }
            }
        }

        // ---- messages -------------------------------------------------------
        Box(Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = Spacing.md,
                    end = Spacing.md,
                    top = Spacing.md,
                    bottom = Spacing.sm,
                ),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                val messages = ui.conversation?.messages ?: emptyList()
                if (messages.isEmpty() && !ui.isGenerating) {
                    item(key = "empty") { EmptyState(onManageModels) }
                }
                items(messages, key = { "m-${it.timestampMs}-${it.role}-${it.content.length}" }) { msg ->
                    val speakable = msg.role == ChatRoleDto.ASSISTANT && msg.content.isNotBlank()
                    // `speakingNow` is observed above, so this read recomposes
                    // with it and stays consistent for the whole list.
                    val playing = speakable && speakingNow && speech.isSpeakingThis(msg.content)
                    MessageBubble(
                        message = msg,
                        thinkingCollapsed = msg.id() !in expandedThinking,
                        onToggleThinking = {
                            val key = msg.id()
                            if (key in expandedThinking) expandedThinking.remove(key) else expandedThinking.add(key)
                        },
                        speakable = speakable,
                        speaking = playing,
                        onSpeakToggle = {
                            if (playing) speech.stopSpeaking() else speech.speakNow(msg.content)
                        },
                        modifier = Modifier.animateItem(),
                    )
                }
                if (ui.isGenerating || ui.error != null) {
                    item(key = "streaming") {
                        StreamingRow(
                            thinking = ui.streamingThinking,
                            answer = ui.streamingAnswer,
                            collapsed = ui.isThinkingCollapsed,
                            onToggleThinking = { vm.setThinkingCollapsed(!ui.isThinkingCollapsed) },
                            error = ui.error,
                        )
                    }
                }
            }
        }

        ui.searchNotice?.let {
            Row(
                Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SignalIcon(size = 14.dp, tint = scheme.tertiary)
                Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.tertiary)
            }
        }

        // ---- composer -------------------------------------------------------
        Surface(
            color = scheme.surface,
            contentColor = scheme.onSurface,
            border = BorderStroke(1.dp, scheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)) {
                // reasoning levels (requirement #5) — scrollable so four chips
                // never truncate at accessibility font sizes
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    ReasoningLevel.entries.forEach { level ->
                        FilterChip(
                            selected = settings.reasoningLevel == level.name,
                            onClick = {
                                AppGraph.updateSettings(settings.copy(reasoningLevel = level.name))
                                vm.refreshSettings()
                            },
                            shape = Shapes.chip,
                            label = { Text(level.label(), style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth().padding(top = Spacing.sm),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    SearchToggle(
                        enabled = searchOverride ?: settings.webSearchEnabled,
                        overridden = searchOverride != null,
                        onClick = {
                            searchOverride = when (searchOverride) {
                                null -> !settings.webSearchEnabled
                                true -> false
                                false -> null
                            }
                        },
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    TextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(max = 148.dp),
                        placeholder = { Text(if (listening) "Listening…" else "Message") },
                        shape = Shapes.field,
                        maxLines = 4,
                        textStyle = MaterialTheme.typography.bodyLarge,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = scheme.surfaceVariant.copy(alpha = 0.55f),
                            unfocusedContainerColor = scheme.surfaceVariant.copy(alpha = 0.55f),
                            disabledContainerColor = scheme.surfaceVariant.copy(alpha = 0.3f),
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    when {
                        // While the mic is open this button is the only way to
                        // close it, so it stays filled and unmistakably active.
                        listening -> Surface(
                            onClick = { speech.stopListening() },
                            shape = CircleShape,
                            color = scheme.primary,
                            contentColor = scheme.onPrimary,
                            modifier = Modifier.size(52.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                MicIcon(size = 23.dp, tint = scheme.onPrimary, level = 1f)
                            }
                        }

                        ui.isGenerating -> Surface(
                            onClick = { vm.stopGeneration() },
                            shape = CircleShape,
                            color = scheme.errorContainer,
                            contentColor = scheme.onErrorContainer,
                            modifier = Modifier.size(52.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                StopIcon(size = 20.dp, tint = scheme.onErrorContainer)
                            }
                        }

                        else -> {
                            val canSend = input.isNotBlank() && AppGraph.activeModelReady()
                            Surface(
                                // One trailing button, two jobs: send what is
                                // there, or dictate when there is nothing yet.
                                onClick = { if (canSend) send() else startDictation() },
                                shape = CircleShape,
                                color = if (canSend) scheme.primary else scheme.surfaceVariant,
                                contentColor = if (canSend) scheme.onPrimary else scheme.outline,
                                modifier = Modifier.size(52.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (canSend) {
                                        SendIcon(size = 21.dp, tint = scheme.onPrimary)
                                    } else {
                                        MicIcon(size = 22.dp, tint = scheme.outline)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EmptyState(onManageModels: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 72.dp, start = Spacing.xl, end = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            color = scheme.primaryContainer,
            shape = CircleShape,
            modifier = Modifier.size(64.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                LeafIcon(size = 30.dp, tint = scheme.onPrimaryContainer)
            }
        }
        Spacer(Modifier.height(Spacing.lg))
        Text("Ask anything", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(Spacing.xs))
        Text(
            "Inference runs entirely on this device. Nothing you type leaves the phone — " +
                "unless you turn on web search.",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Spacing.md))
        Surface(
            onClick = onManageModels,
            color = Color.Transparent,
            contentColor = scheme.primary,
            shape = Shapes.chip,
        ) {
            Text(
                "Change model",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchToggle(enabled: Boolean, overridden: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = Shapes.chip,
        color = if (enabled) scheme.tertiaryContainer else scheme.surfaceVariant.copy(alpha = 0.6f),
        contentColor = if (enabled) scheme.onTertiaryContainer else scheme.onSurfaceVariant,
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.md, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SignalIcon(size = 15.dp)
            Text(
                if (enabled) "Search on" else "Search off",
                style = MaterialTheme.typography.labelMedium,
            )
            if (overridden) {
                Text("·", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun StreamingRow(
    thinking: String,
    answer: String,
    collapsed: Boolean,
    onToggleThinking: () -> Unit,
    error: String?,
) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        if (thinking.isNotEmpty()) {
            ThinkingSection(
                text = thinking,
                collapsed = collapsed,
                streaming = answer.isEmpty(),
                onToggle = onToggleThinking,
            )
        }
        if (answer.isNotEmpty()) {
            MessageBubble(
                message = StoredMessage(
                    role = ChatRoleDto.ASSISTANT,
                    content = answer,
                    timestampMs = -1,
                ),
                thinkingCollapsed = true,
                onToggleThinking = onToggleThinking,
                streaming = true,
            )
        } else if (thinking.isEmpty()) {
            // tokens have not landed yet: show that work is happening rather
            // than a frozen screen
            Surface(
                color = scheme.surface,
                shape = Shapes.bubbleAssistant,
                border = BorderStroke(1.dp, scheme.outlineVariant),
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TypingDots(dotColor = scheme.primary)
                    Text(
                        "Warming up the model",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (error != null) {
            Row(
                Modifier.padding(top = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.Top,
            ) {
                WarningIcon(size = 15.dp, tint = scheme.error)
                Text(error, color = scheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun ReasoningLevel.label(): String = when (this) {
    ReasoningLevel.QUICK -> "Quick"
    ReasoningLevel.STANDARD -> "Standard"
    ReasoningLevel.EXTENDED -> "Extended"
    ReasoningLevel.DEEP -> "Deep"
}

/** Stable per-message key for the thinking-expand set. */
private fun StoredMessage.id(): String = "$timestampMs-$role-${content.length}"
