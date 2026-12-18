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
 * One visible unit of agent work in a turn. [label] is the chip text
 * ("Searched the web"); [detail] is what the expanded row shows — the
 * concrete sources or timing, so the user can verify what actually ran.
 */
@Serializable
data class ToolStep(
    val id: String,
    val label: String,
    val detail: String = "",
    val status: ToolStepStatus = ToolStepStatus.DONE,
)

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
