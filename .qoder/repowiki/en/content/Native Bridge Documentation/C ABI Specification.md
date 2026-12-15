# C ABI Specification

<cite>
**Referenced Files in This Document**
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [PIN.md](file://native/PIN.md)
</cite>

## Table of Contents
1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [ABI Surface and Data Structures](#abi-surface-and-data-structures)
4. [Function Reference](#function-reference)
5. [Memory Ownership Model](#memory-ownership-model)
6. [Thread Safety and Concurrency Contract](#thread-safety-and-concurrency-contract)
7. [Platform Integration Points](#platform-integration-points)
8. [Architecture Overview](#architecture-overview)
9. [Detailed Component Analysis](#detailed-component-analysis)
10. [Dependency Analysis](#dependency-analysis)
11. [Performance Considerations](#performance-considerations)
12. [Troubleshooting Guide](#troubleshooting-guide)
13. [Versioning and Backward Compatibility](#versioning-and-backward-compatibility)
14. [Conclusion](#conclusion)

## Introduction
This document specifies the stable C ABI boundary exposed by `bonsai_bridge.h`. It is the contract between the Kotlin application layer and the native inference implementation built over llama.cpp. The bridge provides model loading, chat template rendering, synchronous streaming generation, cancellation, error reporting, and resource cleanup.

The ABI is intentionally narrow so that the underlying llama.cpp dependency can be upgraded from the stock repository to the PrismML fork without changing Kotlin code. The public llama.cpp C API remains compatible across both targets; only the submodule pin and rebuild change.

## Project Structure
The native bridge lives under `native/bridge`, with platform integration on Android through JNI and on iOS through Kotlin/Native cinterop.

```mermaid
graph TB
KotlinCommon["Kotlin common<br/>LlamaNative.kt"] --> AndroidActual["Android actual<br/>LlamaNative.android.kt"]
KotlinCommon --> IosActual["iOS actual<br/>LlamaNative.ios.kt"]
AndroidActual --> JniWrapper["JNI wrapper<br/>llama_jni.cpp"]
IosActual --> CinteropDef["cinterop definition<br/>bonsai.def"]
JniWrapper --> BridgeHeader["C ABI header<br/>bonsai_bridge.h"]
CinteropDef --> BridgeHeader
BridgeHeader --> BridgeImpl["Bridge implementation<br/>bonsai_bridge.cpp"]
BridgeImpl --> LlamaCpp["llama.cpp C API"]
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## ABI Surface and Data Structures
The ABI exposes one configuration struct, one callback type, and a set of functions for session lifecycle, template rendering, generation, cancellation, and error inspection.

### Configuration Struct
`bonsai_gen_params` carries sampling parameters passed into generation.

| Field | Type | Meaning | Notes |
|---|---|---|---|
| `temp` | `float` | Temperature | Greater than zero enables top-k/top-p/min-p/temp sampling; zero selects greedy decoding. |
| `top_p` | `float` | Nucleus sampling probability threshold | Used when temperature is greater than zero. |
| `top_k` | `int32_t` | Top-k candidate count | Used when temperature is greater than zero. |
| `min_p` | `float` | Minimum token probability | Used when temperature is greater than zero. |
| `presence_penalty` | `float` | Presence penalty | Applied during sampler chain construction. |
| `repeat_penalty` | `float` | Repetition penalty | Applied during sampler chain construction. |
| `repeat_last_n` | `int32_t` | Window length for repetition penalties | Passed to the penalty sampler. |
| `max_tokens` | `int32_t` | Maximum tokens to generate | Generation loop terminates at this limit. |
| `stop_tags` | `const char *const *` | Array of NUL-terminated UTF-8 strings | May be `nullptr` when `stop_tag_count` is zero. |
| `stop_tag_count` | `int32_t` | Number of stop tags | Zero means no stop tags. |

The Kotlin counterpart is `NativeGenParams`, which maps directly onto these fields before being handed to the platform bridge.

### Callback Type
`bonsai_batch_cb(user, utf8, len)` delivers complete UTF-8 batches. The caller must not assume a fixed size; batches are emitted approximately every eight tokens or 25 milliseconds.

### Return Codes and Error Handling
- `bonsai_load` returns a positive session handle on success and `0` on failure.
- `bonsai_generate` returns the number of generated tokens on success and `-1` on error.
- `bonsai_apply_template` returns a `malloc`-allocated string or `NULL`.
- `bonsai_last_error` always returns a non-null pointer to a thread-local message.

Errors are stored per-thread and retrieved via `bonsai_last_error`. Callers should inspect it after any function returning an error indicator.

**Section sources**
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [LlamaNative.kt:9-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L9-L27)

## Function Reference

### Session Lifecycle

#### `bonsai_load`
- **Signature:** `int64_t bonsai_load(const char *model_path, int32_t n_ctx, int32_t n_gpu_layers, int32_t flash_attn, int32_t kv_q8);`
- **Purpose:** Load a GGUF model and create a context.
- **Parameters:**
  - `model_path`: Path to the GGUF file.
  - `n_ctx`: Requested context window.
  - `n_gpu_layers`: Number of layers offloaded to GPU.
  - `flash_attn`: Non-zero enables flash attention.
  - `kv_q8`: Non-zero uses Q8_0 KV cache quantization.
- **Return:** Positive session handle on success; `0` on failure.
- **Behavior:** If allocation fails, the implementation retries with `n_ctx`, `n_ctx/2`, and `n_ctx/4`. A successful call allocates a `Session` object whose lifetime ends with `bonsai_unload`.

#### `bonsai_unload`
- **Signature:** `void bonsai_unload(int64_t handle);`
- **Purpose:** Destroy the session and release model and context resources.
- **Parameters:** `handle` returned by `bonsai_load`. Passing `0` is safe and has no effect.

### Template Rendering

#### `bonsai_apply_template`
- **Signature:** `char *bonsai_apply_template(int64_t handle, const char *const *roles, const char *const *contents, int32_t n, int32_t add_gen_prompt);`
- **Purpose:** Render the model’s embedded chat template for a list of role/content pairs.
- **Parameters:**
  - `handle`: Valid session handle.
  - `roles`: Array of NUL-terminated UTF-8 role strings.
  - `contents`: Array of NUL-terminated UTF-8 content strings.
  - `n`: Number of messages.
  - `add_gen_prompt`: Non-zero appends the assistant prompt suffix.
- **Return:** `malloc`-allocated UTF-8 string or `NULL` on invalid handle.
- **Ownership:** Caller must free the result with `bonsai_free_string`.

#### `bonsai_free_string`
- **Signature:** `void bonsai_free_string(char *s);`
- **Purpose:** Free a string returned by `bonsai_apply_template`.

### Generation and Cancellation

#### `bonsai_generate`
- **Signature:** `int32_t bonsai_generate(int64_t handle, const char *prompt, const bonsai_gen_params *params, bonsai_batch_cb on_batch, void *user);`
- **Purpose:** Run synchronous generation on the calling thread.
- **Parameters:**
  - `handle`: Valid session handle.
  - `prompt`: NUL-terminated UTF-8 prompt.
  - `params`: Sampling configuration. Must not be `nullptr`.
  - `on_batch`: Batch callback. Must not be `nullptr`.
  - `user`: Opaque user pointer forwarded to the callback.
- **Return:** Number of generated tokens on success; `-1` on error.
- **Behavior:**
  - Tokenizes the full prompt and performs prefix reuse against the current KV cache.
  - Prefills remaining prompt tokens in chunks.
  - Decodes tokens until end-of-generation, maximum tokens, or cancellation.
  - Emits complete UTF-8 batches through `on_batch`.
  - Honors stop tags; partial tag text may already have been emitted.

#### `bonsai_cancel`
- **Signature:** `void bonsai_cancel(int64_t handle);`
- **Purpose:** Signal an ongoing generation to abort promptly.
- **Parameters:** `handle` returned by `bonsai_load`. Safe to call from any thread.

### Error Inspection

#### `bonsai_last_error`
- **Signature:** `const char *bonsai_last_error(void);`
- **Purpose:** Retrieve the last error message for the calling thread.
- **Return:** Never `NULL`. Message is valid until the next error-setting call on the same thread.

**Section sources**
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)
- [bonsai_bridge.cpp:133-208](file://native/bridge/bonsai_bridge.cpp#L133-L208)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

## Memory Ownership Model
The ABI follows explicit ownership rules to avoid leaks and dangling pointers across the language boundary.

| Resource | Allocated By | Freed By | Lifetime Rule |
|---|---|---|---|
| Session handle (`int64_t`) | `bonsai_load` | `bonsai_unload` | Created on load; destroyed on unload. |
| Template output string | `bonsai_apply_template` | `bonsai_free_string` | Returned value must be freed exactly once. |
| Prompt, roles, contents, stop tags | Kotlin/JNI or cinterop layer | Kotlin/JNI or cinterop layer | Native side reads but does not own these buffers. |
| Batch payload | Native decoder | Callback consumer | Bytes are valid only during the callback invocation. |
| Sampler chain | `bonsai_generate` | Internal implementation | Freed before returning from `bonsai_generate`. |
| Thread-local error message | Bridge implementation | Bridge implementation | Valid until the next error is recorded on the same thread. |

Key constraints:
- Do not pass temporary C++ objects as `bonsai_gen_params`; pass a stable buffer whose lifetime covers the `bonsai_generate` call.
- Do not modify `prompt`, `roles`, `contents`, or `stop_tags` while `bonsai_generate` is running.
- Always pair `bonsai_apply_template` with `bonsai_free_string`.
- Always pair `bonsai_load` with `bonsai_unload`.

**Section sources**
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

## Thread Safety and Concurrency Contract
- `bonsai_generate` runs synchronously on the calling thread and holds a mutex around session state. Concurrent decode calls on the same handle are serialized by the bridge.
- `bonsai_cancel` flips an atomic flag and is safe to call from any thread.
- `bonsai_last_error` accesses thread-local storage and is safe across threads.
- `bonsai_apply_template` locks the session mutex while rendering the template.
- The higher-level engine enforces a single inference dispatcher so that only one `generate` call executes per session at a time.

```mermaid
sequenceDiagram
participant Engine as "LlamaLlmEngine"
participant Bridge as "LlamaNative"
participant Native as "bonsai_*"
participant Ctx as "Session"
Engine->>Bridge : applyTemplate(handle, roles, contents, addGenPrompt)
Bridge->>Native : bonsai_apply_template(...)
Native->>Ctx : lock + render template
Native-->>Bridge : malloc'ed string
Bridge-->>Engine : String
Engine->>Bridge : generate(handle, prompt, params, onBatch)
Bridge->>Native : bonsai_generate(...)
Native->>Ctx : lock + tokenize + prefill
loop Decode loop
Native->>Ctx : sample + decode
Ctx-->>Native : token
Native->>Bridge : on_batch(utf8, len)
Bridge-->>Engine : UTF-8 chunk
end
Native-->>Bridge : generated token count
Bridge-->>Engine : Int
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

**Section sources**
- [bonsai_bridge.cpp:186-188](file://native/bridge/bonsai_bridge.cpp#L186-L188)
- [bonsai_bridge.cpp:218-219](file://native/bridge/bonsai_bridge.cpp#L218-L219)
- [bonsai_bridge.cpp:200-204](file://native/bridge/bonsai_bridge.cpp#L200-L204)
- [LlamaLlmEngine.kt:26-35](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L35)

## Platform Integration Points

### Android JNI Layer
- The JNI module registers methods eagerly in `JNI_OnLoad` against `com.bonsai.chat.bridge.LlamaNative`.
- Strings are converted to UTF-8 using `GetStringUTFChars` and released immediately after use.
- The batch callback obtains a `JNIEnv` for the current thread, pushes a local frame, copies bytes into a `jbyteArray`, invokes `GenerateCallback.onBatch`, and detaches the thread if it attached itself.
- Parameter arrays are copied into temporary C++ buffers whose lifetimes cover the native call.

### iOS cinterop Layer
- The Kotlin/Native cinterop declaration imports `bonsai_bridge.h`.
- Static libraries are linked separately; the klib only requires the header.
- Parameters are marshaled into `bonsai_gen_params` inside `memScoped`.
- The Kotlin lambda is boxed into a heap-allocated holder and passed as the opaque `user` pointer.
- The native heap box is freed in a `finally` block after the synchronous call returns.

```mermaid
flowchart TD
Start(["Call site"]) --> Android{"Platform?"}
Android --> |Android| JNI["llama_jni.cpp"]
Android --> |iOS| CIOS["kotlinx.cinterop"]
JNI --> Bridge["bonsai_* functions"]
CIOS --> Bridge
Bridge --> Impl["bonsai_bridge.cpp"]
Impl --> End(["Result or error"])
```

**Diagram sources**
- [llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [LlamaNative.ios.kt:34-110](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L110)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Architecture Overview
The architecture separates three concerns:
- Kotlin API surface and platform abstraction.
- Platform-specific binding layer.
- Stable C ABI over llama.cpp.

```mermaid
graph TB
subgraph "Kotlin Layer"
Common["LlamaNative.kt"]
Engine["LlamaLlmEngine.kt"]
end
subgraph "Android Binding"
Android["LlamaNative.android.kt"]
JNI["llama_jni.cpp"]
end
subgraph "iOS Binding"
IOS["LlamaNative.ios.kt"]
Def["bonsai.def"]
end
subgraph "Stable C ABI"
Header["bonsai_bridge.h"]
Impl["bonsai_bridge.cpp"]
end
Engine --> Common
Common --> Android
Common --> IOS
Android --> JNI
IOS --> Def
JNI --> Header
Def --> Header
Header --> Impl
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

## Detailed Component Analysis

### Session and Context Management
The internal `Session` owns the llama model, context, vocabulary, cancel flag, mutex, and exact KV token prefix. Its destructor frees the context and model. The handle is a cast of the pointer, so callers must never reinterpret it themselves.

```mermaid
classDiagram
class Session {
+model
+ctx
+vocab
+cancel
+mu
+kv_tokens
+~Session()
}
class BonsaiBridge {
+bonsai_load(model_path, n_ctx, n_gpu_layers, flash_attn, kv_q8) int64_t
+bonsai_unload(handle) void
+bonsai_apply_template(handle, roles, contents, n, add_gen_prompt) char*
+bonsai_free_string(s) void
+bonsai_generate(handle, prompt, params, on_batch, user) int32_t
+bonsai_cancel(handle) void
+bonsai_last_error() const char*
}
BonsaiBridge --> Session : "creates and destroys"
```

**Diagram sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)

**Section sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)

### Generation Pipeline
Generation tokenizes the prompt, checks context limits, reuses the KV prefix when possible, prefills remaining tokens, constructs a sampler chain, decodes tokens, emits UTF-8 batches, and honors stop tags and cancellation.

```mermaid
flowchart TD
Entry(["bonsai_generate"]) --> Validate["Validate handle, params, callback"]
Validate --> Tokenize["Tokenize full prompt"]
Tokenize --> TokenOK{"Tokenization OK?"}
TokenOK --> |No| SetError["Set error and return -1"]
TokenOK --> |Yes| CheckCtx["Check prompt length vs context"]
CheckCtx --> CtxOK{"Within context?"}
CtxOK --> |No| SetError
CtxOK --> |Yes| PrefixReuse["Compare KV prefix and compute skip"]
PrefixReuse --> Prefill["Prefill remaining tokens"]
Prefill --> BuildSampler["Build sampler chain"]
BuildSampler --> Loop{"More tokens and not cancelled"}
Loop --> |Yes| Sample["Sample token"]
Sample --> Decode["Decode token"]
Decode --> Append["Append piece and check stop tags"]
Append --> Emit{"Emit batch?"}
Emit --> |Yes| Flush["Flush complete UTF-8"]
Emit --> |No| Loop
Flush --> Loop
Loop --> |No| FinalFlush["Final flush"]
FinalFlush --> Return(["Return generated count"])
SetError --> Return
```

**Diagram sources**
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

**Section sources**
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

### Kotlin Abstraction and Engine
`LlamaNative` defines the expected platform behavior. The Android actual uses JNI; the iOS actual uses cinterop. `LlamaLlmEngine` serializes access to the native context, applies the chat template, builds `NativeGenParams`, streams batches, and manages cancellation and unload.

```mermaid
sequenceDiagram
participant UI as "UI Coroutine"
participant Engine as "LlamaLlmEngine"
participant Native as "LlamaNative"
participant Platform as "JNI or cinterop"
participant C as "bonsai_*"
UI->>Engine : streamTurn(history, params)
Engine->>Native : applyTemplate(handle, roles, contents, true)
Native->>Platform : marshal arguments
Platform->>C : bonsai_apply_template(...)
C-->>Platform : malloc'ed string
Platform-->>Native : String
Native-->>Engine : String
Engine->>Native : generate(handle, prompt, params, onBatch)
Native->>Platform : marshal params and callback
Platform->>C : bonsai_generate(...)
C-->>Platform : on_batch(utf8, len)
Platform-->>Native : UTF-8 chunk
Native-->>Engine : GenEvent.Chunk
C-->>Platform : generated count
Platform-->>Native : Int
Native-->>Engine : Done or Error
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)

## Dependency Analysis
The stable boundary depends on llama.cpp’s public C API. The Kotlin layer depends on the platform abstraction, which depends on either JNI or cinterop.

```mermaid
graph LR
Kotlin["Kotlin API"] --> Abstraction["LlamaNative abstraction"]
Abstraction --> AndroidBinding["Android JNI binding"]
Abstraction --> IosBinding["iOS cinterop binding"]
AndroidBinding --> CAbi["bonsai_bridge.h"]
IosBinding --> CAbi
CAbi --> Impl["bonsai_bridge.cpp"]
Impl --> LlamaApi["llama.cpp C API"]
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

## Performance Considerations
- Batches are coalesced natively to roughly eight tokens or 25 milliseconds, whichever comes first.
- The engine conflates batches on the Kotlin side to reduce UI updates.
- Context allocation falls back to smaller context sizes automatically.
- Prefix reuse avoids re-evaluating unchanged prompt tokens.
- Keep `max_tokens` reasonable to bound generation time.
- Use `kvQ8` only when memory pressure justifies KV cache quantization.
- Avoid frequent reloads; reuse handles across turns when prompts extend previous ones.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and their resolution paths:

- **Model load returns zero:** Inspect `bonsai_last_error` after `bonsai_load`. Verify the path, available memory, and GPU layer settings. The implementation retries with reduced context windows.
- **Generation returns negative:** Inspect `bonsai_last_error`. Check that `prompt` fits within the context window and that `params` and `on_batch` are valid.
- **Partial stop tag text appears:** Stop detection occurs after appending decoded text; partial tag fragments may already be emitted. Trim accumulated text at the delimiter in the Kotlin layer.
- **Crash on callback:** Ensure the callback receives only the bytes valid for its duration. On Android, verify `JNIEnv` attachment and local frame usage. On iOS, ensure the boxed holder outlives the synchronous call.
- **String leak:** Every `bonsai_apply_template` result must be paired with `bonsai_free_string`.
- **Context leak:** Every `bonsai_load` result must be paired with `bonsai_unload`.
- **Concurrency crash:** Only one `generate` call should run per session. Use the provided engine dispatcher or serialize calls manually.
- **Threading issue on Android:** The JNI callback attaches and detaches threads safely; do not store `JNIEnv` across callbacks.
- **iOS memory issue:** The boxed holder is freed in a `finally` block; do not move that logic outside the synchronous call scope.

**Section sources**
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)

## Versioning and Backward Compatibility
- The header comment declares `bonsai_bridge.h` as the stability boundary.
- The PrismML fork maintains the same llama.cpp public C API, enabling a submodule swap plus rebuild without Kotlin changes.
- The upgrade gate requires:
  1. Stock-path smoke test passes.
  2. Fork build plus the same smoke test passes on both Android and iOS.
  3. Only then flip the catalog to PQ2_0 files.
- ABI compatibility relies on:
  - Stable struct layout for `bonsai_gen_params`.
  - Stable function signatures.
  - Stable ownership rules for strings and sessions.
  - Stable error protocol via `bonsai_last_error`.

When extending the ABI:
- Add new optional fields at the end of structs.
- Preserve existing field order and types.
- Keep callback signatures unchanged.
- Maintain backward-compatible default behavior.

**Section sources**
- [bonsai_bridge.h:1-12](file://native/bridge/bonsai_bridge.h#L1-L12)
- [bonsai_bridge.cpp:1-13](file://native/bridge/bonsai_bridge.cpp#L1-L13)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

## Conclusion
The `bonsai_bridge.h` ABI provides a minimal, stable contract for model loading, template rendering, synchronous streaming generation, cancellation, and error reporting. Ownership rules are explicit, threading is constrained to one inference call per session, and platform bindings isolate JNI and cinterop details. Following the documented patterns ensures predictable behavior across Android and iOS while preserving the ability to upgrade the underlying llama.cpp dependency without touching Kotlin code.

[No sources needed since this section summarizes without analyzing specific files]