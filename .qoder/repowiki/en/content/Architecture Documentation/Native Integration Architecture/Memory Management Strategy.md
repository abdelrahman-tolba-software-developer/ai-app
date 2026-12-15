# Memory Management Strategy

<cite>
**Referenced Files in This Document**
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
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
This document describes the memory management strategy across the native boundary in the Bonsai chat application. It focuses on:
- The session handle pattern where `bonsai_load` returns an opaque `int64_t` handle that must be managed by the caller.
- The model loading lifecycle, including GGUF file validation, context allocation with a ladder fallback, and GPU layer configuration.
- Memory pressure handling through platform-specific expect functions and how models are unloaded when resources are constrained.
- The string ownership model where `bonsai_apply_template` returns `malloc`'d strings that must be freed via `bonsai_free_string`.
- Thread-local error storage and proper cleanup procedures to prevent leaks.
- Safe resource acquisition and release patterns, error recovery strategies, and debugging techniques for memory-related issues.

The C ABI defined in `bonsai_bridge.h` is the stability boundary between Kotlin and native code. The implementation in `bonsai_bridge.cpp` owns all native resources behind the handle and exposes a minimal, stable surface. Platform bridges in `LlamaNative.*.kt` call into this ABI.

## Project Structure
The relevant files for memory management are:
- Native C ABI header and implementation under `native/bridge`.
- Kotlin common interface and platform-specific implementations under `shared/src/*/kotlin/com/bonsai/chat/bridge`.

```mermaid
graph TB
subgraph "Kotlin Common"
KCommon["LlamaNative.kt<br/>expect API"]
end
subgraph "Android"
KAndroid["LlamaNative.android.kt<br/>JNI wrapper"]
end
subgraph "iOS"
KIos["LlamaNative.ios.kt<br/>cinterop wrapper"]
end
subgraph "Native C ABI"
H["bonsai_bridge.h<br/>C ABI"]
CPP["bonsai_bridge.cpp<br/>Session, ladder, KV reuse"]
end
KCommon --> KAndroid
KCommon --> KIos
KAndroid --> H
KIos --> H
H --> CPP
```

**Diagram sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:23-80](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L80)
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)

## Core Components
- Session handle pattern:
  - `bonsai_load` returns a positive `int64_t` handle or `0` on failure.
  - Callers own the lifetime of the handle; `bonsai_unload(handle)` releases it.
- Model loading lifecycle:
  - GGUF file is loaded via llama.cpp. On failure, a thread-local error is set and `0` is returned.
  - Context allocation uses a ladder: `n_ctx`, then `n_ctx/2`, then `n_ctx/4`, down to at least `2048`.
  - GPU layers, flash attention, and KV quantization flags are applied before context creation.
- String ownership:
  - `bonsai_apply_template` returns a `malloc`'d UTF-8 string owned by the caller; free it with `bonsai_free_string`.
- Error reporting:
  - `bonsai_last_error` returns a thread-local message; never NULL.
- Generation and cancellation:
  - `bonsai_generate` runs synchronously on the calling thread and supports prompt prefix reuse.
  - `bonsai_cancel` sets an atomic flag checked during prefill and decode loops.

**Section sources**
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [bonsai_bridge.cpp:200-208](file://native/bridge/bonsai_bridge.cpp#L200-L208)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

## Architecture Overview
The memory contract flows from Kotlin through platform bridges into the narrow C ABI. All native allocations are owned by the bridge and released explicitly.

```mermaid
sequenceDiagram
participant App as "App Code"
participant KCommon as "LlamaNative.kt"
participant KPlatform as "LlamaNative.android.kt / LlamaNative.ios.kt"
participant CABI as "bonsai_bridge.h"
impl as "bonsai_bridge.cpp"
App->>KCommon : load(path, nCtx, nGpuLayers, flashAttn, kvQ8)
KCommon->>KPlatform : forward to platform actual
KPlatform->>CABI : bonsai_load(...)
CABI->>impl : Load GGUF, build Session
impl-->>CABI : handle > 0 or 0
CABI-->>KPlatform : handle
KPlatform-->>KCommon : handle
KCommon-->>App : handle
App->>KCommon : applyTemplate(handle, roles, contents, addGenPrompt)
KCommon->>KPlatform : forward
KPlatform->>CABI : bonsai_apply_template(...)
CABI->>impl : Render template, malloc result
impl-->>CABI : char* (caller-owned)
CABI-->>KPlatform : char*
KPlatform->>KPlatform : free via bonsai_free_string
KPlatform-->>KCommon : String
KCommon-->>App : String
App->>KCommon : generate(handle, prompt, params, onBatch)
KCommon->>KPlatform : forward
KPlatform->>CABI : bonsai_generate(...)
CABI->>impl : Prefill + decode with KV reuse
impl-->>CABI : token count or -1
CABI-->>KPlatform : int
KPlatform-->>KCommon : int
KCommon-->>App : int
App->>KCommon : unload(handle)
KCommon->>KPlatform : forward
KPlatform->>CABI : bonsai_unload(handle)
CABI->>impl : delete Session
```

**Diagram sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:23-80](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L80)
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

