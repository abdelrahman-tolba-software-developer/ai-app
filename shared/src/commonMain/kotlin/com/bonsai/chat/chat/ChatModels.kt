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
)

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
    val isGenerating: Boolean = false,
    val searchNotice: String? = null,
    val error: String? = null,
    /** One-shot message the UI shows as a banner (e.g. battery downgrade). */
    val toast: String? = null,
) {
    val isStreaming: Boolean
        get() = isGenerating && (streamingThinking.isNotEmpty() || streamingAnswer.isNotEmpty())
}
