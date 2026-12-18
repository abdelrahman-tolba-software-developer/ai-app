package com.bonsai.chat.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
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
import com.bonsai.chat.chat.ToolStep
import com.bonsai.chat.chat.ToolStepStatus
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.platform.currentTimeMillis
import com.bonsai.chat.settings.AppSettings
import com.bonsai.chat.thinking.ReasoningLevel
import com.bonsai.chat.ui.common.DownloadProgressBlock
import com.bonsai.chat.ui.common.VoiceWave
import com.bonsai.chat.ui.common.greeting
import com.bonsai.chat.ui.common.quantOf
import com.bonsai.chat.ui.theme.LeafIcon
import com.bonsai.chat.ui.theme.MicIcon
import com.bonsai.chat.ui.theme.Motion
import com.bonsai.chat.ui.theme.SendIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.SignalIcon
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.StopIcon
import com.bonsai.chat.ui.theme.WarningIcon
import com.bonsai.chat.ui.theme.statusColors
import com.bonsai.chat.ui.theme.tabular
import com.bonsai.chat.ui.shell.CompanionAvatar
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The Chat tab (requirement #6), in the Lumi "chat & voice workspace" layout:
 * streaming messages with step chips and the reasoning card, then the composer
 * dock with the reasoning controls above it.
 *
 * The shared header and the bottom nav are the shell's job
 * ([com.bonsai.chat.ui.shell.LumiTopBar] / [com.bonsai.chat.ui.shell.LumiBottomBar]),
 * and voice mode is its own tab, so neither is drawn here. The draft text, the
 * per-turn search override and the set of expanded reasoning cards are hoisted
 * into [com.bonsai.chat.ui.App] for the same reason: switching tabs disposes this
 * composable, and a half-typed message surviving a glance at the briefing is the
 * least the shell can do.
 *
 * Recomposition discipline (plan §Compose UI): the streaming row is built from
 * two mutableStateOf strings, so token deltas recompose only that one Text;
 * finished messages are immutable and keyed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    input: String,
    onInputChange: (String) -> Unit,
    searchOverride: Boolean?,
    onSearchOverrideChange: (Boolean?) -> Unit,
    expandedThinking: SnapshotStateList<String>,
    onManageModels: () -> Unit,
    onOpenDownloads: () -> Unit,
    onGoVoice: () -> Unit,
) {
    val vm = AppGraph.chat
    val ui by vm.state.collectAsState()
    // The confirmation card the assistant raises before an externally visible
    // action runs. Null except while a dispatch is waiting on the user, and only
    // ever published from inside the gate — so with the assistant off it stays
    // null and no card appears (ADR 0005).
    val pendingConfirmation by AppGraph.confirmationController.pending.collectAsState()
    // The active plan the assistant is running (ticket 16). Null except while a
    // plan is live or freshly terminal, and only ever published from inside the
    // gate — so with the assistant off it stays null and no card appears. The
    // orchestrator resolves its store lazily, so observing this never indexes the
    // plan directory on a cold start.
    val activePlan by AppGraph.planOrchestrator.activePlan.collectAsState()
    val downloadStates by AppGraph.downloadRepo.states.collectAsState()
    val speech = AppGraph.speech
    val speakingNow by speech.isSpeaking.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    var settings by remember { mutableStateOf(AppGraph.settings()) }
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

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || !AppGraph.activeModelReady()) return
        stickToBottom = true
        vm.send(text, overrideSearchEnabled = searchOverride)
        onInputChange("")
    }

    fun updateSettings(next: AppSettings) {
        settings = next
        AppGraph.updateSettings(next)
        vm.refreshSettings()
    }

    Column(Modifier.fillMaxSize().imePadding()) {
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
                shape = Shapes.card,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.screen, vertical = Spacing.xs),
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
                    start = Spacing.screen,
                    end = Spacing.screen,
                    top = Spacing.lg,
                    bottom = Spacing.sm,
                ),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                val messages = ui.conversation?.messages ?: emptyList()
                if (messages.isEmpty() && !ui.isGenerating) {
                    item(key = "empty") {
                        EmptyState(
                            onManageModels = onManageModels,
                            onPrompt = onInputChange,
                            onVoice = onGoVoice,
                        )
                    }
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
                            steps = ui.streamingSteps,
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
                Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SignalIcon(size = 14.dp, tint = statusColors.warning)
                Text(it, style = MaterialTheme.typography.bodySmall, color = statusColors.warning)
            }
        }

        // The single honest line an off-state turn carries: one sentence, no
        // icon and no colour alarm, because an off assistant is the default
        // state of the app rather than a failure.
        ui.agentNotice?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs),
            )
        }

        // ---- plan card (ticket 16) ----------------------------------------
        // One ordered multi-app workflow the user can watch: each step's phase,
        // its honest outcome and the sentence that goes with it, then the report
        // generated from records once the plan is terminal. It appears only while
        // a plan is live or freshly finished, and only ever from inside the gate.
        // A Cancel tap travels to the orchestrator, which abandons every pending
        // step and leaves settled work untouched.
        AnimatedVisibility(
            visible = activePlan != null,
            enter = fadeIn(tween(200)) + slideInVertically(tween(200)) { it },
            exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { it },
        ) {
            activePlan?.let { plan ->
                PlanCard(
                    plan = plan,
                    onCancel = { AppGraph.scope.launch { AppGraph.planOrchestrator.cancelActive() } },
                    modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs),
                )
            }
        }

        // ---- confirmation card (ADR 0001, ADR 0005) -----------------------
        // Sits above the composer so the resolved action and its three decisions
        // are the last thing the user reads before answering. It appears only
        // while a dispatch waits on the user; a tap travels back through the
        // controller and the turn resumes on its own coroutine.
        AnimatedVisibility(
            visible = pendingConfirmation != null,
            enter = fadeIn(tween(200)) + slideInVertically(tween(200)) { it },
            exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { it },
        ) {
            pendingConfirmation?.let { pending ->
                ConfirmationCard(
                    pending = pending,
                    onDecide = { AppGraph.confirmationController.decide(it) },
                    modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs),
                )
            }
        }

        // ---- composer dock (Lumi chat + voice composer) ---------------------
        Surface(
            color = scheme.surface,
            contentColor = scheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                HorizontalDivider(color = scheme.outlineVariant)
                // reasoning levels + search as one scrollable chip row, so the
                // controls never truncate at accessibility font sizes
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = Spacing.screen, end = Spacing.screen, top = Spacing.md, bottom = Spacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The quant sits here rather than on the header's identity line:
                    // it is a property of the weights currently loaded, not of who
                    // you are talking to. Tapping it goes to the picker.
                    LumiChip(
                        text = "${model.displayName} · ${quantOf(AppGraph.downloader.fileFor(model))}",
                        selected = false,
                        onClick = onManageModels,
                        leading = { LeafIcon(size = 15.dp, tint = scheme.primary) },
                    )
                    SearchToggle(
                        enabled = searchOverride ?: settings.webSearchEnabled,
                        overridden = searchOverride != null,
                        onClick = {
                            onSearchOverrideChange(
                                when (searchOverride) {
                                    null -> !settings.webSearchEnabled
                                    true -> false
                                    false -> null
                                },
                            )
                        },
                    )
                    ReasoningLevel.entries.forEach { level ->
                        LumiChip(
                            text = level.label(),
                            selected = settings.reasoningLevel == level.name,
                            onClick = { updateSettings(settings.copy(reasoningLevel = level.name)) },
                        )
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = Spacing.screen, end = Spacing.screen, bottom = Spacing.md),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    TextField(
                        value = input,
                        onValueChange = onInputChange,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp, max = 148.dp)
                            .border(1.dp, scheme.outlineVariant, Shapes.pill),
                        placeholder = { Text("Message Lumi or tap the mic…", style = MaterialTheme.typography.bodyMedium) },
                        // `rounded-full` in the mockup: one line is a pill, and the
                        // field only grows into a stadium when the draft runs long.
                        shape = Shapes.pill,
                        maxLines = 4,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = scheme.surfaceContainerLowest,
                            unfocusedContainerColor = scheme.surfaceContainerLowest,
                            disabledContainerColor = scheme.surfaceContainerLow,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                    )
                    // The mockup's trailing control is `w-11` — 44dp — and the field
                    // beside it is fluid. Keeping the three dock actions at one size
                    // is what makes the row read as a hierarchy rather than as three
                    // equal buttons; the 40dp attach glyph is deliberately absent,
                    // because there is no file picker behind it.
                    when {
                        ui.isGenerating -> Surface(
                            onClick = { vm.stopGeneration() },
                            shape = CircleShape,
                            color = scheme.errorContainer,
                            contentColor = scheme.onErrorContainer,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                StopIcon(size = 20.dp, tint = scheme.onErrorContainer)
                            }
                        }

                        input.isNotBlank() -> {
                            val canSend = AppGraph.activeModelReady()
                            Surface(
                                onClick = { send() },
                                enabled = canSend,
                                shape = CircleShape,
                                color = if (canSend) scheme.primary else scheme.surfaceContainerHigh,
                                contentColor = if (canSend) scheme.onPrimary else scheme.outline,
                                modifier = Modifier.size(44.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    SendIcon(size = 20.dp, tint = if (canSend) scheme.onPrimary else scheme.outline)
                                }
                            }
                        }

                        // Empty composer: the mic switches to the Voice tab, which
                        // owns the hands-free loop rather than dictating one message.
                        else -> Surface(
                            onClick = onGoVoice,
                            shape = CircleShape,
                            color = scheme.secondaryContainer,
                            contentColor = scheme.onSecondaryContainer,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                MicIcon(size = 22.dp, tint = scheme.onSecondaryContainer)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Lumi strip chip (mockup lines 185-198): pill, 1px `outline-variant`,
 * `surface-container-low` fill and a 15dp leading glyph. The selected state is the
 * only departure from the mockup's static strip — it swaps the tonal fill in for
 * the outline so the active reasoning level reads without relying on colour alone.
 */
@Composable
private fun LumiChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    leading: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = Shapes.pill,
        color = if (selected) scheme.secondaryContainer else scheme.surfaceContainerLow,
        contentColor = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
        border = BorderStroke(1.dp, if (selected) scheme.secondaryContainer else scheme.outlineVariant),
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Text(text, style = MaterialTheme.typography.labelMedium.tabular())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EmptyState(onManageModels: () -> Unit, onPrompt: (String) -> Unit, onVoice: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 40.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        // greeting card (briefing mockup's companion summary)
        Surface(
            color = scheme.surfaceContainerLow,
            shape = Shapes.card,
            border = BorderStroke(1.dp, scheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.padding(Spacing.lg),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(
                        greeting(currentTimeMillis()),
                        style = MaterialTheme.typography.displaySmall,
                        color = scheme.onSurface,
                    )
                    Text(
                        "Everything runs on this phone. Nothing you say leaves it — unless you turn on web search.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
                Surface(
                    color = scheme.secondaryContainer,
                    shape = Shapes.section,
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        LeafIcon(size = 30.dp, tint = scheme.onSecondaryContainer)
                    }
                }
            }
        }

        Text("Try asking", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            listOf(
                "Explain how on-device AI keeps my data private",
                "Plan a 20-minute workout I can do at home",
                "Help me write a polite reply declining a meeting",
            ).forEach { prompt ->
                Surface(
                    onClick = { onPrompt(prompt) },
                    color = scheme.surfaceContainerLowest,
                    shape = Shapes.chip,
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        prompt,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Surface(
                onClick = onVoice,
                shape = Shapes.pill,
                color = scheme.secondaryContainer,
                contentColor = scheme.onSecondaryContainer,
            ) {
                Row(
                    Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MicIcon(size = 16.dp, tint = scheme.onSecondaryContainer)
                    Text("Talk instead", style = MaterialTheme.typography.labelLarge)
                }
            }
            Surface(
                onClick = onManageModels,
                shape = Shapes.pill,
                color = scheme.surfaceContainerLow,
                contentColor = scheme.primary,
                border = BorderStroke(1.dp, scheme.outlineVariant),
            ) {
                Text(
                    "Change model",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                )
            }
        }
    }
}

/**
 * The web-search chip, in the same strip anatomy as the others: the fill and the
 * ink stay constant and only the 15dp glyph carries the on/off state, so a row of
 * five reasoning chips plus this one reads as one control group. "· once" marks a
 * per-message override that will not be written to settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchToggle(enabled: Boolean, overridden: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = Shapes.pill,
        color = scheme.surfaceContainerLow,
        contentColor = scheme.onSurfaceVariant,
        border = BorderStroke(1.dp, if (overridden) scheme.primary else scheme.outlineVariant),
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SignalIcon(size = 15.dp, tint = if (enabled) scheme.primary else scheme.outline)
            Text(
                if (enabled) "Web on" else "Web off",
                style = MaterialTheme.typography.labelMedium,
            )
            if (overridden) {
                // this message only, not the saved setting
                Text("· once", style = MaterialTheme.typography.labelMedium, color = scheme.primary)
            }
        }
    }
}

@Composable
private fun StreamingRow(
    thinking: String,
    answer: String,
    steps: List<ToolStep>,
    collapsed: Boolean,
    onToggleThinking: () -> Unit,
    error: String?,
) {
    val scheme = MaterialTheme.colorScheme
    // The same row anatomy as a committed assistant message, avatar included. If the
    // streaming turn omitted the avatar the whole bubble would slide left the instant
    // the turn is saved and re-rendered through MessageBubble.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xs),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        CompanionAvatar(
            size = 32.dp,
            modifier = Modifier.padding(top = Spacing.xs),
        )
        Spacer(Modifier.width(Spacing.sm))
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            ToolStepChips(steps, stateKey = "steps-streaming")
            if (thinking.isNotEmpty()) {
                ThinkingSection(
                    text = thinking,
                    collapsed = collapsed,
                    streaming = answer.isEmpty(),
                    onToggle = onToggleThinking,
                )
            }
            // One bubble for the whole turn: it opens as the composing indicator
            // and the answer text fades into the same surface the moment the
            // partitioner crosses the thinking/answer boundary — no swap, no jump.
            val phase = when {
                answer.isNotEmpty() -> StreamPhase.ANSWERING
                thinking.isNotEmpty() -> StreamPhase.THINKING
                steps.any { it.status == ToolStepStatus.RUNNING } -> StreamPhase.WORKING
                else -> StreamPhase.WARMING
            }
            if (error == null || answer.isNotEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth(0.92f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Surface(
                        color = scheme.surfaceContainerLowest,
                        contentColor = scheme.onSurface,
                        shape = Shapes.bubbleAssistant,
                        border = BorderStroke(1.dp, scheme.outlineVariant),
                        modifier = Modifier
                            .animateContentSize(tween(Motion.SURFACE_ENTER_MS, easing = Motion.enterEasing)),
                    ) {
                        AnimatedContent(
                            targetState = phase == StreamPhase.ANSWERING,
                            transitionSpec = {
                                fadeIn(tween(Motion.SURFACE_ENTER_MS, easing = Motion.enterEasing)) togetherWith
                                    fadeOut(tween(Motion.SURFACE_EXIT_MS, easing = Motion.exitEasing))
                            },
                            label = "streamBubble",
                        ) { answering ->
                            if (answering) {
                                Text(
                                    answer,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                                )
                            } else {
                                ComposingIndicator(phase)
                            }
                        }
                    }
                }
            }
            if (error != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalAlignment = Alignment.Top,
                ) {
                    WarningIcon(size = 15.dp, tint = scheme.error)
                    Text(error, color = scheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private enum class StreamPhase { WARMING, WORKING, THINKING, ANSWERING }

/** Waveform + a plain-words label for what the model is doing right now. */
@Composable
private fun ComposingIndicator(phase: StreamPhase) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.padding(horizontal = Spacing.lg, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VoiceWave(Modifier.size(width = 26.dp, height = 18.dp))
        AnimatedContent(
            targetState = phase,
            transitionSpec = { fadeIn(tween(Motion.STATE_CHANGE_MS)) togetherWith fadeOut(tween(Motion.STATE_CHANGE_MS)) },
            label = "composingLabel",
        ) { p ->
            Text(
                when (p) {
                    StreamPhase.WARMING -> "Warming up the model"
                    StreamPhase.WORKING -> "Working on it"
                    StreamPhase.THINKING -> "Thinking it through"
                    StreamPhase.ANSWERING -> ""
                },
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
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
