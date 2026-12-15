package com.bonsai.chat.engine

import com.bonsai.chat.bridge.LlamaNative
import com.bonsai.chat.bridge.NativeGenParams
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/**
 * [LlmEngine] on top of the native bridge.
 *
 * Contract (from the plan's performance section):
 *  - exactly one inference dispatcher: llama contexts are not thread-safe
 *    for concurrent decode, and the whole generate() call blocks that thread
 *  - `cancel()` flips the native abort flag; it is safe from any thread
 *  - token batches arrive already coalesced natively (~8 tokens / 25 ms) and
 *    are conflated once more on the Kotlin side for smooth UI frames
 */
class LlamaLlmEngine : LlmEngine {

    /** One permit == serialized access to the native context; llama.cpp
     * contexts must never decode concurrently. */
    private val inferenceDispatcher: CoroutineDispatcher =
        Dispatchers.Default.limitedParallelism(1)
    private val loadMutex = Mutex()

    @Volatile
    private var handle: Long = 0L

    override val isLoaded: Boolean get() = handle != 0L

    override suspend fun loadModel(modelPath: String, config: ModelConfig) {
        loadMutex.withLock {
            withContext(inferenceDispatcher) {
                if (handle != 0L) {
                    LlamaNative.unload(handle)
                    handle = 0L
                }
                val h = LlamaNative.load(
                    path = modelPath,
                    nCtx = config.contextTokens,
                    nGpuLayers = config.gpuLayers,
                    flashAttn = config.flashAttention,
                    kvQ8 = config.quantizedKvCache,
                )
                if (h == 0L) {
                    throw LlmException("model load failed: ${LlamaNative.lastError()}")
                }
                handle = h
            }
        }
    }

    override fun streamTurn(
        history: List<EngineMessage>,
        params: TurnParams,
    ): Flow<GenEvent> = callbackFlow {
        val h = handle
        if (h == 0L) {
            trySend(GenEvent.Error("no model loaded"))
            close(null)
            return@callbackFlow
        }
        var cancelled = false
        val job = launch {
            try {
                val h2 = withContext(inferenceDispatcher) {
                    val roles = history.map { it.role.wire }
                    val contents = history.map { it.content }
                    val prompt =
                        LlamaNative.applyTemplate(h, roles, contents, addGenPrompt = true)
                    val native = NativeGenParams(
                        temp = params.temperature,
                        topP = params.topP,
                        topK = params.topK,
                        minP = params.minP,
                        presencePenalty = params.presencePenalty,
                        repeatPenalty = params.repeatPenalty,
                        repeatLastN = params.repeatLastN,
                        maxTokens = params.maxTokens,
                        stopTags = params.stopTags,
                    )
                    // NOTE: same dispatcher as the outer withContext — a
                    // nested launch here would deadlock limitedParallelism(1)
                    LlamaNative.generate(h, prompt, native) { chunk ->
                        trySend(GenEvent.Chunk(chunk))
                    }
                }
                if (h2 < 0 && !cancelled) {
                    trySend(GenEvent.Error(LlamaNative.lastError()))
                } else {
                    trySend(GenEvent.Done)
                }
            } catch (t: Throwable) {
                trySend(GenEvent.Error(t.message ?: "inference failure"))
            }
            close(null)
        }
        awaitClose {
            cancelled = true
            LlamaNative.cancel(h)
            job.cancel()
        }
    }.conflate() // UI frame coalescing: newest chunk wins per collector tick

    override fun cancel() {
        val h = handle
        if (h != 0L) {
            LlamaNative.cancel(h)
        }
    }

    override suspend fun unload() {
        loadMutex.withLock {
            if (handle != 0L) {
                withContext(inferenceDispatcher) {
                    LlamaNative.cancel(handle)
                    LlamaNative.unload(handle)
                }
                handle = 0L
            }
        }
    }
}

class LlmException(message: String) : Exception(message)
