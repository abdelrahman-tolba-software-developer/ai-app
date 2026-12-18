package com.bonsai.chat.ui.briefing

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.briefing.BriefingAction
import com.bonsai.chat.briefing.BriefingInput
import com.bonsai.chat.briefing.BriefingItem
import com.bonsai.chat.briefing.buildBriefing
import com.bonsai.chat.platform.currentTimeMillis
import com.bonsai.chat.ui.common.VoiceWave
import com.bonsai.chat.ui.common.dayLabel
import com.bonsai.chat.ui.common.greeting
import com.bonsai.chat.ui.theme.TodayIcon
import com.bonsai.chat.ui.theme.ChatBubbleIcon
import com.bonsai.chat.ui.theme.MicIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.statusColors
import com.bonsai.chat.ui.theme.tabular

/**
 * The Briefing tab, promoted out of the card that used to sit above the composer
 * (email_calendar_briefing/code.html). It keeps the mockup's card anatomy — a
 * greeting block, then titled, counted lists of bordered rows with a trailing
 * primary-tinted affordance — and its content stays what the app can really say:
 * a confirmation waiting in the chat, download jobs, the voice pack, the
 * reminders the assistant has armed, and recent conversations.
 *
 * The mockup's priority inbox and mail sections are deliberately absent, and the
 * "Coming up" list is the app's own armed schedules — never an external calendar.
 * There is no mail, calendar or shell-tool backend, so those rows would advertise
 * a capability the app does not have, which is worse than a shorter screen.
 */
