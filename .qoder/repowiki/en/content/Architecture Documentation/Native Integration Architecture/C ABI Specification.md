# C ABI Specification

<cite>
**Referenced Files in This Document**
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [PIN.md](file://native/PIN.md)
</cite>

## Table of Contents
1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Core Components](#core-components)
4. [Architecture Overview](#architecture-overview)
5. [Detailed Component Analysis](#detailed-component-analysis)
6. [Dependency Analysis](#dependency-analysis)
7. [Performance Considerations](#performance-considerations)
8. [Troubleshooting Guide](#troubleshooting-guide)
9. [Conclusion](#conclusion)

## Introduction
This document specifies the stable C ABI exposed by `bonsai_bridge.h`. It is the contract between Kotlin and llama.cpp, used by both the Android JNI wrapper and the iOS Kotlin/Native cinterop layer. The ABI is intentionally narrow so that swapping stock llama.cpp for the PrismML fork requires only a rebuild, not changes to Kotlin or this header.

The bridge provides:
- Model loading and unloading
- Chat template rendering
- Synchronous generation with streaming callbacks
- Generation cancellation
- Thread-local error reporting
- A simple malloc/free memory ownership protocol

## Project Structure
The relevant code spans three layers:
- Native C ABI definition and implementation under `native/bridge`
- Platform bridges under `shared/src/*/kotlin/com/bonsai/chat/bridge`
- Android JNI glue under `native/jni`

```mermaid
graph TB
subgraph "Kotlin shared"
LK["LlamaNative.kt<br/>expect API + NativeGenParams"]
end
subgraph "Android"
LA["LlamaNative.android.kt<br/>JNI actual"]
JN["llama_jni.cpp<br/>RegisterNatives"]
end
subgraph "iOS"
LI["LlamaNative.ios.kt<br/>cinterop actual"]
end
subgraph "Native C ABI"
HB["bonsai_bridge.h<br/>stable contract"]
HC["bonsai_bridge.cpp<br/>Session, sampler, KV reuse"]
end
subgraph "llama.cpp"
LC["llama.h / ggml.h"]
end
LK --> LA
LK --> LI
LA --> JN
JN --> HB
LI --> HB
HB --> HC
HC --> LC
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)

## Core Components
The ABI defines one configuration structure, one callback type, and six functions plus an error accessor:
- `bonsai_gen_params`: sampling and stop configuration
- `bonsai_batch_cb`: streaming token delivery callback
- `bonsai_load`, `bonsai_unload`: session lifecycle
- `bonsai_apply_template`, `bonsai_free_string`: chat template rendering and string ownership
- `bonsai_generate`, `bonsai_cancel`: synchronous generation with streaming and abort
- `bonsai_last_error`: thread-local error message

Key design points:
- All public symbols are wrapped in `extern "C"` for C ABI stability.
- Handles are opaque `int64_t` pointers to internal `Session` objects.
- Memory allocated by `bonsai_apply_template` must be released via `bonsai_free_string`.
- Callbacks receive complete UTF-8 batches; partial UTF-8 sequences are never emitted.
- Generation is synchronous on the calling thread; cancellation is cooperative via an atomic flag.

**Section sources**
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)

## Architecture Overview
The call path from Kotlin to native is platform-specific but converges on the same C ABI.

```mermaid
sequenceDiagram
participant K as "Kotlin LlamaNative"
participant A as "Android JNI (llama_jni.cpp)"
participant I as "iOS cinterop (LlamaNative.ios.kt)"
participant B as "bonsai_bridge.cpp"
participant L as "llama.cpp"
Note over K : load()
K->>A : nativeLoad(...)
A->>B : bonsai_load(...)
B->>L : llama_model_load_from_file(...)
L-->>B : model handle
B-->>A : int64_t session handle
A-->>K : Long handle
Note over K : applyTemplate()
K->>A : nativeApplyTemplate(...)
A->>B : bonsai_apply_template(...)
B-->>A : malloc'ed UTF-8 string
A->>B : bonsai_free_string(...)
A-->>K : String
Note over K : generate()
K->>A : nativeGenerate(..., GenerateCallback)
A->>B : bonsai_generate(..., bonsai_batch_cb, user)
loop until done or cancel
B->>L : llama_decode / sample
L-->>B : token piece
B-->>A : on_batch(user, utf8, len)
A-->>K : onBatch(bytes)
end
B-->>A : generated count or -1
A-->>K : Int
Note over K : cancel()
K->>A : nativeCancel(handle)
A->>B : bonsai_cancel(handle)
```

**Diagram sources**
- [LlamaNative.android.kt:23-80](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L80)
- [llama_jni.cpp:22-149](file://native/jni/llama_jni.cpp#L22-L149)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)

## Detailed Component Analysis

### Data Structures

#### bonsai_gen_params
Fields and their effects:
- `temp`: Sampling temperature. If greater than zero, top-k/top-p/min-p/temp sampling is enabled; otherwise greedy decoding is used.
- `top_p`: Nucleus sampling threshold. Applied when `temp > 0`.
- `top_k`: Top-k sampling limit. Applied when `temp > 0`.
- `min_p`: Minimum probability threshold. Applied when `temp > 0`.
- `presence_penalty`: Presence penalty applied through the sampler chain.
- `repeat_penalty`: Repetition penalty applied through the sampler chain.
- `repeat_last_n`: Penalty window length for repetition penalties.
- `max_tokens`: Upper bound on tokens generated per call.
- `stop_tags` and `stop_tag_count`: Array of NUL-terminated UTF-8 strings. Generation stops when any tag appears in accumulated output; partial tag text may already have been emitted.

Notes:
- The reference Bonsai sampling defaults are documented in the Kotlin layer and mirrored into the native sampler chain.
- Stop tags are checked against all text generated during the call.

**Section sources**
- [bonsai_bridge.h:14-25](file://native/bridge/bonsai_bridge.h#L14-L25)
- [bonsai_bridge.cpp:273-292](file://native/bridge/bonsai_bridge.cpp#L273-L292)
- [bonsai_bridge.cpp:119-127](file://native/bridge/bonsai_bridge.cpp#L119-L127)
- [LlamaNative.kt:3-19](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L3-L19)

#### bonsai_batch_cb
Signature: `void (*bonsai_batch_cb)(void *user, const char *utf8, int32_t len)`
- Delivers complete UTF-8 batches.
- Called synchronously from the generation loop.
- `user` is the caller-supplied pointer passed through `bonsai_generate`.

Platform bridging:
- Android JNI wraps the callback to call a Kotlin interface method with a byte array.
- iOS cinterop wraps the callback to invoke a Kotlin lambda.

**Section sources**
- [bonsai_bridge.h:27-28](file://native/bridge/bonsai_bridge.h#L27-L28)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [LlamaNative.ios.kt:82-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L82-L99)

### Function Reference

#### bonsai_load
- Purpose: Load a GGUF model and create a context.
- Parameters:
  - `model_path`: Path to the GGUF file.
  - `n_ctx`: Desired context size; allocation falls back through a ladder (`n_ctx`, `n_ctx/2`, `n_ctx/4`) down to 2048.
  - `n_gpu_layers`: Number of layers offloaded to GPU.
  - `flash_attn`: Enable flash attention when non-zero.
  - `kv_q8`: Use Q8_0 KV cache types when non-zero.
- Returns: Opaque session handle (>0) on success, 0 on failure. On failure, set `bonsai_last_error`.
- Behavior:
  - Creates a `Session` holding model, context, vocab, cancel flag, mutex, and KV token prefix.
  - Applies batch and ubatch sizes internally.
  - Context creation uses the ladder fallback to maximize chance of success.

Error conditions:
- Model load failure returns 0 and sets an error including the model path.
- Context creation failure after exhausting the ladder returns 0 with an explanatory error.

**Section sources**
- [bonsai_bridge.h:30-33](file://native/bridge/bonsai_bridge.h#L30-L33)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

#### bonsai_unload
- Purpose: Destroy a session and free model/context resources.
- Parameters:
  - `handle`: Session handle returned by `bonsai_load`. Passing 0 is a no-op.
- Behavior: Deletes the underlying `Session`, which frees the context and model.

**Section sources**
- [bonsai_bridge.h:35](file://native/bridge/bonsai_bridge.h#L35)
- [bonsai_bridge.cpp:172-176](file://native/bridge/bonsai_bridge.cpp#L172-L176)

#### bonsai_apply_template
- Purpose: Render the model’s embedded chat template for a list of roles and contents.
- Parameters:
  - `handle`: Valid session handle.
  - `roles`: Array of role names.
  - `contents`: Array of message contents.
  - `n`: Number of messages.
  - `add_gen_prompt`: When non-zero, append assistant prompt suffix.
- Returns: `malloc`-allocated NUL-terminated UTF-8 string, or `NULL` on invalid handle. Callers must release with `bonsai_free_string`.
- Behavior:
  - Attempts `llama_chat_apply_template`; if unsupported, falls back to a simple ChatML-style render.
  - Protected by a per-session mutex.

Error conditions:
- Invalid handle returns `NULL` and sets an error.

**Section sources**
- [bonsai_bridge.h:37-43](file://native/bridge/bonsai_bridge.h#L37-L43)
- [bonsai_bridge.cpp:81-117](file://native/bridge/bonsai_bridge.cpp#L81-L117)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)

#### bonsai_free_string
- Purpose: Free a string previously returned by `bonsai_apply_template`.
- Parameters:
  - `s`: Pointer returned by `bonsai_apply_template`, or `NULL`.
- Behavior: Calls `free`.

**Section sources**
- [bonsai_bridge.h:43](file://native/bridge/bonsai_bridge.h#L43)
- [bonsai_bridge.cpp:196-198](file://native/bridge/bonsai_bridge.cpp#L196-L198)

#### bonsai_generate
- Purpose: Run synchronous generation on the calling thread with streaming callbacks.
- Parameters:
  - `handle`: Valid session handle.
  - `prompt`: Input text to prefill and optionally extend previous KV state.
  - `params`: Sampling and stop configuration.
  - `on_batch`: Callback invoked with complete UTF-8 batches.
  - `user`: Opaque pointer forwarded to `on_batch`.
- Returns: Number of tokens generated, or `-1` on error or early cancellation.
- Behavior:
  - Validates arguments; sets error and returns `-1` if invalid.
  - Tokenizes the full prompt using two passes.
  - Rejects prompts longer than the context window.
  - Implements exact KV prefix reuse: if the new prompt begins with the previously cached tokens, only the suffix is decoded.
  - Prefills remaining tokens in chunks, checking cancellation.
  - Builds a sampler chain: penalties first, then optional top-k/top-p/min-p/temp/distribution, or greedy when `temp <= 0`.
  - Decodes tokens one at a time, appending pieces, checking stop tags, and flushing complete UTF-8 batches either every ~8 tokens or every ~25 ms.
  - Flushes remaining pending bytes before returning.
  - Frees the sampler chain.

Error conditions:
- Invalid arguments return `-1`.
- Tokenization failures return `-1`.
- Prompt exceeding context window returns `-1`.
- Decode failures return `-1`.
- Cancellation returns `-1` after flushing any pending output.

**Section sources**
- [bonsai_bridge.h:45-51](file://native/bridge/bonsai_bridge.h#L45-L51)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

#### bonsai_cancel
- Purpose: Signal an ongoing generation to stop promptly.
- Parameters:
  - `handle`: Session handle.
- Behavior: Sets an atomic cancel flag on the session. The next check inside `bonsai_generate` will flush pending output and return `-1`.

**Section sources**
- [bonsai_bridge.h:53](file://native/bridge/bonsai_bridge.h#L53)
- [bonsai_bridge.cpp:200-204](file://native/bridge/bonsai_bridge.cpp#L200-L204)

#### bonsai_last_error
- Purpose: Retrieve the last error message for the current thread.
- Returns: Non-null C string describing the most recent error.
- Behavior: Backed by a `thread_local` string; always returns a valid pointer.

**Section sources**
- [bonsai_bridge.h:55-56](file://native/bridge/bonsai_bridge.h#L55-L56)
- [bonsai_bridge.cpp:31-35](file://native/bridge/bonsai_bridge.cpp#L31-L35)
- [bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)

### Internal State and Concurrency

#### Session
Holds:
- `llama_model*`
- `llama_context*`
- `llama_vocab*`
- Atomic cancel flag
- Per-session mutex protecting template rendering and generation
- Vector of tokens currently resident in the KV cache for prefix reuse

Thread-safety guarantees:
- Each function acquires the session mutex where needed.
- Cancellation is atomic and checked at safe points.
- Error reporting is thread-local.

```mermaid
classDiagram
class Session {
+llama_model* model
+llama_context* ctx
+llama_vocab* vocab
+atomic<bool> cancel
+mutex mu
+vector<llama_token> kv_tokens
+~Session()
}
class bonsai_gen_params {
+float temp
+float top_p
+int32_t top_k
+float min_p
+float presence_penalty
+float repeat_penalty
+int32_t repeat_last_n
+int32_t max_tokens
+const char* const* stop_tags
+int32_t stop_tag_count
}
class bonsai_batch_cb {
<<callback>>
+invoke(user, utf8, len)
}
Session : "owns"
bonsai_generate : "uses Session"
bonsai_apply_template : "locks Session.mu"
bonsai_cancel : "sets Session.cancel"
```

**Diagram sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.h:14-28](file://native/bridge/bonsai_bridge.h#L14-L28)

### Usage Patterns and Examples

#### Loading and Unloading
- Call `bonsai_load` with the model path and desired context/GPU settings.
- Check the returned handle; if it is 0, read `bonsai_last_error()` for details.
- After use, call `bonsai_unload` exactly once per successful load.

#### Rendering a Chat Template
- Build arrays of roles and contents.
- Call `bonsai_apply_template` with the handle and message lists.
- If the result is non-null, process the string and then call `bonsai_free_string`.
- If null, inspect `bonsai_last_error()`.

#### Streaming Generation
- Prepare `bonsai_gen_params` with desired sampling values and optional stop tags.
- Provide a `bonsai_batch_cb` implementation that accumulates or renders UTF-8 text.
- Call `bonsai_generate`; it will invoke the callback multiple times with complete UTF-8 batches.
- To abort early, call `bonsai_cancel` from another thread; the generator will flush and return `-1`.

#### Error Handling Strategy
- Always check return values:
  - `bonsai_load` returns 0 on failure.
  - `bonsai_generate` returns negative on error or cancellation.
  - `bonsai_apply_template` returns NULL on invalid handle.
- Read `bonsai_last_error()` immediately after a failure.
- Ensure cleanup paths always call `bonsai_free_string` for strings obtained from `bonsai_apply_template`.

**Section sources**
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)

## Dependency Analysis
The ABI depends on llama.cpp’s public C API while hiding its internals behind a minimal surface.

```mermaid
graph LR
HB["bonsai_bridge.h"] --> HC["bonsai_bridge.cpp"]
HC --> LH["llama.h"]
HC --> GH["ggml.h"]
LA["LlamaNative.android.kt"] --> JN["llama_jni.cpp"]
JN --> HB
LI["LlamaNative.ios.kt"] --> HB
```

**Diagram sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:14-25](file://native/bridge/bonsai_bridge.cpp#L14-L25)
- [llama_jni.cpp:1-10](file://native/jni/llama_jni.cpp#L1-L10)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)

**Section sources**
- [bonsai_bridge.cpp:14-25](file://native/bridge/bonsai_bridge.cpp#L14-L25)
- [llama_jni.cpp:1-10](file://native/jni/llama_jni.cpp#L1-L10)

## Performance Considerations
- Context ladder: `bonsai_load` tries decreasing context sizes to avoid allocation failures on constrained devices.
- Batch timing: `bonsai_generate` emits batches roughly every 8 tokens or every 25 ms, whichever comes first, balancing latency and throughput.
- KV prefix reuse: Exact matching of the previous KV token sequence avoids re-decoding common prefixes across turns.
- Sampler chain order: Penalties are applied before sampling parameters; greedy mode bypasses stochastic samplers when `temp <= 0`.
- Platform defaults:
  - Android typically runs CPU-only inference with default KV precision.
  - iOS offloads layers to Metal and can enable Q8_0 KV cache to reduce memory usage.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- `bonsai_load` returns 0:
  - Verify the model path exists and is readable.
  - Reduce `n_ctx` or disable quantized KV cache if memory is insufficient.
  - Inspect `bonsai_last_error()` for the specific reason.
- `bonsai_generate` returns -1:
  - Validate arguments: handle, params pointer, and callback must be non-null.
  - Ensure the prompt fits within the context window.
  - Check `bonsai_last_error()` for tokenization or decode errors.
- No callback invocations:
  - Confirm the callback is provided and invoked on the expected thread.
  - On Android, ensure the JNI callback registration succeeded and the Kotlin `GenerateCallback` is reachable.
- Memory leaks:
  - Always call `bonsai_free_string` for results from `bonsai_apply_template`.
  - Ensure `bonsai_unload` is called for every successful `bonsai_load`.

**Section sources**
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [llama_jni.cpp:165-190](file://native/jni/llama_jni.cpp#L165-L190)

## Conclusion
The `bonsai_bridge.h` ABI is a small, stable boundary that isolates Kotlin from llama.cpp internals. It supports robust model loading, template rendering, streaming generation, cancellation, and clear error reporting. Its design enables swapping stock llama.cpp for the PrismML fork without changing Kotlin code, requiring only a submodule pin and rebuild. Follow the documented parameter contracts, callback semantics, and memory ownership rules to ensure correct behavior across Android and iOS.

[No sources needed since this section summarizes without analyzing specific files]