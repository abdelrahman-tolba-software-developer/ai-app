package com.bonsai.chat.bridge

import com.bonsai.chat.cinterop.bonsai_apply_template
import com.bonsai.chat.cinterop.bonsai_batch_cb
import com.bonsai.chat.cinterop.bonsai_cancel
import com.bonsai.chat.cinterop.bonsai_free_string
import com.bonsai.chat.cinterop.bonsai_gen_params
import com.bonsai.chat.cinterop.bonsai_generate
import com.bonsai.chat.cinterop.bonsai_last_error
import com.bonsai.chat.cinterop.bonsai_load
import com.bonsai.chat.cinterop.bonsai_unload
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.StaticCString
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.asCPointer
import kotlinx.cinterop.asNative
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.NativePointed
import kotlinx.cinterop.NativePtr
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value

/** iOS actual: cinterop shell onto the same bonsai_* C ABI (static cinterop klib). */
@OptIn(ExperimentalForeignApi::class)
actual object LlamaNative {

    actual fun load(path: String, nCtx: Int, nGpuLayers: Int, flashAttn: Boolean, kvQ8: Boolean): Long =
        memScoped {
            bonsai_load(path.cstr, nCtx, nGpuLayers, if (flashAttn) 1 else 0, if (kvQ8) 1 else 0)
        }

    actual fun applyTemplate(
        handle: Long,
        roles: List<String>,
        contents: List<String>,
        addGenPrompt: Boolean,
    ): String = memScoped {
        val n = roles.size
        val rolePtrs = allocArray<StaticCString>(n)
        val contentPtrs = allocArray<StaticCString>(n)
        roles.forEachIndexed { i, r -> rolePtrs[i] = r.cstr }
        contents.forEachIndexed { i, c -> contentPtrs[i] = c.cstr }
        val out = bonsai_apply_template(handle, rolePtrs, contentPtrs, n, if (addGenPrompt) 1 else 0)
        val result = out?.toKString() ?: ""
        if (out != null) bonsai_free_string(out)
        result
    }

    actual fun generate(handle: Long, prompt: String, params: NativeGenParams, onBatch: (String) -> Unit): Int =
        memScoped {
            // pass the Kotlin lambda to the C callback through a heap box
            val box = alloc<CPointerVar<BatchBoxHolder>>()
            val holder = nativeHeap.alloc<BatchBoxHolder>()
            holder.onBatch = onBatch
            box.value = holder.ptr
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
                    val tags = allocArray<StaticCString>(params.stopTags.size)
                    params.stopTags.forEachIndexed { i, t -> tags[i] = t.cstr }
                    stop_tags = tags
                    stop_tag_count = params.stopTags.size
                }
            }
            try {
                bonsai_generate(
                    handle,
                    prompt.cstr,
                    p.ptr,
                    staticCFunction { user: COpaquePointer?, utf8: CPointer<ByteVar>?, len: Int ->
                        if (user != null && utf8 != null && len > 0) {
                            val h = user.asCPointer<BatchBoxHolder>()?.asNative<BatchBoxHolder>()
                            h?.onBatch?.invoke(utf8.toKString())
                        }
                    },
                    box.ptr,
                )
            } finally {
                // safe: the native call is synchronous and has returned
                nativeHeap.free(box.value!!)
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

/** Heap box carrying the Kotlin callback across the C boundary. */
@OptIn(ExperimentalForeignApi::class)
private class BatchBoxHolder(
    override val rawPointer: NativePtr,
) : NativePointed(rawPointer) {
    var onBatch: ((String) -> Unit)? = null
}
