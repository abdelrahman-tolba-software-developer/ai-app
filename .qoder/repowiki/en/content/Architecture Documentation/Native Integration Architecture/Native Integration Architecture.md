# Native Integration Architecture

<cite>
**Referenced Files in This Document**
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
- [PIN.md](file://native/PIN.md)
- [bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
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
This document explains the native integration architecture that connects Kotlin to llama.cpp through a stable C ABI boundary. The narrow interface defined by bonsai_bridge.h separates platform code from the native implementation, enabling upgrades between stock llama.cpp and the PrismML fork without changing Kotlin. It also documents the thread-safe wrapper pattern in LlamaLlmEngine, memory management across the boundary, error propagation, the two-stage upgrade gate, platform-specific GPU configuration via expect functions, quantization selection based on device capabilities, and concrete invocation patterns with error handling strategies.

## Project Structure
The native integration spans three layers:
- Kotlin layer (commonMain): defines the engine contract and platform-abstracted bridge API.
- Platform bridge (androidMain/iosMain): implements the expect object LlamaNative using JNI on Android and cinterop on iOS.
- Native layer (native/bridge, native/jni): implements the stable C ABI over llama.cpp and platform glue.

```mermaid
graph TB
subgraph "Kotlin Common"
K_Llm["LlmEngine<br/>interface"]
K_Engine["LlamaLlmEngine<br/>thread-safe wrapper"]
K_Bridge["LlamaNative<br/>expect object"]
end
subgraph "Android Bridge"
A_Native["LlamaNative.android.kt<br/>JNI shell"]
A_JNI["llama_jni.cpp<br/>JNI -> bonsai_*"]
end
subgraph "iOS Bridge"
I_Native["LlamaNative.ios.kt<br/>cinterop shell"]
I_Def["bonsai.def<br/>cinterop header binding"]
end
subgraph "Native Core"
N_BridgeH["bonsai_bridge.h<br/>stable C ABI"]
N_BridgeCpp["bonsai_bridge.cpp<br/>session, KV reuse, sampling"]
end
K_Llm --> K_Engine
K_Engine --> K_Bridge
K_Bridge --> A_Native
K_Bridge --> I_Native
A_Native --> A_JNI
I_Native --> I_Def
A_JNI --> N_BridgeH
I_Native --> N_BridgeH
N_BridgeH --> N_BridgeCpp
```

**Diagram sources**
- [LlmEngine.kt:33-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L46)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L82)
- [LlamaNative.ios.kt:30-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L30-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Core Components
- Stable C ABI boundary: bonsai_bridge.h declares a minimal, version-stable surface for loading models, applying chat templates, generating text, canceling, freeing strings, and retrieving last errors. Both Android JNI and iOS cinterop call these functions, so swapping the underlying llama.cpp build does not require Kotlin changes.
- Thread-safe wrapper: LlamaLlmEngine serializes all inference calls onto a single dispatcher, manages model lifecycle (load/unload), and exposes a Flow-based streaming API.
- Platform bridges: LlamaNative is an expect object; Android uses JNI, iOS uses cinterop. Both translate Kotlin types into the C ABI and back.
- Platform specifics: expect functions provide device facts (RAM, storage, network, battery) used to tune GPU offloading and quantization choices.

Key responsibilities:
- bonsai_bridge.h/cpp: session management, context ladder fallback, exact KV prefix reuse, sampler chain, UTF-8 batching, cancellation, and thread-local error messages.
- llama_jni.cpp: JNI registration, UTF-8 batch callback bridging to Kotlin, parameter marshalling, and error translation.
- LlamaNative.*: thin wrappers around the C ABI; Android loads libbonsai and maps external methods; iOS binds via cinterop and heap-boxes callbacks.
- LlamaLlmEngine: limitedParallelism(1) ensures one active decode at a time; load/unload guarded by a mutex; streamTurn composes template rendering, generation, and event emission.

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)

## Architecture Overview
The system enforces a strict separation between Kotlin and native code through a narrow C ABI. All inference is serialized by the Kotlin engine, which owns the native handle and coordinates lifecycle. Platform bridges translate data and callbacks across the boundary.

```mermaid
sequenceDiagram
participant App as "App Layer"
participant Engine as "LlamaLlmEngine"
participant Bridge as "LlamaNative (expect)"
participant JNI as "llama_jni.cpp"
participant CABI as "bonsai_* (C ABI)"
participant Native as "bonsai_bridge.cpp"
App->>Engine : streamTurn(history, params)
Engine->>Bridge : applyTemplate(handle, roles, contents, addGenPrompt)
Bridge->>JNI : nativeApplyTemplate(...)
JNI->>CABI : bonsai_apply_template(...)
CABI-->>JNI : malloc'ed string
JNI-->>Bridge : String
Bridge-->>Engine : prompt
Engine->>Bridge : generate(handle, prompt, params, onBatch)
Bridge->>JNI : nativeGenerate(...)
JNI->>CABI : bonsai_generate(..., batch_cb, user)
loop tokens
CABI-->>JNI : batch_cb(utf8, len)
JNI-->>Bridge : onBatch(bytes)
Bridge-->>Engine : chunk
end
CABI-->>JNI : generated count or -1
JNI-->>Bridge : Int
Bridge-->>Engine : Int
Engine-->>App : GenEvent.Chunk / Done / Error
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [bonsai_bridge.h:37-56](file://native/bridge/bonsai_bridge.h#L37-L56)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

## Detailed Component Analysis

### Stable C ABI Boundary: bonsai_bridge.h
The header defines the contract that isolates platform code from native implementation:
- Data structures: bonsai_gen_params carries sampling knobs and stop tags.
- Callbacks: bonsai_batch_cb emits complete UTF-8 batches.
- Functions: load/unload, apply_template, free_string, generate, cancel, last_error.

Because both stock llama.cpp and the PrismML fork expose the same public C API, switching builds requires only a rebuild — no Kotlin changes.

```mermaid
classDiagram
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
class BonsaiABI {
+bonsai_load(model_path, n_ctx, n_gpu_layers, flash_attn, kv_q8) int64_t
+bonsai_unload(handle) void
+bonsai_apply_template(handle, roles, contents, n, add_gen_prompt) char*
+bonsai_free_string(s) void
+bonsai_generate(handle, prompt, params, on_batch, user) int32_t
+bonsai_cancel(handle) void
+bonsai_last_error() const char*
}
BonsaiABI --> bonsai_gen_params : "uses"
BonsaiABI --> bonsai_batch_cb : "emits"
```

**Diagram sources**
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

### Thread-Safe Wrapper Pattern: LlamaLlmEngine
LlamaLlmEngine guarantees exactly one inference dispatcher and serializes access to the native context:
- limitedParallelism(1) ensures concurrent decodes never occur.
- loadMutex protects load/unload transitions.
- streamTurn composes template rendering, generation, and event emission, conflating chunks for UI frames.
- cancel flips the native abort flag safely from any thread.

```mermaid
flowchart TD
Start(["streamTurn start"]) --> CheckHandle{"handle != 0?"}
CheckHandle --> |No| SendError["Send GenEvent.Error('no model loaded')"]
CheckHandle --> |Yes| BuildPrompt["Build prompt via applyTemplate"]
BuildPrompt --> RunGen["Run generate on inferenceDispatcher"]
RunGen --> OnChunk["Emit GenEvent.Chunk per batch"]
OnChunk --> DoneCheck{"generation done or error?"}
DoneCheck --> |Done| EmitDone["Emit GenEvent.Done"]
DoneCheck --> |Error| EmitError["Emit GenEvent.Error(lastError)"]
EmitDone --> Close["Close flow"]
EmitError --> Close
SendError --> Close
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

**Section sources**
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)

