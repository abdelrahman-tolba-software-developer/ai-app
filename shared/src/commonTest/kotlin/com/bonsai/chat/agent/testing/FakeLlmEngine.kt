package com.bonsai.chat.agent.testing

import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.engine.GenEvent
import com.bonsai.chat.engine.LlmEngine
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.engine.TurnParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A hand-written [LlmEngine] that replays scripted `GenEvent` sequences, one
 * script per turn, and records every prompt it was handed.
 *
 * It exists so an orchestrator test can say "the model emits exactly this" and
 * then assert on what the model was shown — including that a turn made with the
 * agent gate off carries no tool catalogue, no memory block and no plan state
 * block. No mocking library, no device, no network, no real clock.
 *
 * Behaviour mirrors [com.bonsai.chat.engine.LlamaLlmEngine] where it matters:
 * a turn on an unloaded engine reports an error instead of streaming, and
 * `cancel()` ends an in-flight turn mid-stream without a terminal event.
 */
class FakeLlmEngine : LlmEngine {

    /** One recorded `streamTurn` call: everything the model was shown. */
    data class RecordedTurn(
        val history: List<EngineMessage>,
        val params: TurnParams,
    ) {
        /** The whole prompt in wire order, followed by the assistant prefix. */
        val prompt: String = buildString {
            history.forEach {
                append(it.role.wire).append(": ").append(it.content).append('\n')
            }
            append(params.assistantPrefix)
        }

        /** The system message, or null when the turn carried none. */
        val systemPrompt: String? =
            history.firstOrNull { it.role == ChatRole.SYSTEM }?.content
    }

    private class Script(val events: List<GenEvent>, val hangAfter: Int?)

    private val scripts = ArrayDeque<Script>()

    /** Every `streamTurn` call, in order. */
    val turns = mutableListOf<RecordedTurn>()

    /** Every `loadModel` call, in order. */
    val loadedPaths = mutableListOf<String>()
    val loadConfigs = mutableListOf<ModelConfig>()

    var cancels = 0
        private set

    var unloads = 0
        private set

    override var isLoaded = false
        private set

    /** Completed by [cancel] to end an in-flight turn mid-stream. */
    private var cancelGate: CompletableDeferred<Unit>? = null

    /** Queue one turn that replays [events] exactly — no terminal event is added. */
    fun script(vararg events: GenEvent) {
        scripts.addLast(Script(events.toList(), hangAfter = null))
    }

    /**
     * Queue one turn that streams [text] in [chunkSize]-character chunks and
     * then ends with [GenEvent.Done]. The chunking is what makes delimiter and
     * frame handling testable across chunk boundaries.
     */
    fun scriptText(text: String, chunkSize: Int = DEFAULT_CHUNK_CHARS) {
        require(chunkSize > 0) { "chunkSize must be positive" }
        val events = buildList {
            text.chunked(chunkSize).forEach { add(GenEvent.Chunk(it)) }
            add(GenEvent.Done)
        }
        script(*events.toTypedArray())
    }

    /** Queue one turn emitting a well-formed Tool Call frame. */
    fun scriptToolCall(name: String, argsJson: String = "{}") {
        scriptText(toolCallText(name, argsJson))
    }

    /** Queue one turn emitting a frame whose payload cannot be parsed. */
    fun scriptMalformedToolCall(payload: String = MALFORMED_PAYLOAD) {
        scriptText("$OPENER\n$payload\n$CLOSER")
    }

    /**
     * Queue a turn that replays [events] and then hangs mid-stream until
     * [cancel] lands (or the collector goes away). Nothing is emitted after
     * the hang — no [GenEvent.Done], no error — which is what a cancelled
     * native generation looks like from the caller's side.
     *
     * @param hangAfter index of the last event emitted before the hang.
     */
    fun scriptHang(vararg events: GenEvent, hangAfter: Int = events.lastIndex) {
        require(events.isNotEmpty()) { "a hanging turn needs at least one event" }
        require(hangAfter in events.indices) { "hangAfter out of range" }
        scripts.addLast(Script(events.toList(), hangAfter))
    }

    override suspend fun loadModel(modelPath: String, config: ModelConfig) {
        loadedPaths += modelPath
        loadConfigs += config
        isLoaded = true
    }

    override fun streamTurn(
        history: List<EngineMessage>,
        params: TurnParams,
    ): Flow<GenEvent> = flow {
        turns += RecordedTurn(history, params)
        if (!isLoaded) {
            emit(GenEvent.Error(NO_MODEL_LOADED))
            return@flow
        }
        val script = scripts.removeFirstOrNull()
            ?: throw IllegalStateException(
                "FakeLlmEngine has no scripted turn left for turn #${turns.size}",
            )
        val gate = CompletableDeferred<Unit>()
        cancelGate = gate
        try {
            script.events.forEachIndexed { index, event ->
                if (gate.isCompleted) return@flow
                emit(event)
                if (script.hangAfter == index) {
                    gate.await()
                    return@flow
                }
            }
        } finally {
            if (cancelGate === gate) cancelGate = null
        }
    }

    override fun cancel() {
        cancels++
        cancelGate?.complete(Unit)
    }

    override suspend fun unload() {
        unloads++
        isLoaded = false
    }

    companion object {
        /**
         * The frame an Agent Turn asks the model to emit. The tool-call protocol
         * ticket owns the canonical values; keep these in step with it.
         */
        const val OPENER = "<<TOOL>>"
        const val CLOSER = "<<END>>"

        const val NO_MODEL_LOADED = "no model loaded"

        /** Roughly the native batch size (~8 tokens), so tests exercise chunk boundaries. */
        const val DEFAULT_CHUNK_CHARS = 8

        /** One well-formed Tool Call: exactly the two keys `name` and `args`. */
        fun toolCallText(name: String, argsJson: String = "{}"): String =
            "$OPENER\n{\"name\":\"$name\",\"args\":$argsJson}\n$CLOSER"

        /** Deliberately unparseable: the `to` value is missing. */
        const val MALFORMED_PAYLOAD =
            "{\"name\": \"whatsapp.open_chat\", \"args\": {\"to\": }}"
    }
}
