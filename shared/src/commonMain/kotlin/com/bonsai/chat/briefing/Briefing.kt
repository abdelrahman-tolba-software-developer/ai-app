package com.bonsai.chat.briefing

import com.bonsai.chat.agent.grants.GrantPhrases
import com.bonsai.chat.agent.grants.PendingConfirmation
import com.bonsai.chat.agent.memory.MemoryCategory
import com.bonsai.chat.agent.memory.MemoryItem
import com.bonsai.chat.agent.plan.Plan
import com.bonsai.chat.agent.plan.PlanStatus
import com.bonsai.chat.agent.plan.WaitingReason
import com.bonsai.chat.agent.schedule.Schedule
import com.bonsai.chat.agent.schedule.ScheduleMode
import com.bonsai.chat.chat.Conversation
import com.bonsai.chat.download.DownloadEvent
import com.bonsai.chat.download.ModelState
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.models.BonsaiModelId
import com.bonsai.chat.speech.VoiceMode
import com.bonsai.chat.speech.VoicePackState
import com.bonsai.chat.ui.common.clockLabel

/**
 * What tapping a briefing row does; the UI maps each to a navigation.
 *
 * [OPEN_CHAT] is appended, not inserted: it returns the user to the chat tab for
 * a confirmation card that is waiting there. [OPEN_PLAN], [RESUME_PLAN] and
 * [RESOLVE_DECISION] are appended after it for the plan rows ticket 29 adds —
 * ordinal position drives the transition direction, so appending is the only
 * safe extension.
 */
enum class BriefingAction {
    OPEN_SETTINGS,
    OPEN_DOWNLOADS,
    RESUME_DOWNLOAD,
    OPEN_CONVERSATION,
    NONE,
    OPEN_CHAT,
    OPEN_PLAN,
    RESUME_PLAN,
    RESOLVE_DECISION,
}