## Detailed Component Analysis

### Session Handle Pattern and Ownership
- `bonsai_load` returns a positive `int64_t` handle representing a heap-allocated `Session`. A value of `0` indicates failure; inspect `bonsai_last_error()` for details.
- `bonsai_unload(handle)` deletes the `Session`, which frees the underlying `llama_context` and `llama_model`.
- The handle is an opaque pointer cast to `int64_t`; do not dereference it directly.

```mermaid
classDiagram
class Session {
+model : llama_model*
+ctx : llama_context*
+vocab : llama_vocab*
+cancel : atomic<bool>
+kv_tokens : vector<llama_token>
+~Session()
}
class BridgeAPI {
+bonsai_load(model_path, n_ctx, n_gpu_layers, flash_attn, kv_q8) int64_t
+bonsai_unload(handle) void
+bonsai_apply_template(handle, roles, contents, n, add_gen_prompt) char*
+bonsai_free_string(s) void
+bonsai_generate(handle, prompt, params, on_batch, user) int32_t
+bonsai_cancel(handle) void
+bonsai_last_error() const char*
}
BridgeAPI --> Session : "owns via handle"
```

**Diagram sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)

**Section sources**
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [bonsai_bridge.h:30-36](file://native/bridge/bonsai_bridge.h#L30-L36)

### Model Loading Lifecycle and Ladder Fallback
- GGUF validation:
  - `llama_model_load_from_file` validates the GGUF and loads weights. If it fails, a thread-local error is set and `0` is returned.
- Context allocation with ladder:
  - Attempts `n_ctx`, then `n_ctx/2`, then `n_ctx/4`, continuing while `try_ctx >= 2048`.
  - Each attempt configures `n_ctx`, batch sizes, flash attention type, and optional KV quantization (`type_k/type_v = Q8_0`).
  - On success, returns the handle; otherwise deletes the partially constructed `Session` and reports an error.
- GPU layer configuration:
  - `n_gpu_layers` is passed into model parameters.
  - Flash attention is enabled/disabled based on the boolean flag.
  - KV cache quantization can be forced to Q8_0 when requested.

```mermaid
flowchart TD
Start(["bonsai_load entry"]) --> LoadModel["Load GGUF with model params"]
LoadModel --> ModelOK{"Model loaded?"}
ModelOK --> |No| SetErr["Set thread-local error"] --> ReturnZero["Return 0"]
ModelOK --> |Yes| InitParams["Init context params<br/>n_ctx, n_batch, n_ubatch,<br/>flash_attn_type, kv_q8"]
InitParams --> Ladder["For try_ctx = n_ctx, n_ctx/2, n_ctx/4 ... until 2048"]
Ladder --> TryAlloc["llama_init_from_model(try_ctx)"]
TryAlloc --> AllocOK{"Context created?"}
AllocOK --> |Yes| ReturnHandle["Return handle"]
AllocOK --> |No| NextTry["Decrease try_ctx"]
NextTry --> Ladder
Ladder --> Exhausted["Exhausted ladder"] --> DeleteSess["Delete Session"] --> SetErr2["Set error"] --> ReturnZero
```

**Diagram sources**
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

**Section sources**
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

### String Ownership Model
- `bonsai_apply_template` renders a chat template and returns a `malloc`'d UTF-8 string.
- The caller must call `bonsai_free_string` exactly once per non-null result.
- iOS cinterop frees the string immediately after copying to Kotlin; Android JNI returns a Kotlin String backed by its own memory.

```mermaid
sequenceDiagram
participant Caller as "Caller"
participant Bridge as "bonsai_apply_template"
participant Impl as "bonsai_bridge.cpp"
Caller->>Bridge : apply_template(handle, roles, contents, n, add_gen_prompt)
Bridge->>Impl : render template
Impl-->>Bridge : malloc'd char* or NULL
Bridge-->>Caller : char*
Caller->>Bridge : free_string(char*)
Bridge->>Impl : free(char*)
```

**Diagram sources**
- [bonsai_bridge.h:37-43](file://native/bridge/bonsai_bridge.h#L37-L43)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [LlamaNative.ios.kt:39-54](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L39-L54)

**Section sources**
- [bonsai_bridge.h:37-43](file://native/bridge/bonsai_bridge.h#L37-L43)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [LlamaNative.ios.kt:39-54](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L39-L54)

### Thread-Local Error Storage
- Errors are stored in a `thread_local std::string` inside the bridge.
- `bonsai_last_error` returns a C string view over this buffer; it is never NULL.
- Every failure path calls `set_error(...)` before returning an error indicator.

```mermaid
flowchart TD
Entry(["Any bridge function"]) --> Op["Perform operation"]
Op --> Success{"Success?"}
Success --> |Yes| ReturnOk["Return ok value"]
Success --> |No| SetTL["set_error(message)"] --> ReturnErr["Return error indicator"]
ReturnOk --> End(["Exit"])
ReturnErr --> End
```

**Diagram sources**
- [bonsai_bridge.cpp:31-35](file://native/bridge/bonsai_bridge.cpp#L31-L35)
- [bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)

**Section sources**
- [bonsai_bridge.cpp:31-35](file://native/bridge/bonsai_bridge.cpp#L31-L35)
- [bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)

### Generation, Prompt Reuse, and Cancellation
- Tokenization:
  - Two-pass tokenization: sizing pass followed by fill pass.
  - If tokens exceed context size, an error is set and `-1` is returned.
- Prefix reuse:
  - Maintains `kv_tokens` in decode order. If the new prompt starts with the current KV prefix, only the suffix is decoded.
  - Otherwise, the sequence memory is cleared and `kv_tokens` is reset.
- Decoding loop:
  - Checks cancellation atomically before prefill chunks and each sample.
  - Emits batches of complete UTF-8 bytes every ~8 tokens or ~25 ms.
  - Stops on EOG token or stop tags.
- Sampler chain:
  - Penalties, top-k/top-p/min-p/temp, or greedy depending on temperature.

```mermaid
flowchart TD
GenStart(["bonsai_generate"]) --> Validate["Validate args"]
Validate --> Tokenize["Two-pass tokenize"]
Tokenize --> TokOK{"Tokens OK?"}
TokOK --> |No| ErrTok["Set error, return -1"]
TokOK --> |Yes| CheckLen{"n_tokens < ctx_size?"}
CheckLen --> |No| ErrLen["Set error, return -1"]
CheckLen --> |Yes| Reuse["Compare kv_tokens<br/>skip if prefix matches"]
Reuse --> Prefill["Prefill remaining tokens in chunks"]
Prefill --> Loop{"More tokens?"}
Loop --> |Yes| Sample["Sample next token"]
Sample --> Decode["llama_decode"]
Decode --> Append["Append piece, update response"]
Append --> StopCheck{"Stop tag or EOG?"}
StopCheck --> |Yes| Flush["Flush pending"] --> GenEnd(["Return generated"])
StopCheck --> |No| Batch["Emit batch if threshold met"] --> Loop
Loop --> |No| Flush --> GenEnd
Prefill --> CancelCheck{"Cancel?"}
CancelCheck --> |Yes| FlushCancel["Flush and return -1"]
Decode --> CancelCheck
```

**Diagram sources**
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

**Section sources**
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

### Platform-Specific Expect Functions and Resource Cleanup
- Kotlin `expect object LlamaNative` defines the cross-platform API.
- Android actual:
  - Loads `libbonsai.so` lazily and guards calls with availability checks.
  - Delegates to JNI methods declared with matching signatures.
- iOS actual:
  - Uses cinterop bindings to call `bonsai_*` functions.
  - Manages temporary native buffers within `memScoped` and frees the callback box in a `finally` block.
  - Frees strings returned by `bonsai_apply_template` immediately.

```mermaid
classDiagram
class LlamaNative_common {
<<expect>>
+load(path, nCtx, nGpuLayers, flashAttn, kvQ8) Long
+applyTemplate(handle, roles, contents, addGenPrompt) String
+generate(handle, prompt, params, onBatch) Int
+cancel(handle) void
+unload(handle) void
+lastError() String
}
class LlamaNative_android {
+load(...)
+applyTemplate(...)
+generate(...)
+cancel(...)
+unload(...)
+lastError()
-nativeLoad(...)
-nativeApplyTemplate(...)
-nativeGenerate(...)
-nativeCancel(...)
-nativeUnload(...)
-nativeLastError()
}
class LlamaNative_ios {
+load(...)
+applyTemplate(...)
+generate(...)
+cancel(...)
+unload(...)
+lastError()
}
LlamaNative_common <|-- LlamaNative_android
LlamaNative_common <|-- LlamaNative_ios
```

**Diagram sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:23-80](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L80)
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)

**Section sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)

## Dependency Analysis
- Kotlin depends on the platform-specific `LlamaNative` actuals.
- Android actual depends on JNI symbols exported by `native/jni/llama_jni.cpp` (not analyzed here).
- iOS actual depends on cinterop bindings generated from `bonsai_bridge.h`.
- Both platforms depend on the same C ABI defined in `bonsai_bridge.h` and implemented in `bonsai_bridge.cpp`.

```mermaid
graph LR
KCommon["LlamaNative.kt"] --> KAndroid["LlamaNative.android.kt"]
KCommon --> KIos["LlamaNative.ios.kt"]
KAndroid --> CABI["bonsai_bridge.h"]
KIos --> CABI
CABI --> Impl["bonsai_bridge.cpp"]
```

**Diagram sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:23-80](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L80)
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:23-80](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L80)
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

