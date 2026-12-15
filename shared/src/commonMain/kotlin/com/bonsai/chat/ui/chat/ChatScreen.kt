package com.bonsai.chat.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.chat.ChatRoleDto
import com.bonsai.chat.chat.StoredMessage
import com.bonsai.chat.thinking.ReasoningLevel

/**
 * Main chat surface (requirement #6): streaming messages, reasoning-level
 * segmented control, per-message search override, stop button.
 *
 * Recomposition discipline (plan §Compose UI): the streaming row is built
 * from two mutableStateOf strings, so token deltas recompose only that one
 * Text; finished messages are immutable and keyed.
 */
@Composable
fun ChatScreen(
    onManageModels: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val vm = AppGraph.chat
    val ui by vm.state.collectAsState()
    var input by remember { mutableStateOf("") }
    var searchOverride by remember { mutableStateOf<Boolean?>(null) }
    val expandedThinking = remember { mutableStateListOf<String>() }
    val listState = rememberLazyListState()
    val settings = AppGraph.settings()

    // keep the newest row visible while streaming
    val lastLength = ui.streamingThinking.length + ui.streamingAnswer.length +
        (ui.conversation?.messages?.lastOrNull()?.content?.length ?: 0)
    LaunchedEffect(lastLength, ui.conversation?.messages?.size) {
        if (ui.isGenerating) listState.animateScrollToItem(index = Int.MAX_VALUE)
    }

    ui.toast?.let {
        LaunchedEffect(it) {
            kotlinx.coroutines.delay(4000)
            vm.consumeToast()
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        // ---- top bar --------------------------------------------------------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                AppGraph.activeModel().displayName,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleMedium,
            )
            Row {
                TextButton(onClick = onManageModels) { Text("Models") }
                TextButton(onClick = onOpenSettings) { Text("Settings") }
            }
        }

        // banner when another model download is running or the active one broke
        val activeState = AppGraph.downloadRepo.states.value[settings.activeModel]
        if (activeState != null && activeState.status.name in setOf("DOWNLOADING", "PAUSED", "CORRUPT")) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(0.dp)) {
                TextButton(onClick = onOpenDownloads, modifier = Modifier.fillMaxWidth()) {
                    Text("Model download ${activeState.status.name.lowercase()} — tap to view")
                }
            }
        }

        // ---- messages -------------------------------------------------------
        Box(Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (ui.conversation == null || ui.conversation!!.messages.isEmpty()) {
                    item(key = "empty") {
                        Column(Modifier.fillMaxWidth().padding(top = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("🌳", style = MaterialTheme.typography.displaySmall)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Ask anything — inference runs fully on this device.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                items(ui.conversation?.messages ?: emptyList(), key = { "m-${it.timestampMs}-${it.role}-${it.content.length}" }) { msg ->
                    MessageBubble(
                        message = msg,
                        thinkingCollapsed = msg.id() !in expandedThinking,
                        onToggleThinking = {
                            val key = msg.id()
                            if (key in expandedThinking) expandedThinking.remove(key) else expandedThinking.add(key)
                        },
                    )
                }
                if (ui.isStreaming || ui.error != null) {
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
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        // ---- controls -------------------------------------------------------
        // reasoning levels (requirement #5)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReasoningLevel.entries.forEach { level ->
                FilterChip(
                    selected = settings.reasoningLevel == level.name,
                    onClick = {
                        AppGraph.updateSettings(settings.copy(reasoningLevel = level.name))
                        vm.refreshSettings()
                    },
                    label = { Text(level.label(), style = MaterialTheme.typography.labelMedium) },
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            AssistChip(
                onClick = {
                    searchOverride = when (searchOverride) {
                        null -> !settings.webSearchEnabled
                        true -> false
                        false -> null
                    }
                },
                label = {
                    val effective = searchOverride ?: settings.webSearchEnabled
                    Text(
                        if (effective) {
                            "Search: on" + if (searchOverride != null) " (this chat)" else ""
                        } else {
                            "Search: off"
                        },
                    )
                },
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f).heightIn(max = 140.dp),
                placeholder = { Text("Message") },
                maxLines = 5,
            )
            Spacer(Modifier.width(8.dp))
            if (ui.isGenerating) {
                Button(onClick = { vm.stopGeneration() }) { Text("Stop") }
            } else {
                Button(
                    onClick = {
                        val text = input.trim()
                        if (text.isNotEmpty()) {
                            vm.send(text, overrideSearchEnabled = searchOverride)
                            input = ""
                        }
                    },
                    enabled = AppGraph.activeModelReady(),
                ) { Text("Send") }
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
            )
        }
        if (error != null) {
            Text(
                "⚠ $error",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 4.dp),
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