### Memory Management Across the Native Boundary
- Model/session ownership: Session holds model, context, vocab, and token list. Destructor frees context and model.
- Context allocation ladder: if initial n_ctx fails, try n_ctx/2 and n_ctx/4 before failing.
- String ownership: apply_template returns malloc’ed string; caller must free via free_string.
- Callback buffers: JNI allocates byte arrays and releases local refs; iOS uses memScoped and nativeHeap for boxes.
- Resource cleanup: unload deletes Session; cancel sets atomic flag; engine cancels and unloads under lock.

```mermaid
flowchart TD
Load["bonsai_load"] --> TryCtx{"Context init success?"}
TryCtx --> |Yes| ReturnHandle["Return handle"]
TryCtx --> |No| ReduceCtx["Reduce n_ctx by half"]
ReduceCtx --> TryCtx
TryCtx --> |Exhausted| FailLoad["Set error, return 0"]
Apply["bonsai_apply_template"] --> Malloc["malloc output"]
Malloc --> CallerFree["Caller must call free_string"]
Generate["bonsai_generate"] --> Prefill["Prefill prompt tokens"]
Prefill --> Sample["Sample loop"]
Sample --> Batch["Emit UTF-8 batches"]
Batch --> StopCheck{"Stop tag or EOG?"}
StopCheck --> |Yes| Flush["Flush pending"]
StopCheck --> |No| Sample
Flush --> ReturnCount["Return generated count or -1"]
```

