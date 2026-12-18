package com.bonsai.chat.chat

import com.bonsai.chat.search.SearchHit
import com.bonsai.chat.thinking.ReasoningLevel
import kotlinx.serialization.Serializable

@Serializable
enum class ChatRoleDto {
    USER,
    ASSISTANT,
}

@Serializable
data class StoredMessage(
    val role: ChatRoleDto,
    val content: String,
    /** Chain-of-thought trace, assistant messages only. */
    val thinking: String = "",
    /** Web sources used for this answer (search-augmented turns). */
    val sources: List<SearchHit> = emptyList(),
    val reasoningLevel: String = ReasoningLevel.STANDARD.name,
    val timestampMs: Long = 0,
    /** Non-null when the turn failed; UI shows it inline. */
    val error: String? = null,
    /** Work done around the answer (model load, web search), shown as chips. */
    val steps: List<ToolStep> = emptyList(),
)

@Serializable
enum class ToolStepStatus { RUNNING, DONE, FAILED }

/**
 * What is actually known about a step's side effect, carried all the way to the
 * chip so the UI never collapses a hand-off into a green check.
 *
 * This is the persistence-facing mirror of the agent layer's
 * [com.bonsai.chat.agent.StepOutcome], plus the two lifecycle states a chip
 * shows that are not outcomes — [RUNNING] (in flight) and [AWAITING_USER]
 * (parked on the user for a grant or a missing value). The two are kept as
 * separate enums because the chat model is a serialised contract and must not
 * depend on the agent package; the orchestrator maps one onto the other.
 *
 * The distinction this enum exists to preserve: [VERIFIED] is the only value
 * that means "the effect was independently read back and matched". [LAUNCHED]
 * and [UNVERIFIABLE] both mean the platform accepted a hand-off and nothing
 * after it was observed — they must never render like [VERIFIED]. [SKIPPED]
 * (the user declined, or the plan was cancelled) must never render like
 * [FAILED] (the integration reported an error).
 */
@Serializable
enum class ToolStepOutcome {
    /** In flight; nothing is known yet. */
    RUNNING,

    /** Arguments resolved and a payload built; nothing left the app. */
    PREPARED,

    /** The platform accepted the hand-off; what happened next is unobserved. */
    LAUNCHED,

    /** The target system reported success, but it was not re-read to confirm. */
    COMPLETED,

    /** The effect was independently read back and matched — the only "confirmed". */
    VERIFIED,

    /** Launched, and this platform offers no read-back at all. */
    UNVERIFIABLE,

    /** The integration reported an error. */
    FAILED,

    /** The process was interrupted; whether it took effect is not knowable. */
    UNKNOWN,

    /** Never attempted — the user declined, or the plan was cancelled. */
    SKIPPED,

    /** Parked on the user: a grant is needed, or an argument is still missing. */
    AWAITING_USER,
}

/**
 * One visible unit of agent work in a turn. [label] is the chip text
 * ("Searched the web"); [detail] is what the expanded row shows — the
 * concrete sources or timing, so the user can verify what actually ran.
 *
 * [status] is the coarse three-value lifecycle flag the streaming path and the
 * cutoff-on-Stop logic already used. [outcome] is the honest settlement carried
 * through from the agent layer, and is what the chip renders. It is nullable and
 * defaulted so a conversation written before this field existed still decodes:
 * [renderedOutcome] falls back to [status] for those, so an old message renders
 * exactly as it did and never implies a verification that was not recorded.
 */
@Serializable
data class ToolStep(
    val id: String,
    val label: String,
    val detail: String = "",
    val status: ToolStepStatus = ToolStepStatus.DONE,
    val outcome: ToolStepOutcome? = null,
) {
    /**
     * The outcome the chip renders: the explicit [outcome] when one was
     * recorded, otherwise the honest fallback derived from [status].
     *
     * The fallbacks are deliberately the least-claiming value each coarse status
     * can stand for — a legacy `DONE` becomes [ToolStepOutcome.COMPLETED] (the
     * target reported success, not re-read), never [ToolStepOutcome.VERIFIED],
     * because a message written before this change recorded no read-back and the
     * chip must not invent one. A step still marked `RUNNING` in [status] always
     * renders as in flight, and a step cut off mid-flight (status flipped to
     * `FAILED` while a stale `RUNNING` outcome was persisted) renders as failed
     * rather than as an unfinished hand-off.
     */
    val renderedOutcome: ToolStepOutcome
        get() {
            if (status == ToolStepStatus.RUNNING) return ToolStepOutcome.RUNNING
            val explicit = outcome
            if (explicit != null && explicit != ToolStepOutcome.RUNNING) return explicit
            return when (status) {
                ToolStepStatus.DONE -> ToolStepOutcome.COMPLETED
                ToolStepStatus.FAILED -> ToolStepOutcome.FAILED
                ToolStepStatus.RUNNING -> ToolStepOutcome.RUNNING
            }
        }
}

/** Chip summary for a collapsed step strip: "Loaded model · Searched the web". */
fun List<ToolStep>.summaryLabel(): String = joinToString(" · ") { it.label }

@Serializable
data class Conversation(
    val id: String,
    val title: String,
    val modelId: String = "",
    val messages: List<StoredMessage> = emptyList(),
    val createdAtMs: Long = 0,
)

data class ChatUiState(
    val conversation: Conversation? = null,
    val streamingThinking: String = "",
    val streamingAnswer: String = "",
    val isThinkingCollapsed: Boolean = false,
    /** Steps of the turn in flight; persisted onto the message when it ends. */
    val streamingSteps: List<ToolStep> = emptyList(),
    val isGenerating: Boolean = false,
    val searchNotice: String? = null,
    /**
     * The one honest line an off-state turn carries ("the assistant is off —
     * this is plain chat"). Set by `ChatViewModel` from the opt-in gate, shown
     * by the chat screen, never rendered into a prompt and never persisted.
     */
    val agentNotice: String? = null,
    val error: String? = null,
    /** One-shot message the UI shows as a banner (e.g. battery downgrade). */
    val toast: String? = null,
) {
    val isStreaming: Boolean
        get() = isGenerating && (streamingThinking.isNotEmpty() || streamingAnswer.isNotEmpty())
}
