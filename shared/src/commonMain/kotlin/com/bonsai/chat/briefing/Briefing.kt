package com.bonsai.chat.briefing

import com.bonsai.chat.chat.Conversation
import com.bonsai.chat.download.DownloadEvent
import com.bonsai.chat.download.ModelState
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.models.BonsaiModelId
import com.bonsai.chat.speech.VoiceMode
import com.bonsai.chat.speech.VoicePackState

/** What tapping a briefing row does; the UI maps each to a navigation. */
enum class BriefingAction { OPEN_SETTINGS, OPEN_DOWNLOADS, RESUME_DOWNLOAD, OPEN_CONVERSATION, NONE }

data class BriefingItem(
    val id: String,
    val title: String,
    val detail: String,
    val action: BriefingAction = BriefingAction.NONE,
    /** Verb-phrase button label per the Lumi content rules ("Add token"). */
    val actionLabel: String = "",
    /** Conversation to open for [BriefingAction.OPEN_CONVERSATION]. */
    val conversationId: String? = null,
)

/**
 * The "Today" card: Needs you / Working on / Coming up.
 *
 * Built only from state the app really has — download jobs, settings, the
 * natural-voice pack and saved conversations. The mockup's calendar and email
 * rows need integrations this app does not have, and an assistant that
 * invents a meeting is worse than one that shows less.
 */
data class Briefing(
    val needsYou: List<BriefingItem>,
    val workingOn: List<BriefingItem>,
    val comingUp: List<BriefingItem>,
) {
    val isEmpty: Boolean get() = needsYou.isEmpty() && workingOn.isEmpty() && comingUp.isEmpty()

    /** One-line greeting summary: "1 thing needs you, 2 in progress." */
    fun summary(): String {
        val parts = buildList {
            if (needsYou.isNotEmpty()) add("${needsYou.size} ${if (needsYou.size == 1) "thing needs" else "things need"} you")
            if (workingOn.isNotEmpty()) add("${workingOn.size} in progress")
            if (comingUp.isNotEmpty()) add("${comingUp.size} ${if (comingUp.size == 1) "chat" else "chats"} to pick up")
        }
        return if (parts.isEmpty()) "All clear. Ask anything." else parts.joinToString(", ") + "."
    }
}

data class BriefingInput(
    val downloads: Map<BonsaiModelId, ModelState>,
    val activeModel: BonsaiModelId,
    val hasHfToken: Boolean,
    val voiceMode: VoiceMode,
    val voicePack: VoicePackState,
    val conversations: List<Conversation>,
    val openConversationId: String?,
    val isGenerating: Boolean,
)

fun buildBriefing(input: BriefingInput): Briefing {
    val needs = mutableListOf<BriefingItem>()
    val working = mutableListOf<BriefingItem>()
    val coming = mutableListOf<BriefingItem>()

    for ((id, state) in input.downloads) {
        val name = state.model.displayName
        val failed = state.event as? DownloadEvent.Failed
        when {
            failed != null && state.status != ModelStatus.DOWNLOADING -> {
                val gated = !input.hasHfToken && (failed.reason.contains("401") || failed.reason.contains("token", ignoreCase = true))
                needs += if (gated) {
                    BriefingItem("dl-$id", "$name needs an access token", failed.reason, BriefingAction.OPEN_SETTINGS, "Add token")
                } else {
                    BriefingItem("dl-$id", "$name download stopped", failed.reason, BriefingAction.RESUME_DOWNLOAD, "Retry")
                }
            }
            state.status == ModelStatus.DOWNLOADING -> working += BriefingItem(
                "dl-$id",
                "Downloading $name",
                progressDetail(state.event),
                BriefingAction.OPEN_DOWNLOADS,
                "View",
            )
            state.status == ModelStatus.PAUSED && id == input.activeModel -> needs += BriefingItem(
                "dl-$id",
                "$name download is paused",
                progressDetail(state.event).ifBlank { "Resume to finish setting up chat." },
                BriefingAction.RESUME_DOWNLOAD,
                "Resume",
            )
        }
    }

    when (val pack = input.voicePack) {
        is VoicePackState.Downloading -> working += BriefingItem(
            "voice",
            "Downloading the natural voice",
            "${pack.bytesDone / 1_000_000} / ${pack.totalBytes / 1_000_000} MB",
            BriefingAction.OPEN_SETTINGS,
            "View",
        )
        is VoicePackState.Failed -> needs += BriefingItem(
            "voice",
            "Natural voice download stopped",
            pack.reason,
            BriefingAction.OPEN_SETTINGS,
            "Retry",
        )
        VoicePackState.NotDownloaded -> if (input.voiceMode == VoiceMode.NATURAL) {
            needs += BriefingItem(
                "voice",
                "Natural voice is selected but not downloaded",
                "Replies use the system voice until it arrives.",
                BriefingAction.OPEN_SETTINGS,
                "Download voice",
            )
        }
        else -> Unit
    }

    if (input.isGenerating) {
        working += BriefingItem("turn", "Answering your message", "Running on this device.")
    }

    input.conversations
        .asSequence()
        .filter { it.id != input.openConversationId && it.messages.isNotEmpty() }
        .sortedByDescending { c -> c.messages.maxOfOrNull { it.timestampMs } ?: c.createdAtMs }
        .take(2)
        .forEach { c ->
            coming += BriefingItem(
                "conv-${c.id}",
                c.title.ifBlank { "Untitled chat" },
                "${c.messages.size} messages",
                BriefingAction.OPEN_CONVERSATION,
                "Resume",
                conversationId = c.id,
            )
        }

    return Briefing(needs, working, coming)
}

private fun progressDetail(event: DownloadEvent?): String = when (event) {
    is DownloadEvent.Progress -> if (event.totalBytes > 0) {
        "${event.bytesDone * 100 / event.totalBytes}% · ${event.bytesDone / 1_000_000} / ${event.totalBytes / 1_000_000} MB"
    } else {
        "${event.bytesDone / 1_000_000} MB"
    }
    is DownloadEvent.Started -> "Starting · ${event.totalBytes / 1_000_000} MB"
    DownloadEvent.Verifying -> "Checking the file"
    else -> ""
}
