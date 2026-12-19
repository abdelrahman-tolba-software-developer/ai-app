package com.bonsai.chat.chat

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.AgentTurn
import com.bonsai.chat.agent.AgentTurnResult
import com.bonsai.chat.agent.context.ContextAssembler
import com.bonsai.chat.agent.plan.PlanCommandResult
import com.bonsai.chat.agent.plan.PlanCommandRouter
import com.bonsai.chat.agent.plan.PlanRouteResult
import com.bonsai.chat.agent.plan.PlanRoutingHook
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
    /**
     * Supplies the Agent Turn lazily, when the composition root wires one. A
     * provider rather than the instance so the view model never forces the
     * agent's stores to be built at cold start: the graph hands in a lambda that
     * constructs the turn on first use, so a user who never turns the assistant
     * on never pays the indexing cost (see `AppGraph`). Returning null leaves the
     * view model exactly as it was: no agent inference call, no tool, no step.
     * The turn is gated inside, so an off-state turn never reaches it even when
     * wired.
     */
    private val agentTurnProvider: () -> AgentTurn? = { null },
    /**
     * Supplies the plan router lazily, when the composition root wires one. It
     * is the first of the three paths a turn can take — plan, then single-tool
     * Agent Turn, then plain chat — and unlike a fire-and-forget pre-turn hook
     * it returns whether the plan path claimed the turn. A claim settles the
     * turn here and suppresses the paths after it, so one user message is
     * handled by exactly one path and never dispatches work twice. A provider
     * (not the instance) for the same cold-start reason as [agentTurnProvider]:
     * returning null leaves the view model with no plan path at all.
     */
    private val planRouterProvider: () -> PlanRoutingHook? = { null },
    /**
     * Supplies the plan-command router lazily, when the composition root wires
     * one. It runs before [planRouterProvider] and answers an explicit continue /
     * status / outcome / cancel / skip — or an answer to a parked clarification —
     * from the persisted execution records, with no model turn and no wait on the
     * inference permit. A claim settles the turn here and suppresses every later
     * path; a memory command outranks it and an unresolved command falls through.
     * A provider (not the instance) for the same cold-start reason: returning null
     * leaves the view model with no plan-command path at all.
     */
    private val planCommandRouterProvider: () -> PlanCommandRouter? = { null },
    /**
     * The single prompt builder for the plain chat turn (ticket 23). Every
     * prompt is assembled through it, so the plain turn is byte-identical to
     * the pre-agent prompt when the gate is off and carries a deterministic
     * budget that can never reach the context ceiling. Defaults to the
     * conservative low-RAM window; the composition root ([com.bonsai.chat.AppGraph])
     * passes the real loaded window.
     */
    private val contextAssembler: ContextAssembler =
        ContextAssembler(ContextAssembler.DEFAULT_CONTEXT_WINDOW),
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
        // The notice belongs to the turn that produced it, not to the
        // conversation, so switching conversations must not carry the previous
        // turn's line into the next one.
        _state.value = _state.value.copy(conversation = conversation, agentNotice = null)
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
        // Read the assistant switch once for this turn and thread the value into
        // every gate check below, so a turn costs one settings read rather than
        // one per check. This is still a live read at the start of every turn, so
        // a toggle takes effect on the next turn with no restart.
        val agentEnabled = agentGate.isEnabled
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
            // One honest line for an off-state turn, and only for a user who has
            // engaged with the assistant before — the line exists so such a user
            // never mistakes a plain answer for an agentic one (spec req. 76). A
            // user who never turned it on, including everyone upgrading from a
            // build that had no assistant, is not told about a feature they never
            // asked for on every message. It is transient: cleared when the turn
            // settles, so it never becomes a persistent line under the composer.
            // `agentEverEnabled` is sticky and read from the same cached settings
            // this turn already uses, so the switch stays the one live read.
            agentNotice = if (!agentEnabled && (settings.agentEverEnabled ||
                    Regex("(?i)\\b(open|send|email|message|create|schedule)\\b").containsMatchIn(text))) {
                AgentGate.OFF_NOTICE
            } else {
                null
            },
            error = null,
        )

        turnJob = scope.launch {
            var answer = ""
            try {
                answer = runTurn(current, text, level, searchOn, agentEnabled)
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
        agentEnabled: Boolean,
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
        // is created, resumed or dispatched from an off-state turn. The switch
        // read once in send() is threaded in, so this costs no second read.
        agentGate.preTurn(userText, agentEnabled)

        // 0.52 the plan-command path: an explicit continue / status / outcome /
        // cancel / skip, or an answer to a parked clarification, is answered from
        // the persisted execution records — never from chat history, never from
        // the model, and never after waiting on the inference permit. It runs
        // before the plan-creation router below so a command about an existing
        // plan is not mistaken for a new objective. A memory command outranks it
        // (the router defers to the memory hook), and an unresolved command falls
        // through to the paths below. Gated by the same switch read once in send().
        if (agentEnabled) {
            val commandRoute = planCommandRouterProvider()?.route(userText, agentEnabled)
            if (commandRoute is PlanCommandResult.Claimed) {
                return settleHandledTurn(
                    conv,
                    level,
                    AgentTurnResult.Handled(answer = commandRoute.answer, steps = emptyList()),
                )
            }
        }

        // 0.55 the plan path: a turn that spans more than one action is routed
        // to the orchestrator, which may run a full plan end to end. This is an
        // explicit, result-bearing step rather than a fire-and-forget pre-turn
        // hook, so a plan that claims the turn settles it here and suppresses the
        // single-tool and plain paths below — exactly one path handles a turn,
        // and one message never dispatches work twice. It runs after the
        // single-intent hooks above (remember / forget / remind / pick) have had
        // their chance, matching the order the router was registered in before.
        // Gated by the same switch read once in send(): an off-state turn reaches
        // no router and creates no plan.
        if (agentEnabled) {
            val planRoute = planRouterProvider()?.route(userText, agentEnabled)
            if (planRoute is PlanRouteResult.Claimed) {
                return settleHandledTurn(
                    conv,
                    level,
                    AgentTurnResult.Handled(answer = planRoute.answer, steps = emptyList()),
                )
            }
        }

        // 0.6 the Agent Turn: a bounded read-then-act loop whose every round is
        // one inference call that may ask for exactly one tool. It is gated
        // inside, so with the assistant off it builds no prompt, renders no
        // catalogue, parses no Tool Call and invokes no tool — an off-state turn
        // is still exactly the plain chat turn. When it settles a turn (one tool
        // dispatched, or a payload refused) the
        // answer is the sentence the pure phrase function produced, and no
        // summarising model turn follows it. The turn is provided lazily, so an
        // off-state turn never even constructs the agent's stores.
        val agentBlocks = agentGate.promptBlocks(agentEnabled)
        val agentOutcome = if (agentEnabled) {
            agentTurnProvider()?.run(
                history = conversationTurns(conv),
                extraBlocks = agentBlocks,
                enabled = agentEnabled,
                onStep = ::putStep,
            )
        } else {
            null
        }
        if (agentOutcome is AgentTurnResult.ModelNotAllowed && _state.value.agentNotice == null) {
            postAgentNotice(MODEL_CANNOT_USE_TOOLS)
        }
        if (agentOutcome is AgentTurnResult.ContextTooSmall && _state.value.agentNotice == null) {
            postAgentNotice(CONTEXT_TOO_SMALL_NOTICE)
        }
        if (agentOutcome is AgentTurnResult.Handled) {
            return settleHandledTurn(conv, level, agentOutcome)
        }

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

        // 2. build engine history through the Context Assembler (ticket 23).
        // The assembler is the single prompt builder: it reproduces the plain
        // prompt byte-for-byte when the gate is off, and enforces a deterministic
        // budget that can never reach the context ceiling. Agent prompt blocks
        // (memory block, plan state block) were rendered once above, before the
        // Agent Turn, so a block costs one render per turn rather than one per
        // inference call.
        val levelMaxTokens = level.thinkingBudgetTokens + level.answerBudgetTokens
        val history = contextAssembler.assemblePlain(
            history = conversationTurns(conv),
            augmentationBlock = augmentation?.contextBlock,
            extraBlocks = agentBlocks,
            levelMaxTokens = levelMaxTokens,
        ).messages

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
            // The off-state line is transient: it announced this turn while it
            // was in flight and is cleared now that the turn has settled, so it
            // never lingers as a persistent line. Any other notice (a memory
            // line, or MODEL_CANNOT_USE_TOOLS posted during this turn) is kept.
            agentNotice = if (_state.value.agentNotice == AgentGate.OFF_NOTICE) {
                null
            } else {
                _state.value.agentNotice
            },
        )
        // Only a real answer: a turn that died mid-thinking has nothing to say.
        if (answer.isNotBlank()) onAnswerReady(answer)
        return answer
    }

    /**
     * The conversation as engine messages, without a system message: history
     * replays answers only, and thinking traces are UI state rather than
     * conversation content (keeps prompt tokens low).
     *
     * Shared by the Agent Turn, which supplies its own system prompt, and by
     * the plain chat path, which prepends the plain one.
     */
    private fun conversationTurns(conv: Conversation): List<com.bonsai.chat.engine.EngineMessage> =
        buildList {
            for (m in conv.messages) {
                val payload = m.content.ifBlank { continue }
                val role = when (m.role) {
                    ChatRoleDto.USER -> ChatRole.USER
                    ChatRoleDto.ASSISTANT -> ChatRole.ASSISTANT
                }
                add(com.bonsai.chat.engine.EngineMessage(role, payload))
            }
        }

    /**
     * Settles a turn the Agent Turn already answered.
     *
     * No model turn runs here, and none may: the sentence came from the pure
     * phrase function, and a summarising turn is exactly the place a side
     * effect gets invented. The step rows the Agent Turn emitted through
     * [putStep] are persisted onto the message like any other step.
     */
    private suspend fun settleHandledTurn(
        conv: Conversation,
        level: ReasoningLevel,
        handled: AgentTurnResult.Handled,
    ): String {
        val assistant = StoredMessage(
            role = ChatRoleDto.ASSISTANT,
            content = handled.answer,
            reasoningLevel = level.name,
            timestampMs = currentTimeMillis(),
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
            error = null,
            // Same transient off-state line as the plain settle path above.
            agentNotice = if (_state.value.agentNotice == AgentGate.OFF_NOTICE) {
                null
            } else {
                _state.value.agentNotice
            },
        )
        if (handled.answer.isNotBlank()) onAnswerReady(handled.answer)
        return handled.answer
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

        /**
         * The one honest line for a turn the agent path refused to enter because
         * of the active model. Shown to the user, never rendered into a prompt
         * and never persisted — and only when no other agent line already
         * claimed the notice slot this turn.
         */
        const val MODEL_CANNOT_USE_TOOLS =
            "This model can't use tools, so this is plain chat. Pick a larger model in Settings " +
                "to let the assistant act for you."

        /**
         * The one honest line when the Agent Turn's prompt exceeded the context
         * window even after halving and retrying (ADR 0004). The turn falls
         * through to the plain chat path, which carries a smaller prompt.
         */
        const val CONTEXT_TOO_SMALL_NOTICE =
            "The conversation is too long for the assistant to use tools here. " +
                "Answering with plain chat instead."

        fun elapsedLabel(startedMs: Long): String {
            val ms = (currentTimeMillis() - startedMs).coerceAtLeast(0)
            return if (ms < 1_000) "$ms ms" else "${ms / 1_000}.${(ms % 1_000) / 100} s"
        }
    }
}