## Performance Considerations
- Context ladder reduces OOM risk by progressively lowering `n_ctx` until allocation succeeds.
- KV prefix reuse avoids re-decoding unchanged prefixes, saving compute and memory churn.
- Batching output to callbacks every ~8 tokens or ~25 ms balances latency and throughput.
- Optional KV quantization (`kv_q8`) reduces KV cache memory at the cost of precision.
- Flash attention can improve performance on supported backends.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Always check for `0` handles after `load` and read `lastError()` for diagnostics.
- Ensure every `apply_template` result is freed with `free_string` exactly once.
- On generation errors, inspect `lastError()`; common causes include invalid prompts exceeding context or tokenization failures.
- Use `cancel` to abort long-running generations; the bridge checks the cancel flag during prefill and decode.
- On Android, ensure `libbonsai.so` is available for the target ABI; otherwise, calls throw an `IllegalStateException`.
- On iOS, verify that `memScoped` blocks enclose all cinterop calls and that the callback holder is freed in `finally`.

**Section sources**
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [LlamaNative.android.kt:17-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L17-L21)
- [LlamaNative.ios.kt:82-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L82-L99)

## Conclusion
The Bonsai chat application enforces a strict memory contract across the native boundary:
- Handles returned by `bonsai_load` must be released with `bonsai_unload`.
- Strings returned by `bonsai_apply_template` must be freed with `bonsai_free_string`.
- Context allocation gracefully degrades via a context-size ladder to survive memory pressure.
- Thread-local error storage provides consistent diagnostics without leaking state.
- Platform bridges encapsulate platform-specific concerns while preserving the same C ABI contract.

Adhering to these rules prevents leaks, ensures predictable behavior under memory constraints, and keeps the native dependency swappable without changing Kotlin code.

[No sources needed since this section summarizes without analyzing specific files]