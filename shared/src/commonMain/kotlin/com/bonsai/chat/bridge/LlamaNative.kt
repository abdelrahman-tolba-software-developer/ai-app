package com.bonsai.chat.bridge

/**
 * Native sampling/generation knobs handed straight to the C bridge.
 * Values mirror the reference Bonsai sampling documented in the model card:
 * temp 1.0, top-p 0.95, top-k 20, min-p 0, presence 1.0, repeat 1.0,
 * repeat-last-n 64.
 */
data class NativeGenParams(
    val temp: Float,
    val topP: Float,
    val topK: Int,
    val minP: Float,
    val presencePenalty: Float,
    val repeatPenalty: Float,
    val repeatLastN: Int,
    val maxTokens: Int,
    val stopTags: List<String>,
)

/**
 * Callback shape the JNI layer invokes with raw UTF-8 batches
 * (referenced by name from native/jni/llama_jni.cpp — do not rename).
 */
interface GenerateCallback {
    fun onBatch(bytes: ByteArray)
}

/**
 * Thin platform bridge onto the `bonsai_*` C ABI (native/bridge). Both the
 * Android JNI actual and the iOS cinterop actual call the same functions.
 * All calls are synchronous; the engine invokes them on one dedicated
 * inference thread.
 */
expect object LlamaNative {

    /** Loads a GGUF; returns handle >0 or 0 on failure ([lastError]). */
    fun load(path: String, nCtx: Int, nGpuLayers: Int, flashAttn: Boolean, kvQ8: Boolean): Long

    /** Renders the embedded chat template for the message list. */
    fun applyTemplate(handle: Long, roles: List<String>, contents: List<String>, addGenPrompt: Boolean): String

    /** Runs generation on the calling thread; [onBatch] receives complete UTF-8 batches. */
    fun generate(handle: Long, prompt: String, params: NativeGenParams, onBatch: (String) -> Unit): Int

    fun cancel(handle: Long)

    fun unload(handle: Long)

    fun lastError(): String
}
