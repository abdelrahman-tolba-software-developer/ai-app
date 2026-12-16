package com.bonsai.chat.chat

import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.GenEvent
import com.bonsai.chat.engine.LlmEngine
import com.bonsai.chat.models.BonsaiModel
import com.bonsai.chat.search.RagAugmentor
import com.bonsai.chat.settings.AppSettings
import com.bonsai.chat.settings.SettingsStore
import com.bonsai.chat.thinking.CotTags
import com.bonsai.chat.thinking.ReasoningLevel
import com.bonsai.chat.thinking.StreamPartitioner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import com.bonsai.chat.platform.currentTimeMillis

/**
 * Drives one chat turn end to end (plan §"Chat engine"):
 *   [search augment?] -> engine.stream -> partitioner -> UI state -> persist
 *
 * Single instance owned by AppGraph; survives screen recomposition because
 * the UI observes its StateFlow rather than holding state itself.
 */
class ChatViewModel(
    private val engine: LlmEngine,
    private val chatRepo: ChatRepository,
    private val settingsStore: SettingsStore,
    rag: RagAugmentor,
    private val scope: CoroutineScope,
    /** Loads the active model on demand (wired to AppGraph.ensureModelLoaded). */
    private val ensureModelLoaded: suspend () -> Unit = {},
    /** Fired when the user starts a turn or presses Stop: cut any voice output. */
    private val onAudioInterrupt: () -> Unit = {},
    /** Fired with each finished answer so it can be read aloud. */
    private val onAnswerReady: (String) -> Unit = {},
) {
    private var rag: RagAugmentor = rag
        private set

    /** Settings flipped the search provider: rebuild the augmentor. */
    fun updateRag(next: RagAugmentor) {
        rag = next
    }

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var settings: AppSettings = settingsStore.load()
    private var conversation: Conversation? = null
    private var turnJob: Job? = null

    fun refreshSettings() {
        settings = settingsStore.load()
    }

    fun openConversation(id: String?) {
        conversation = id?.let { chatId -> chatRepo.list().firstOrNull { it.id == chatId } }
            ?.let { it.copy() }
            ?: conversation
        _state.value = _state.value.copy(conversation = conversation)
    }

    fun newConversation(model: BonsaiModel) {
        conversation = chatRepo.newConversation(model.id.name)
        _state.value = ChatUiState(conversation = conversation)
    }

    fun setThinkingCollapsed(collapsed: Boolean) {
        _state.value = _state.value.copy(isThinkingCollapsed = collapsed)
    }

    fun consumeToast() {
        _state.value = _state.value.copy(toast = null)
    }

    fun send(text: String, overrideSearchEnabled: Boolean? = null) {
        // Anything still being read aloud belongs to the previous turn.
        onAudioInterrupt()
        val conv = conversation ?: chatRepo.newConversation(settings.activeModel.name)
            .also { conversation = it }
        var level = settings.reasoning
        // Deep battery guard (plan §Chat engine): low + unplugged -> downgrade
        if (level == ReasoningLevel.DEEP) {
            val battery = com.bonsai.chat.platform.batteryInfo()
            if (battery.levelPercent < 20 && !battery.charging) {
                level = ReasoningLevel.EXTENDED
                _state.value = _state.value.copy(
                    toast = "Battery low (${battery.levelPercent}%) — using Extended for this reply",
                )
            }
        }
        val searchOn = overrideSearchEnabled ?: settings.webSearchEnabled

        val userMsg = StoredMessage(
            role = ChatRoleDto.USER,
            content = text,
            timestampMs = currentTimeMillis(),
        )
        var current = conv.copy(
            title = if (conv.messages.isEmpty()) text.take(48) else conv.title,
            messages = conv.messages + userMsg,
        )
        conversation = current
        chatRepo.save(current)
        _state.value = _state.value.copy(
            conversation = current,
            isGenerating = true,
            streamingThinking = "",
            streamingAnswer = "",
            isThinkingCollapsed = false,
            searchNotice = null,
            error = null,
        )

        turnJob = scope.launch {
            runTurn(current, text, level, searchOn)
        }
    }

    private suspend fun runTurn(
        conv: Conversation,
        userText: String,
        level: ReasoningLevel,
        searchOn: Boolean,
    ) {
        // 0. lazy model load (memory-pressure eviction may have unloaded it)
        if (!engine.isLoaded) {
            runCatching { ensureModelLoaded() }
                .onFailure {
                    _state.value = _state.value.copy(
                        error = "Could not load model: ${it.message}",
                        isGenerating = false,
                        streamingThinking = "",
                        streamingAnswer = "",
                    )
                }
            if (!engine.isLoaded) return
        }

        // 1. optional search augmentation
        var augmentation: RagAugmentor.Augmentation? = null
        if (searchOn) {
            augmentation = runCatching { rag.augment(userText) }.getOrNull()
            _state.value = _state.value.copy(
                searchNotice = augmentation?.notice,
            )
        }

        // 2. build engine history
        val system = buildString {
            append("You are Bonsai, a helpful on-device assistant. ")
            append("Think step by step before answering when reasoning is requested.")
            augmentation?.contextBlock?.let {
                append("\n\n").append(it)
            }
            if (level.thinkingEnabled) {
                // Prompt-shape fallback path: ask for an explicit thinking
                // block; the partitioner detects the close marker natively
                // either way (plan §Chat engine primary/fallback).
                append(" Begin your reply with a short ")
                    .append(CotTags.THINK_OPEN)
                    .append(" section, then give the final answer after ")
                    .append(CotTags.THINK_CLOSE)
                    .append('.')
            }
        }
        val history = buildList {
            add(com.bonsai.chat.engine.EngineMessage(ChatRole.SYSTEM, system))
            for (m in conv.messages) {
                // history replays answers only; thinking traces are UI state,
                // not conversation content (keeps prompt tokens low)
                val payload = m.content.ifBlank { continue }
                val role = when (m.role) {
                    ChatRoleDto.USER -> ChatRole.USER
                    ChatRoleDto.ASSISTANT -> ChatRole.ASSISTANT
                }
                add(com.bonsai.chat.engine.EngineMessage(role, payload))
            }
        }

        // 3. stream + partition with wall-clock cap (requirement #5)
        val partitioner = StreamPartitioner(thinkingEnabled = level.thinkingEnabled)
        try {
            withTimeout(level.wallClockSeconds * 1_000L) {
                engine.streamTurn(history, level.toTurnParams()).collect { event ->
                    when (event) {
                        is GenEvent.Chunk -> {
                            val delta = partitioner.push(event.text)
                            _state.value = _state.value.copy(
                                streamingThinking = partitioner.currentThinking(),
                                streamingAnswer = partitioner.currentAnswer(),
                                // auto-collapse the thinking card once the
                                // answer starts (plan UI note)
                                isThinkingCollapsed = if (partitioner.currentAnswer().isNotEmpty()) {
                                    true
                                } else {
                                    _state.value.isThinkingCollapsed
                                },
                            )
                        }
                        is GenEvent.Error -> {
                            _state.value = _state.value.copy(error = event.message)
                        }
                        GenEvent.Done -> Unit
                    }
                }
            }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            _state.value = _state.value.copy(error = "Generation timed out (${level.wallClockSeconds}s)")
        } catch (t: Throwable) {
            _state.value = _state.value.copy(error = t.message ?: "Generation failed")
        }

        // 4. persist + settle UI
        val (thinking, answer) = partitioner.finish()
        val assistant = StoredMessage(
            role = ChatRoleDto.ASSISTANT,
            content = answer, // may be blank if generation stopped mid-thinking
            thinking = thinking,
            sources = augmentation?.sources ?: emptyList(),
            reasoningLevel = level.name,
            timestampMs = currentTimeMillis(),
            error = _state.value.error,
        )
        val updated = (conversation ?: conv).copy(messages = (conversation ?: conv).messages + assistant)
        conversation = updated
        chatRepo.save(updated)
        _state.value = _state.value.copy(
            conversation = updated,
            isGenerating = false,
            streamingThinking = "",
            streamingAnswer = "",
            isThinkingCollapsed = true,
        )
        // Only a real answer: a turn that died mid-thinking has nothing to say.
        if (answer.isNotBlank()) onAnswerReady(answer)
    }

    fun stopGeneration() {
        onAudioInterrupt()
        engine.cancel()
        turnJob?.cancel()
    }

    fun deleteConversation(id: String) {
        chatRepo.delete(id)
        if (conversation?.id == id) {
            conversation = null
            _state.value = ChatUiState()
        }
    }

    fun listConversations(): List<Conversation> = chatRepo.list()
}