@Composable
fun BriefingScreen(
    onItem: (BriefingItem) -> Unit,
    onOpenChat: () -> Unit,
    onOpenVoice: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val now = remember { currentTimeMillis() }
    val downloadStates by AppGraph.downloadRepo.states.collectAsState()
    val chatUi by AppGraph.chat.state.collectAsState()
    val voicePack by AppGraph.voicePack.state.collectAsState()
    // Re-read on anything the briefing derives from; a store load is a file read
    // plus a JSON decode, so it does not belong on every recomposition.
    val settings = remember(downloadStates, chatUi.conversation?.id, voicePack) { AppGraph.settings() }
    // A confirmation waiting in the chat is reachable from here too, so leaving
    // the tab does not bury an action that still needs the user's decision.
    val pendingConfirmation by AppGraph.confirmationController.pending.collectAsState()
    // The schedule store is lazy and gated: reading it lists a directory, so it is
    // touched only while the assistant is on — an off assistant never pays the
    // indexing cost. Re-read when the switch flips; re-entering the tab recomposes
    // fresh, so a newly armed reminder appears on the next visit.
    val schedules = remember(settings.agentEnabled) {
        if (settings.agentEnabled) AppGraph.scheduleStore.active() else emptyList()
    }
    // Plans and memory tasks follow the same gating: with the assistant off, no
    // plan or memory row is produced and the stores are never indexed.
    val plans = remember(settings.agentEnabled) {
        if (settings.agentEnabled) AppGraph.planStore.active() else emptyList()
    }
    val memoryTasks = remember(settings.agentEnabled) {
        if (settings.agentEnabled) {
            AppGraph.memoryStore.live().filter {
                it.category == com.bonsai.chat.agent.memory.MemoryCategory.TASKS
            }
        } else {
            emptyList()
        }
    }
    val briefing = buildBriefing(
        BriefingInput(
            downloads = downloadStates,
            activeModel = settings.activeModel,
            hasHfToken = settings.hfAuthToken != null,
            voiceMode = settings.voice,
            voicePack = voicePack,
            conversations = remember(chatUi.conversation?.messages?.size) { AppGraph.chat.listConversations() },
            openConversationId = chatUi.conversation?.id,
            isGenerating = chatUi.isGenerating,
            pendingConfirmation = pendingConfirmation,
            schedules = schedules,
            plans = plans,
            memoryTasks = memoryTasks,
        ),
    )

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.screen, vertical = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        // ---- greeting ------------------------------------------------------
        Surface(
            color = scheme.surfaceContainerLow,
            shape = Shapes.card,
            border = BorderStroke(1.dp, scheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(
                    dayLabel(now),
                    // Tabular figures so the weekday label keeps its width as the
                    // day number crosses 9 -> 10.
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = scheme.onSurfaceVariant,
                )
                Text(
                    greeting(now),
                    style = MaterialTheme.typography.displaySmall.copy(lineBreak = LineBreak.Heading),
                    color = scheme.onSurface,
                )
                Text(
                    briefing.summary(),
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = scheme.onSurfaceVariant,
                )
            }
        }

        if (briefing.isEmpty) {
            Surface(
                color = scheme.surfaceContainerLowest,
                shape = Shapes.section,
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(Spacing.lg),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    MicIcon(size = 20.dp, tint = scheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text("Nothing needs you", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Downloads are finished and the voice is ready. Ask away.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        BriefingSection("Needs you", briefing.needsYou, tone = Tone.NEEDS, onItem = onItem)
        BriefingSection("Working on", briefing.workingOn, tone = Tone.WORKING, onItem = onItem)
        BriefingSection("Coming up", briefing.scheduled, tone = Tone.SCHEDULED, onItem = onItem)
        BriefingSection("Chats to pick up", briefing.comingUp, tone = Tone.COMING, onItem = onItem)

        // ---- action row ----------------------------------------------------
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Surface(
                onClick = onOpenChat,
                shape = Shapes.pill,
                color = scheme.primary,
                contentColor = scheme.onPrimary,
                modifier = Modifier.weight(1f),
            ) {
                Row(
                    Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChatBubbleIcon(size = 18.dp, tint = scheme.onPrimary)
                    Text("Start a chat", style = MaterialTheme.typography.labelLarge)
                }
            }
            Surface(
                onClick = onOpenVoice,
                shape = Shapes.pill,
                color = scheme.surfaceContainerLow,
                contentColor = scheme.onSurface,
                border = BorderStroke(1.dp, scheme.outlineVariant),
            ) {
                Row(
                    Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MicIcon(size = 18.dp, tint = scheme.onSurface)
                    Text("Talk", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Spacer(Modifier.height(Spacing.sm))
    }
}

private enum class Tone { NEEDS, WORKING, COMING, SCHEDULED }

/**
 * One titled list. The count sits in the header's trailing edge in tabular
 * figures, so finishing a job does not slide the title sideways.
 */
@Composable
private fun BriefingSection(title: String, items: List<BriefingItem>, tone: Tone, onItem: (BriefingItem) -> Unit) {
    if (items.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Text(
                "${items.size}",
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = if (tone == Tone.NEEDS) status.warning else scheme.onSurfaceVariant,
            )
        }
        items.forEach { item -> BriefingRow(item, tone, onItem) }
    }
}

@Composable
private fun BriefingRow(item: BriefingItem, tone: Tone, onItem: (BriefingItem) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    Surface(
        onClick = { onItem(item) },
        color = scheme.surfaceContainerLowest,
        shape = Shapes.card,
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                when (tone) {
                    Tone.NEEDS -> Dot(status.warning)
                    // Only "Working on" is ever actually in flight, so it is the one
                    // section allowed to animate.
                    Tone.WORKING -> VoiceWave(Modifier.size(width = 18.dp, height = 14.dp), bars = 3)
                    // A reminder is armed and waiting on a trigger, not running, so
                    // it gets a calm calendar glyph rather than the live waveform.
                    Tone.SCHEDULED -> TodayIcon(size = 18.dp, tint = scheme.primary)
                    Tone.COMING -> Dot(scheme.outline)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.detail.isNotBlank()) {
                    Text(
                        item.detail,
                        // Download details are "62% · 411 / 663 MB": the digits must
                        // hold width or the line jumps on every progress tick.
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.actionLabel.isNotBlank()) {
                // The mockup's trailing `text-primary` slot holds a meeting time;
                // here it holds the verb-phrase action the row performs.
                Text(
                    item.actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.primary,
                )
            }
        }
    }
}

@Composable
private fun Dot(color: Color) {
    Surface(color = color, shape = CircleShape, modifier = Modifier.size(8.dp)) {}
}
