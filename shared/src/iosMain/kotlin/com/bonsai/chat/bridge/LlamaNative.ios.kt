package com.bonsai.chat.bridge

import com.bonsai.chat.cinterop.bonsai_apply_template
import com.bonsai.chat.cinterop.bonsai_cancel
import com.bonsai.chat.cinterop.bonsai_free_string
import com.bonsai.chat.cinterop.bonsai_gen_params
import com.bonsai.chat.cinterop.bonsai_generate
import com.bonsai.chat.cinterop.bonsai_last_error
import com.bonsai.chat.cinterop.bonsai_load
import com.bonsai.chat.cinterop.bonsai_unload
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVarOf
import kotlinx.cinterop.CPointed
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.NativePtr
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.rawValue
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.set
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString

/**
 * iOS actual: cinterop shell onto the same bonsai_* C ABI (static cinterop klib).
 *
 * The bridge hands a `void *user` to the batch callback, but a Kotlin lambda
 * cannot be turned into a `void *`, so the lambda lives in this table and the
 * `user` pointer is only its key. Keys are removed as soon as the synchronous
 * call returns.
 */
@OptIn(ExperimentalForeignApi::class)
private val batchCallbacks = mutableMapOf<NativePtr, (String) -> Unit>()

/** Builds a `const char *const *` array whose storage lives in [this]. */
@OptIn(ExperimentalForeignApi::class)
private fun MemScope.cstringArray(values: List<String>): CPointer<CPointerVarOf<CPointer<ByteVar>>> {
    val arr = allocArray<CPointerVarOf<CPointer<ByteVar>>>(values.size)
    values.forEachIndexed { i, v -> arr[i] = v.cstr.getPointer(this) }
    return arr
}

@OptIn(ExperimentalForeignApi::class)
actual object LlamaNative {

    actual fun load(path: String, nCtx: Int, nGpuLayers: Int, flashAttn: Boolean, kvQ8: Boolean): Long =
        bonsai_load(path, nCtx, nGpuLayers, if (flashAttn) 1 else 0, if (kvQ8) 1 else 0)

    actual fun applyTemplate(
        handle: Long,
        roles: List<String>,
        contents: List<String>,
        addGenPrompt: Boolean,
    ): String = memScoped {
        val out = bonsai_apply_template(
            handle,
            cstringArray(roles),
            cstringArray(contents),
            roles.size,
            if (addGenPrompt) 1 else 0,
        )
        val result = out?.toKString() ?: ""
        if (out != null) bonsai_free_string(out)
        result
    }

    actual fun generate(handle: Long, prompt: String, params: NativeGenParams, onBatch: (String) -> Unit): Int =
        memScoped {
            val box = alloc<IntVar>()
            batchCallbacks[box.ptr.rawValue] = onBatch
            try {
                val p = alloc<bonsai_gen_params>().apply {
                    temp = params.temp
                    top_p = params.topP
                    top_k = params.topK
                    min_p = params.minP
                    presence_penalty = params.presencePenalty
                    repeat_penalty = params.repeatPenalty
                    repeat_last_n = params.repeatLastN
                    max_tokens = params.maxTokens
                    if (params.stopTags.isEmpty()) {
                        stop_tags = null
                        stop_tag_count = 0
                    } else {
                        stop_tags = cstringArray(params.stopTags)
                        stop_tag_count = params.stopTags.size
                    }
                }
                bonsai_generate(
                    handle,
                    prompt,
                    p.ptr,
                    staticCFunction { user: CPointer<out CPointed>?, utf8: CPointer<ByteVar>?, len: Int ->
                        if (user != null && utf8 != null && len > 0) {
                            // The bridge flushes pending.data() with an explicit
                            // byte count and no NUL terminator, so read exactly
                            // len bytes rather than toKString().
                            batchCallbacks[user.rawValue]?.invoke(utf8.readBytes(len).decodeToString())
                        }
                    },
                    box.ptr,
                )
            } finally {
                // safe: bonsai_generate is synchronous on the calling thread
                batchCallbacks.remove(box.ptr.rawValue)
            }
        }

    actual fun cancel(handle: Long) {
        bonsai_cancel(handle)
    }

    actual fun unload(handle: Long) {
        bonsai_unload(handle)
    }

    actual fun lastError(): String = bonsai_last_error()?.toKString() ?: "unknown error"
}