**Diagram sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

**Section sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)

### Error Propagation Strategy
- Thread-local last error: set_error updates g_last_error; bonsai_last_error returns it.
- JNI translation: nativeLastError wraps the C string into a Kotlin String.
- Engine mapping: negative return codes from generate are translated to GenEvent.Error with lastError content.

```mermaid
sequenceDiagram
participant Native as "bonsai_bridge.cpp"
participant JNI as "llama_jni.cpp"
participant Kotlin as "LlamaLlmEngine"
Native->>Native : set_error(msg)
JNI->>Kotlin : nativeLastError()
Kotlin->>JNI : lastError()
JNI-->>Kotlin : "error message"
Kotlin-->>Kotlin : GenEvent.Error(message)
```

**Diagram sources**
- [bonsai_bridge.cpp:31-35](file://native/bridge/bonsai_bridge.cpp#L31-L35)
- [bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)
- [llama_jni.cpp:147-149](file://native/jni/llama_jni.cpp#L147-L149)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)

**Section sources**
- [bonsai_bridge.cpp:31-35](file://native/bridge/bonsai_bridge.cpp#L31-L35)
- [bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)
- [llama_jni.cpp:147-149](file://native/jni/llama_jni.cpp#L147-L149)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)

### Two-Stage Upgrade Gate: Stock vs PrismML Fork
- Stage 1: Ensure stock-path smoke test passes.
- Stage 2: Build with the PrismML fork and run the same smoke test on both Android and iOS. Only then flip the catalog to PQ2_0 files.

This gate relies on the shared public C API exposed by bonsai_bridge.h, making the switch a submodule pointer swap plus rebuild.

```mermaid
flowchart TD
S1["Stage 1: Stock smoke test green"] --> S2["Stage 2: Fork build + smoke tests on Android & iOS"]
S2 --> Flip{"All tests pass?"}
Flip --> |Yes| Catalog["Flip catalog to PQ2_0 files"]
Flip --> |No| Rollback["Keep stock path pinned"]
```

**Diagram sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-5](file://native/bridge/bonsai_bridge.h#L1-L5)

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-5](file://native/bridge/bonsai_bridge.h#L1-L5)

### Platform-Specific GPU Configuration and Quantization Selection
- ModelConfig defaults: gpuLayers=0 on Android (CPU-only for stock build), flashAttention=true, quantizedKvCache=true (q8_0 saves ~half KV memory).
- Device facts via expect functions:
  - Android: deviceRamGb reads ActivityManager; storageInfo uses StatFs; isNetworkUnmetered checks connectivity.
  - iOS: deviceRamGb uses NSProcessInfo; storageInfo uses preferred usage capacity; isNetworkUnmetered uses NWPathMonitor.
- Quantization selection: q8_0 KV cache is safe on Metal and reduces memory; device RAM and storage inform whether higher offload or quantization is viable.

```mermaid
flowchart TD
Detect["Device detection"] --> Ram["deviceRamGb()"]
Detect --> Storage["storageInfo()"]
Detect --> Network["isNetworkUnmetered()"]
Ram --> DecideGPU{"Sufficient RAM?"}
DecideGPU --> |Yes| SetGPU["Set gpuLayers > 0"]
DecideGPU --> |No| KeepCPU["Keep gpuLayers = 0"]
Storage --> DecideKV{"Enough free space?"}
DecideKV --> |Yes| UseQ8["Enable kvQ8 (q8_0)"]
DecideKV --> |No| DisableQ8["Disable kvQ8"]
Network --> DownloadPolicy["Allow big downloads on unmetered"]
```

**Diagram sources**
- [LlmEngine.kt:12-19](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L12-L19)
- [Platform.android.kt:60-86](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L60-L86)
- [Platform.ios.kt:48-101](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L48-L101)

**Section sources**
- [LlmEngine.kt:12-19](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L12-L19)
- [Platform.android.kt:60-86](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L60-L86)
- [Platform.ios.kt:48-101](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L48-L101)

### Native Method Invocation Patterns and Error Handling
- Android JNI pattern:
  - LlamaNative.android.kt loads libbonsai, maps external methods, and converts ByteArray to UTF-8 strings for the Kotlin callback.
  - llama_jni.cpp registers natives eagerly, marshals parameters, and invokes bonsai_* functions.
- iOS cinterop pattern:
  - LlamaNative.ios.kt binds via cinterop, allocates structs and arrays in memScoped, and heap-boxes the Kotlin lambda for the C callback.
- Error handling:
  - Negative return from generate indicates failure; engine emits GenEvent.Error with lastError.
  - apply_template returns null on invalid handle; JNI returns empty string and sets error.

```mermaid
sequenceDiagram
participant Kotlin as "LlamaNative.android.kt"
participant JNI as "llama_jni.cpp"
participant CABI as "bonsai_*"
Kotlin->>JNI : nativeLoad(path, nCtx, nGpuLayers, flashAttn, kvQ8)
JNI->>CABI : bonsai_load(...)
CABI-->>JNI : handle or 0
JNI-->>Kotlin : Long handle
Kotlin->>JNI : nativeGenerate(handle, prompt, params, callback)
JNI->>CABI : bonsai_generate(..., batch_cb, user)
CABI-->>JNI : batch_cb(utf8, len)
JNI-->>Kotlin : onBatch(bytes)
CABI-->>JNI : generated or -1
JNI-->>Kotlin : Int
```

**Diagram sources**
- [LlamaNative.android.kt:23-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L53)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)

**Section sources**
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.ios.kt:30-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L30-L119)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Dependency Analysis
The dependency graph shows how Kotlin depends on platform bridges, which depend on native implementations. The stable C ABI decouples Kotlin from the underlying llama.cpp build.

```mermaid
graph LR
K_Common["LlmEngine.kt"] --> K_Engine["LlamaLlmEngine.kt"]
K_Engine --> K_Bridge["LlamaNative.kt"]
K_Bridge --> A_Actual["LlamaNative.android.kt"]
K_Bridge --> I_Actual["LlamaNative.ios.kt"]
A_Actual --> JNI["llama_jni.cpp"]
I_Actual --> Def["bonsai.def"]
JNI --> H["bonsai_bridge.h"]
I_Actual --> H
H --> Impl["bonsai_bridge.cpp"]
```

**Diagram sources**
- [LlmEngine.kt:33-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L46)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

## Performance Considerations
- Serialization: limitedParallelism(1) prevents concurrent decode, avoiding undefined behavior and race conditions.
- Batching: native layer emits UTF-8 batches (~8 tokens or 25 ms); Kotlin side conflows for smooth UI frames.
- KV reuse: exact prefix matching avoids re-evaluating common prompts, reducing latency.
- Sampler chain: reference sampling settings balance quality and speed; greedy mode when temperature is zero.
- Context ladder: fallback on allocation failure improves robustness on constrained devices.
- Quantization: q8_0 KV cache halves memory usage; choose based on device RAM and storage.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Model load failures: check lastError; verify model path and available memory; rely on context ladder to reduce n_ctx automatically.
- Prompt too long: ensure prompt length fits within context window; adjust contextTokens accordingly.
- No model loaded: streamTurn sends GenEvent.Error("no model loaded"); ensure loadModel succeeded before streaming.
- JNI availability: Android throws IllegalStateException if libbonsai is unavailable; confirm correct ABI build.
- Callback crashes: ensure UTF-8 boundaries; native layer flushes complete UTF-8 sequences; Kotlin should treat bytes as UTF-8.

**Section sources**
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.android.kt:17-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L17-L21)

## Conclusion
The native integration architecture centers on a stable C ABI boundary that decouples Kotlin from llama.cpp internals. LlamaLlmEngine provides a thread-safe wrapper that serializes inference, manages lifecycle, and streams results. Memory management and error propagation are explicit and consistent across platforms. The two-stage upgrade gate enables safe switching to the PrismML fork while preserving compatibility. Platform-specific GPU configuration and quantization selection leverage device facts to optimize performance and memory usage.

[No sources needed since this section summarizes without analyzing specific files]