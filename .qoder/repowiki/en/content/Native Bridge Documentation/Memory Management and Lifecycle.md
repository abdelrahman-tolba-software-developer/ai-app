# Memory Management and Lifecycle

<cite>
**Referenced Files in This Document**
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
- [PIN.md](file://native/PIN.md)
- [MainViewController.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt)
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
This document explains memory management across the native bridge boundary for the app’s LLM engine. It covers ownership of native resources (model contexts, buffers, temporary allocations), garbage collection coordination between Kotlin and C++, lifecycle management from creation to destruction, cleanup on errors and exceptions, memory pressure handling, model loading/unloading strategy, profiling techniques, and trade-offs between eager and lazy loading.

## Project Structure
The memory-critical path spans three layers:
- Kotlin API surface and orchestration: shared engine abstractions and platform-specific bridge wrappers.
- Native bridge: a narrow C ABI over llama.cpp that owns model and context lifetimes.
- Platform bindings: Android JNI and iOS cinterop glue that marshal data and callbacks across the boundary.

```mermaid
graph TB
subgraph "Kotlin"
A["LlmEngine / LlamaLlmEngine"]
B["LlamaNative (expect)"]
C["LlamaNative.android"]
D["LlamaNative.ios"]
end
subgraph "Native Bridge"
E["bonsai_bridge.h / .cpp"]
end
subgraph "Platform Bindings"
F["llama_jni.cpp (Android)"]
G["cinterop bonsai.def"]
end
subgraph "Third-party"
H["llama.cpp (vendored)"]
end
A --> B
B --> C
B --> D
C --> F
D --> G
F --> E
G --> E
E --> H
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:30-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L30-L119)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Core Components
- LlmEngine interface defines the contract for loading, streaming turns, cancellation, and unloading without exposing native types.
- LlamaLlmEngine orchestrates a single inference dispatcher, serializes access to the native context, and maps events to Flow emissions.
- LlamaNative is the expect object; Android uses JNI while iOS uses cinterop against the same C ABI.
- The C bridge owns Session objects containing model, context, vocabulary, KV prefix cache, and cancellation state.

Key responsibilities:
- Ownership: Session lifetime is owned by the handle returned from load and released via unload.
- Synchronization: A per-session mutex protects template rendering and generation; a single-threaded inference dispatcher prevents concurrent decode.
- Error propagation: Thread-local last error string flows back through JNI/cinterop into Kotlin events or exceptions.

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)

## Architecture Overview
The memory boundary is enforced by the narrow C ABI. Kotlin never holds raw pointers to native memory except as opaque handles. All allocation and deallocation of model and context resources happens in C++.

```mermaid
sequenceDiagram
participant App as "App Layer"
participant Engine as "LlamaLlmEngine"
participant Bridge as "LlamaNative (platform)"
participant JNI as "llama_jni.cpp"
participant CABI as "bonsai_* (C ABI)"
participant LLAMA as "llama.cpp"
App->>Engine : loadModel(path, config)
Engine->>Bridge : load(...)
Bridge->>JNI : nativeLoad(...)
JNI->>CABI : bonsai_load(...)
CABI->>LLAMA : llama_model_load_from_file + llama_init_from_model
LLAMA-->>CABI : model + ctx
CABI-->>JNI : handle
JNI-->>Bridge : handle
Bridge-->>Engine : handle
App->>Engine : streamTurn(history, params)
Engine->>Bridge : generate(handle, prompt, params, cb)
Bridge->>JNI : nativeGenerate(...)
JNI->>CABI : bonsai_generate(...)
CABI->>LLAMA : tokenize + prefill + decode loop
CABI-->>JNI : batch_cb(utf8 bytes)
JNI-->>Bridge : onBatch(bytes)
Bridge-->>Engine : GenEvent.Chunk
CABI-->>JNI : return generated count
JNI-->>Bridge : int
Bridge-->>Engine : Done/Error
App->>Engine : unload()
Engine->>Bridge : unload(handle)
Bridge->>JNI : nativeUnload(...)
JNI->>CABI : bonsai_unload(...)
CABI->>LLAMA : free ctx + model
```

**Diagram sources**
- [LlamaLlmEngine.kt:39-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L131)
- [LlamaNative.android.kt:23-80](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L80)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

## Detailed Component Analysis

### Ownership Model for Native Resources
- Session ownership: The C++ Session struct owns llama_model, llama_context, vocab pointer, and an atomic cancel flag plus a mutex. Its destructor frees the context and model.
- Handle semantics: Load returns a handle (>0) or 0 on failure. Unload deletes the Session.
- Temporary strings: apply_template allocates a malloc’ed string; callers must free it via the provided free function.
- Callbacks: On Android, JNI creates byte arrays and local refs scoped around each callback invocation. On iOS, a heap box carries the Kotlin lambda across the boundary and is freed after the synchronous call returns.

```mermaid
classDiagram
class Session {
-llama_model* model
-llama_context* ctx
-const llama_vocab* vocab
-atomic<bool> cancel
-mutex mu
-vector<llama_token> kv_tokens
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
class LlamaNative_Kotlin {
+load(...) Long
+applyTemplate(...) String
+generate(...) Int
+cancel(handle) void
+unload(handle) void
+lastError() String
}
class LlamaLlmEngine {
-Long handle
+loadModel(...)
+streamTurn(...) Flow
+cancel()
+unload()
}
LlamaLlmEngine --> LlamaNative_Kotlin : "uses"
LlamaNative_Kotlin --> BonsaiBridge : "calls"
BonsaiBridge --> Session : "creates/frees"
```

**Diagram sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)

**Section sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [llama_jni.cpp:22-49](file://native/jni/llama_jni.cpp#L22-L49)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)

### Garbage Collection Coordination
- Kotlin side: No direct GC interaction with native memory. Handles are primitive longs; the engine tracks them and calls unload explicitly.
- Native side: Session destructors release llama_context and llama_model. Strings allocated by the bridge are freed via the explicit free function.
- Android JNI: Local references are pushed/popped around each callback; threads are attached/detached as needed.
- iOS cinterop: memScoped scopes manage stack-allocated structs; nativeHeap boxes are freed in a finally block after the synchronous call completes.

```mermaid
flowchart TD
Start(["Call into native"]) --> Alloc["Allocate native temporaries<br/>JNI local refs / cinterop structs"]
Alloc --> Call["Invoke C ABI function"]
Call --> Result{"Success?"}
Result --> |Yes| Use["Use result (handle/string/callback)"]
Result --> |No| Err["Set thread-local error"]
Use --> Free["Free managed temporaries<br/>free string / pop local frame / free heap box"]
Err --> Free
Free --> End(["Return to caller"])
```

**Diagram sources**
- [llama_jni.cpp:22-49](file://native/jni/llama_jni.cpp#L22-L49)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)

**Section sources**
- [llama_jni.cpp:22-49](file://native/jni/llama_jni.cpp#L22-L49)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)

### Lifecycle Management and Cleanup on Errors
- Creation: load builds a Session, attempts llama_init_from_model with a context-size ladder (n_ctx, n_ctx/2, n_ctx/4). If all fail, the Session is deleted and an error is set.
- Generation: validate arguments, tokenize, check context window, perform prefix reuse, prefill, then sample loop. Errors set thread-local messages and return negative counts.
- Cancellation: atomic flag checked at prefill and decode steps; UI can cancel from any thread.
- Destruction: unload cancels and deletes the Session; destructor frees context and model.

```mermaid
flowchart TD
Enter(["bonsai_load"]) --> InitModel["llama_model_load_from_file"]
InitModel --> ModelOK{"Model loaded?"}
ModelOK --> |No| Fail["set_error + return 0"]
ModelOK --> |Yes| TryCtx["Try n_ctx ladder"]
TryCtx --> CtxOK{"Context created?"}
CtxOK --> |Yes| ReturnH["return handle"]
CtxOK --> |No| NextTry["Reduce n_ctx"]
NextTry --> TryCtx
TryCtx --> Exhausted["delete Session + set_error + return 0"]
```

**Diagram sources**
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

**Section sources**
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:120-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L131)

### Memory Pressure Handling
- iOS: The entry point exposes a Swift-visible helper that forwards to a shared memory-pressure handler. This allows the app to react to system warnings.
- Strategy: On pressure, prefer unloading models and reducing active workloads. The engine exposes unload for this purpose.

```mermaid
sequenceDiagram
participant OS as "iOS OS"
participant VC as "MainViewController"
participant Shared as "Shared fireMemoryPressure()"
participant Engine as "LlamaLlmEngine"
OS->>VC : didReceiveMemoryWarning / notification
VC->>Shared : fireMemoryPressure()
Shared->>Engine : unload() if model loaded
Engine->>Engine : cancel + free handle
```

**Diagram sources**
- [MainViewController.kt:16-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L16-L24)
- [LlamaLlmEngine.kt:120-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L131)

**Section sources**
- [MainViewController.kt:16-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L16-L24)
- [LlamaLlmEngine.kt:120-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L131)

### Model Loading/Unloading Strategy and Footprint Impact
- Context ladder: On allocation failure, the bridge reduces n_ctx geometrically to fit available memory, preventing hard failures on constrained devices.
- Quantized KV cache: The engine defaults to quantized KV cache to halve KV memory usage where supported.
- GPU offload: Configurable gpuLayers; iOS Metal offloads everything, Android stock build stays CPU for now.
- Prefix reuse: Exact KV prefix reuse avoids re-decoding common prefixes, reducing compute and transient memory churn.

```mermaid
flowchart TD
Start(["loadModel"]) --> CheckHandle{"Existing handle?"}
CheckHandle --> |Yes| UnloadOld["unload(old)"]
CheckHandle --> |No| NewLoad["new load(...)"]
UnloadOld --> NewLoad
NewLoad --> Ladder["Try n_ctx ladder"]
Ladder --> Success{"Context OK?"}
Success --> |Yes| Keep["Keep handle"]
Success --> |No| Reduce["Reduce n_ctx"]
Reduce --> Ladder
```

**Diagram sources**
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

**Section sources**
- [LlmEngine.kt:12-19](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L12-L19)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

### Profiling Techniques for Leaks, Bottlenecks, and Optimization
- Track handle lifecycle: Log load/unload pairs to detect leaks. Ensure every successful load has a corresponding unload on normal and error paths.
- Monitor context size ladder: Frequent fallbacks indicate insufficient RAM; consider lowering contextTokens or enabling quantized KV cache.
- Measure generation throughput: Time prefill vs decode phases; tune batch sizes and stop tags to reduce unnecessary decoding.
- Inspect callback frequency: Batch coalescing (~8 tokens or ~25 ms) should be sufficient; excessive callbacks may indicate UI pressure.
- Use platform profilers: Android Studio profiler for Kotlin/JNI overhead; Instruments on iOS for native allocations and memory warnings.

[No sources needed since this section provides general guidance]

### Trade-offs Between Eager and Lazy Loading
- Eager loading: Faster first turn latency but higher peak memory; suitable for always-on assistants on capable devices.
- Lazy loading: Lower baseline footprint; load on demand and unload when idle; better for constrained devices and background scenarios.
- Hybrid approach: Pre-warm on high-memory devices; defer on low-memory devices; unload on memory pressure.

[No sources needed since this section provides general guidance]

## Dependency Analysis
The Kotlin layer depends on the platform-specific LlamaNative actuals, which in turn depend on either JNI or cinterop. Both converge on the stable C ABI defined in the header.

```mermaid
graph LR
LLM["LlmEngine / LlamaLlmEngine"] --> LNK["LlamaNative (expect)"]
LNK --> AND["LlamaNative.android (JNI)"]
LNK --> IOS["LlamaNative.ios (cinterop)"]
AND --> JNI["llama_jni.cpp"]
IOS --> DEF["bonsai.def"]
JNI --> ABI["bonsai_bridge.*"]
DEF --> ABI
ABI --> CORE["llama.cpp (vendored)"]
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:30-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L30-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:30-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L30-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Performance Considerations
- Single inference dispatcher: Prevents concurrent decode and ensures deterministic memory behavior.
- Context ladder: Graceful degradation under memory pressure.
- Quantized KV cache: Reduces memory footprint at minor precision cost.
- Batch coalescing: Minimizes cross-boundary overhead and UI churn.
- Prompt prefix reuse: Avoids redundant prefill work and stabilizes memory growth.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and remedies:
- Load fails immediately: Check model path validity and available RAM; inspect last error message propagated through the bridge.
- Context ladder exhausts: Reduce contextTokens or enable quantized KV cache; ensure no other large allocations are active.
- Generation errors: Validate prompt length against context window; verify sampling parameters; check stop tags.
- Memory leaks: Ensure unload is called on all exit paths, including exceptions; verify handle becomes zero after unload.
- iOS memory warnings: Wire memory pressure to unload models proactively.

**Section sources**
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)
- [LlamaLlmEngine.kt:120-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L131)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [MainViewController.kt:16-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L16-L24)

## Conclusion
The app enforces a strict ownership model at the native bridge boundary: Kotlin holds only opaque handles, while C++ owns model and context lifetimes. A single-threaded inference dispatcher, context-size ladder, quantized KV cache, and explicit unload paths provide robust memory management on mobile devices. The stable C ABI isolates platform differences and enables future upgrades without Kotlin changes. For constrained devices, prefer lazy loading and proactive unloading on memory pressure; for capable devices, eager loading improves responsiveness.

[No sources needed since this section summarizes without analyzing specific files]