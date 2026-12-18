package com.bonsai.chat.chat

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.GenEvent
import com.bonsai.chat.engine.LlmEngine
import com.bonsai.chat.models.BonsaiModel
import com.bonsai.chat.search.RagAugmentor
import com.bonsai.chat.settings.AppSettings
import com.bonsai.chat.settings.SettingsStore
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
    /**
     * Fired once at the end of every turn — success, failure, Stop or timeout —
     * with the answer, blank when there was none. The voice loop needs the
     * failures too, which [onAnswerReady] deliberately skips.
     */
    private val onTurnFinished: (String) -> Unit = {},
    /**
     * The assistant switch — the single decision point for the agent surface
     * (`agent/AgentGate.kt`). Read live, so flipping it in Settings takes
     * effect on the next turn; the default reads the same settings store this
     * view model already persists against.
     */
    private val agentGate: AgentGate = AgentGate { settingsStore.load() },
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

    /**
     * Shows one honest line about agent work done during the turn — a memory
     * item that was stored, or a memory command that was refused. It is UI
     * state only: never rendered into a prompt and never persisted onto a
     * message, exactly like the off-state line.
     */
    fun postAgentNotice(text: String) {
        _state.value = _state.value.copy(agentNotice = text)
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
            streamingSteps = emptyList(),
            searchNotice = null,
            // One honest line per off-state turn; null the moment the switch is on.
            agentNotice = if (agentGate.isEnabled) null else AgentGate.OFF_NOTICE,
            error = null,
        )

        turnJob = scope.launch {
            var answer = ""
            try {
                answer = runTurn(current, text, level, searchOn)
            } finally {
                onTurnFinished(answer)
            }
        }
    }

    /** Insert or replace a step of the in-flight turn, keyed by [ToolStep.id]. */
    private fun putStep(step: ToolStep) {
        val steps = _state.value.streamingSteps
        val next = if (steps.any { it.id == step.id }) {
            steps.map { if (it.id == step.id) step else it }
        } else {
            steps + step
        }
        _state.value = _state.value.copy(streamingSteps = next)
    }

    /** Runs one turn; returns the final answer, blank when there was none. */
    private suspend fun runTurn(
        conv: Conversation,
        userText: String,
        level: ReasoningLevel,
        searchOn: Boolean,
    ): String {
        // 0. lazy model load (memory-pressure eviction may have unloaded it)
        if (!engine.isLoaded) {
            val started = currentTimeMillis()
            putStep(ToolStep(STEP_LOAD, "Loading model", status = ToolStepStatus.RUNNING))
            runCatching { ensureModelLoaded() }
                .onFailure {
                    putStep(ToolStep(STEP_LOAD, "Model failed to load", it.message.orEmpty(), ToolStepStatus.FAILED))
                    _state.value = _state.value.copy(
                        error = "Could not load model: ${it.message}",
                        isGenerating = false,
                        streamingThinking = "",
                        streamingAnswer = "",
                    )
                }
            if (!engine.isLoaded) return ""
            putStep(ToolStep(STEP_LOAD, "Loaded model", "Warm in ${elapsedLabel(started)}"))
        }

        // 0.5 agent pre-turn hook: the plan and memory command parsers and the
        // routing of an actionable turn to the orchestrator. The gate runs none
        // of it while the assistant is off, so no parser is reached and no plan
        // is created, resumed or dispatched from an off-state turn.
        agentGate.preTurn(userText)

        // 1. optional search augmentation
        var augmentation: RagAugmentor.Augmentation? = null
        if (searchOn) {
            putStep(ToolStep(STEP_SEARCH, "Searching the web", status = ToolStepStatus.RUNNING))
            augmentation = runCatching { rag.augment(userText) }.getOrNull()
            val sources = augmentation?.sources.orEmpty()
            putStep(
                if (sources.isEmpty()) {
                    ToolStep(
                        STEP_SEARCH,
                        "Search came up empty",
                        augmentation?.notice ?: "Answering from model knowledge only",
                        ToolStepStatus.FAILED,
                    )
                } else {
                    ToolStep(
                        STEP_SEARCH,
                        "Read ${sources.size} page${if (sources.size == 1) "" else "s"}",
                        sources.joinToString("\n") { it.title.ifBlank { it.url } },
                    )
                },
            )
            _state.value = _state.value.copy(
                searchNotice = augmentation?.notice,
            )
        }

        // 2. build engine history
        // Agent prompt blocks (tool catalogue, memory block, plan state block)
        // are asked for through the gate: it returns none while the assistant
        // is off, so an off-state prompt is the plain system prompt and history.
        val agentBlocks = agentGate.promptBlocks()
        val system = buildString {
            append("You are Bonsai, a helpful on-device assistant.")
            augmentation?.contextBlock?.let {
                append("\n\n").append(it)
            }
            agentBlocks.forEach {
                append("\n\n").append(it)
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
            // The engine can have been released while the search ran; reload it
            // here rather than streaming into a "no model loaded" failure.
            if (!engine.isLoaded) {
                putStep(ToolStep(STEP_LOAD, "Loading model", status = ToolStepStatus.RUNNING))
                runCatching { ensureModelLoaded() }
                if (!engine.isLoaded) {
                    throw IllegalStateException("the model was released to free memory — send it again")
                }
                putStep(ToolStep(STEP_LOAD, "Loaded model", "Reloaded before answering"))
            }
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
            // a step still RUNNING here was cut off by Stop or a timeout
            steps = _state.value.streamingSteps.map {
                if (it.status == ToolStepStatus.RUNNING) it.copy(status = ToolStepStatus.FAILED) else it
            },
        )
        val updated = (conversation ?: conv).copy(messages = (conversation ?: conv).messages + assistant)
        conversation = updated
        chatRepo.save(updated)
        _state.value = _state.value.copy(
            conversation = updated,
            isGenerating = false,
            streamingThinking = "",
            streamingAnswer = "",
            streamingSteps = emptyList(),
            isThinkingCollapsed = true,
            // the failure now lives on the saved bubble; leaving it here too
            // showed the same message twice under the answer
            error = null,
        )
        // Only a real answer: a turn that died mid-thinking has nothing to say.
        if (answer.isNotBlank()) onAnswerReady(answer)
        return answer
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

    private companion object {
        const val STEP_LOAD = "load"
        const val STEP_SEARCH = "search"

        fun elapsedLabel(startedMs: Long): String {
            val ms = (currentTimeMillis() - startedMs).coerceAtLeast(0)
            return if (ms < 1_000) "$ms ms" else "${ms / 1_000}.${(ms % 1_000) / 100} s"
        }
    }
}