data class BriefingItem(
    val id: String,
    val title: String,
    val detail: String,
    val action: BriefingAction = BriefingAction.NONE,
    /** Verb-phrase button label per the Lumi content rules ("Add token"). */
    val actionLabel: String = "",
    /** Conversation to open for [BriefingAction.OPEN_CONVERSATION]. */
    val conversationId: String? = null,
    /** Plan to open/resume/resolve for the plan-related actions. */
    val planId: String? = null,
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
    /**
     * Armed reminders and automations, soonest first. Kept separate from
     * [comingUp] (which is chats to resume) so an upcoming trigger is never
     * mistaken for an unfinished conversation.
     *
     * This list is also the seam for plans: when plan state becomes reachable it
     * is added the same way — a defaulted [BriefingInput] field feeding one more
     * section — rather than by inventing plan UI here.
     */
    val scheduled: List<BriefingItem> = emptyList(),
) {
    val isEmpty: Boolean
        get() = needsYou.isEmpty() && workingOn.isEmpty() && comingUp.isEmpty() && scheduled.isEmpty()

    /** One-line greeting summary: "1 thing needs you, 2 in progress." */
    fun summary(): String {
        val parts = buildList {
            if (needsYou.isNotEmpty()) add("${needsYou.size} ${if (needsYou.size == 1) "thing needs" else "things need"} you")
            if (workingOn.isNotEmpty()) add("${workingOn.size} in progress")
            if (scheduled.isNotEmpty()) add("${scheduled.size} ${if (scheduled.size == 1) "reminder" else "reminders"} coming up")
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
    /**
     * The confirmation card waiting in the chat, if any. Surfaced here so leaving
     * the chat tab does not hide an action that still needs the user's decision.
     */
    val pendingConfirmation: PendingConfirmation? = null,
    /** Armed schedules, read only while the assistant is on (the store is gated). */
    val schedules: List<Schedule> = emptyList(),
    /**
     * Active plans from the plan store, read only while the assistant is on.
     * A plan waiting on the user surfaces under "Needs you" with a resolve
     * action; a running plan surfaces under "Working on".
     */
    val plans: List<Plan> = emptyList(),
    /**
     * Live TASKS-category memory items, read only while the assistant is on.
     * Surfaced under "Coming up" so a stored task is visible without opening
     * the memory inspector.
     */
    val memoryTasks: List<MemoryItem> = emptyList(),
)

fun buildBriefing(input: BriefingInput): Briefing {
    val needs = mutableListOf<BriefingItem>()
    val working = mutableListOf<BriefingItem>()
    val coming = mutableListOf<BriefingItem>()
    val scheduled = mutableListOf<BriefingItem>()

    // A confirmation waiting in the chat leads "Needs you": it is the one thing
    // that is blocked on the user right now. The row shows the same resolved
    // values the card does, so the briefing never claims more than the card.
    input.pendingConfirmation?.let { pending ->
        val language = pending.language
        val detail = if (pending.fields.isNotEmpty()) {
            pending.fields.joinToString(" · ") { "${it.label}: ${it.value}" }
        } else {
            pending.toolName
        }
        needs += BriefingItem(
            id = "confirm-${pending.toolName}",
            title = GrantPhrases.briefingAwaitingTitle(language),
            detail = detail,
            action = BriefingAction.OPEN_CHAT,
            actionLabel = GrantPhrases.briefingReviewLabel(language),
        )
    }

    // Plans waiting on the user surface under "Needs you" with a resolve action.
    // The row names the objective and the waiting reason so the user knows what
    // is parked without opening the chat. A running plan goes under "Working on".
    for (plan in input.plans) {
        when (plan.status) {
            PlanStatus.WAITING_FOR_USER -> {
                val reason = plan.waitingReason
                val detail = when (reason) {
                    WaitingReason.AWAITING_CONFIRMATION -> "A step needs your approval"
                    WaitingReason.AWAITING_CLARIFICATION -> "A detail is still missing"
                    WaitingReason.AWAITING_UNKNOWN_DECISION -> "A step was interrupted — tell me what to do"
                    WaitingReason.AWAITING_FOREGROUND -> "Needs the app in the foreground"
                    WaitingReason.AWAITING_NOTIFICATION_ACTION -> "Waiting on a notification action"
                    null -> "Waiting for you"
                }
                needs += BriefingItem(
                    id = "plan-${plan.id}",
                    title = plan.objective.ifBlank { "Your plan" },
                    detail = detail,
                    action = BriefingAction.RESOLVE_DECISION,
                    actionLabel = "Resolve",
                    planId = plan.id,
                )
            }
            PlanStatus.RUNNING -> {
                val settled = plan.steps.count { it.isTerminal }
                working += BriefingItem(
                    id = "plan-${plan.id}",
                    title = plan.objective.ifBlank { "Your plan" },
                    detail = "$settled of ${plan.steps.size} steps done",
                    action = BriefingAction.OPEN_PLAN,
                    actionLabel = "View",
                    planId = plan.id,
                )
            }
            PlanStatus.PENDING -> {
                working += BriefingItem(
                    id = "plan-${plan.id}",
                    title = plan.objective.ifBlank { "Your plan" },
                    detail = "${plan.steps.size} steps ready",
                    action = BriefingAction.RESUME_PLAN,
                    actionLabel = "Resume",
                    planId = plan.id,
                )
            }
            // Terminal plans (COMPLETED, FAILED, CANCELLED) do not surface on the
            // briefing: they belong in the action log, not in "what needs you now".
            else -> Unit
        }
    }

    // Live TASKS-category memory items surface under "Coming up" so a stored task
    // is visible on the briefing without opening the memory inspector.
    for (item in input.memoryTasks) {
        if (item.category == MemoryCategory.TASKS) {
            scheduled += BriefingItem(
                id = "task-${item.id}",
                title = item.text,
                detail = "Stored task",
                action = BriefingAction.NONE,
            )
        }
    }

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

    // Armed reminders and automations, soonest first. The row is informational —
    // there is no schedule screen to open — so it carries no action, only the
    // local fire time and what kind of trigger it is.
    input.schedules
        .sortedBy { it.nextFireAtMs }
        .forEach { schedule ->
            val time = clockLabel(schedule.nextFireAtMs)
            val kind = if (schedule.mode == ScheduleMode.AUTOMATION) "Automation" else "Reminder"
            scheduled += BriefingItem(
                id = "sched-${schedule.id}",
                title = schedule.title.ifBlank { kind },
                detail = if (time.isBlank()) kind else "$time · $kind",
                action = BriefingAction.NONE,
            )
        }

    return Briefing(needs, working, coming, scheduled)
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
