package com.bonsai.chat.engine

/** Chat message roles exchanged with the template renderer. */
enum class ChatRole(val wire: String) {
    SYSTEM("system"),
    USER("user"),
    ASSISTANT("assistant"),
}

data class EngineMessage(val role: ChatRole, val content: String)

data class ModelConfig(
    val contextTokens: Int = 8192,
    /** iOS Metal offloads everything; Android stock build stays CPU for now. */
    val gpuLayers: Int = 0,
    val flashAttention: Boolean = true,
    /** q8_0 KV cache — safe on Metal, saves ~half the KV memory. */
    val quantizedKvCache: Boolean = true,
)

/** One streamed event from the engine; text pieces arrive batched. */
sealed interface GenEvent {
    data class Chunk(val text: String) : GenEvent
    data object Done : GenEvent
    data class Error(val message: String) : GenEvent
}

/**
 * The seam between app layers and native inference. Implementations must be
 * safe to call `cancel()` from any thread while a generation is running.
 * UI/domain code never sees llama types — only this interface.
 */
interface LlmEngine {
    val isLoaded: Boolean

    suspend fun loadModel(modelPath: String, config: ModelConfig)

    fun streamTurn(
        history: List<EngineMessage>,
        params: TurnParams,
    ): kotlinx.coroutines.flow.Flow<GenEvent>

    fun cancel()

    suspend fun unload()
}

data class TurnParams(
    val temperature: Float,
    val topP: Float,
    val topK: Int,
    val minP: Float,
    val presencePenalty: Float,
    val repeatPenalty: Float,
    val repeatLastN: Int,
    val maxTokens: Int,
    /** Delimiters that end generation; the engine also trims them in the
     * accumulated text (partial emissions may have crossed the boundary). */
    val stopTags: List<String>,
    /** Appended after the rendered template's generation prompt (e.g. the
     * think-block opener the model's own template would emit). */
    val assistantPrefix: String = "",
)
