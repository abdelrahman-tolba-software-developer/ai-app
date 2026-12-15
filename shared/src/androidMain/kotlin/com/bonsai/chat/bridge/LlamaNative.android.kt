package com.bonsai.chat.bridge

import java.nio.charset.StandardCharsets

/** Android actual: JNI shell onto libbonsai (native/jni/llama_jni.cpp, RegisterNatives). */
actual object LlamaNative {

    private var available = false

    init {
        runCatching {
            System.loadLibrary("bonsai")
            available = true
        }
    }

    private fun ensureAvailable() {
        if (!available) {
            throw IllegalStateException("libbonsai not available on this ABI (emulator x86_64 build missing?)")
        }
    }

    actual fun load(path: String, nCtx: Int, nGpuLayers: Int, flashAttn: Boolean, kvQ8: Boolean): Long {
        ensureAvailable()
        return nativeLoad(path, nCtx, nGpuLayers, flashAttn, kvQ8)
    }

    actual fun applyTemplate(
        handle: Long,
        roles: List<String>,
        contents: List<String>,
        addGenPrompt: Boolean,
    ): String {
        ensureAvailable()
        return nativeApplyTemplate(handle, roles.toTypedArray(), contents.toTypedArray(), addGenPrompt)
    }

    actual fun generate(handle: Long, prompt: String, params: NativeGenParams, onBatch: (String) -> Unit): Int {
        ensureAvailable()
        val callback = object : GenerateCallback {
            override fun onBatch(bytes: ByteArray) {
                onBatch(String(bytes, StandardCharsets.UTF_8))
            }
        }
        return nativeGenerate(
            handle, prompt,
            params.temp, params.topP, params.topK, params.minP,
            params.presencePenalty, params.repeatPenalty, params.repeatLastN,
            params.maxTokens,
            params.stopTags.toTypedArray(),
            callback,
        )
    }

    actual fun cancel(handle: Long) {
        if (available) nativeCancel(handle)
    }

    actual fun unload(handle: Long) {
        if (available) nativeUnload(handle)
    }

    actual fun lastError(): String = if (available) nativeLastError() else "libbonsai unavailable"

    // Signatures must match g_methods in native/jni/llama_jni.cpp exactly.
    private external fun nativeLoad(path: String, nCtx: Int, nGpuLayers: Int, flashAttn: Boolean, kvQ8: Boolean): Long
    private external fun nativeApplyTemplate(
        handle: Long, roles: Array<String>, contents: Array<String>, addGenPrompt: Boolean,
    ): String

    private external fun nativeGenerate(
        handle: Long, prompt: String,
        temp: Float, topP: Float, topK: Int, minP: Float,
        presence: Float, repeatPen: Float, repeatLastN: Int, maxTokens: Int,
        stopTags: Array<String>, callback: GenerateCallback,
    ): Int

    private external fun nativeCancel(handle: Long)
    private external fun nativeUnload(handle: Long)
    private external fun nativeLastError(): String
}
