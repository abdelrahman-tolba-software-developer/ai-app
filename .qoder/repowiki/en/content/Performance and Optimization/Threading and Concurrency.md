# Threading and Concurrency

<cite>
**Referenced Files in This Document**
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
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
This document explains the threading model and concurrency patterns used by Bonsai Chat to safely run native llama.cpp inference from Kotlin. It covers:
- The thread-safe wrapper around native inference that serializes concurrent access.
- Coroutine dispatchers for background work, UI updates, and native calls.
- Synchronization primitives (mutexes, atomic flags) protecting shared state across Kotlin and native boundaries.
- Thread pool configuration for parallel operations such as web search and model downloads.
- Cancellation and interruption handling for long-running inference.
- Common concurrency pitfalls and how they are avoided.

## Project Structure
The relevant code spans three layers:
- Kotlin engine layer: defines the LLM engine interface and a concrete implementation that owns threading and synchronization.
- Platform bridge layer: Kotlin `expect`/actual declarations plus Android JNI glue calling into a stable C ABI.
- Native layer: a narrow C ABI over llama.cpp with an Android JNI wrapper.

```mermaid
graph TB
subgraph "Kotlin Engine"
LLM["LlmEngine / LlamaLlmEngine"]
BRIDGE["LlamaNative (expect)"]
end
subgraph "Android Bridge"
ACTUAL["LlamaNative (actual)"]
JNI["llama_jni.cpp"]
end
subgraph "Native ABI"
ABI["bonsai_bridge.h"]
LLAMA["llama.cpp (vendored)"]
end
LLM --> BRIDGE
BRIDGE --> ACTUAL
ACTUAL --> JNI
JNI --> ABI
ABI --> LLAMA
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L134)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [LlamaLlmEngine.kt:26-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L134)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Core Components
- LlmEngine interface: declares load, streamTurn, cancel, unload; documents that cancel() must be safe from any thread.
- LlamaLlmEngine: implements the interface, owns a single-inference dispatcher, a load mutex, and a volatile handle.
- LlamaNative (expect/actual): thin Kotlin bridge to the native C ABI; Android actual wires JNI.
- JNI wrapper: registers natives, marshals parameters, and invokes the C ABI on the calling thread.
- bonsai_bridge.h: stable C contract between Kotlin and native; includes generate/cancel/error.

Key responsibilities:
- Serialize all llama context usage to one thread.
- Provide cooperative cancellation via native abort flag.
- Stream token batches back to the UI through a Flow.

**Section sources**
- [LlmEngine.kt:28-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L28-L61)
- [LlamaLlmEngine.kt:26-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L134)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Architecture Overview
The engine enforces a strict single-threaded execution boundary for llama contexts while exposing a coroutine-friendly API.

```mermaid
sequenceDiagram
participant UI as "UI / ViewModel"
participant Engine as "LlamaLlmEngine"
participant Dispatcher as "inferenceDispatcher<br/>limitedParallelism(1)"
participant Bridge as "LlamaNative (actual)"
participant JNI as "llama_jni.cpp"
participant ABI as "bonsai_* (C)"
participant Model as "llama.cpp"
UI->>Engine : streamTurn(history, params)
Engine->>Dispatcher : withContext(inferenceDispatcher)
Dispatcher->>Bridge : applyTemplate(...)
Bridge-->>Engine : prompt string
Dispatcher->>Bridge : generate(prompt, params, onBatch)
Bridge->>JNI : nativeGenerate(...)
JNI->>ABI : bonsai_generate(...)
loop token batches
ABI-->>JNI : batch_cb(utf8)
JNI-->>Bridge : onBatch(bytes)
Bridge-->>Engine : GenEvent.Chunk(text)
Engine-->>UI : Flow emission
end
ABI-->>JNI : return tokens or -1
JNI-->>Bridge : int result
Bridge-->>Engine : result
Engine->>Engine : Done or Error event
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [llama_jni.cpp:100-145](file://native/jni/llama_jni.cpp#L100-L145)
- [bonsai_bridge.h:45-56](file://native/bridge/bonsai_bridge.h#L45-L56)

## Detailed Component Analysis

### LlamaLlmEngine: Serialization, Dispatchers, and Cancellation
- Single inference dispatcher: `Dispatchers.Default.limitedParallelism(1)` guarantees exactly one active decode at a time.
- Load serialization: a `Mutex` protects `loadModel` and `unload`, preventing overlapping loads/unloads.
- Handle protection: a `@Volatile Long` holds the native handle; reads are snapshot before use.
- Streaming: `callbackFlow` bridges JNI callbacks to a `Flow`; `.conflate()` coalesces chunks per UI frame.
- Cancellation: `awaitClose` sets a local flag, calls native `cancel`, and cancels the job. `cancel()` is callable from any thread.

```mermaid
flowchart TD
Start(["streamTurn"]) --> CheckHandle{"handle == 0?"}
CheckHandle --> |Yes| SendError["Send Error('no model loaded')"]
SendError --> Close1["close(null)"]
CheckHandle --> |No| LaunchJob["launch { ... }"]
LaunchJob --> WithCtx["withContext(inferenceDispatcher)"]
WithCtx --> ApplyTpl["applyTemplate(...)"]
ApplyTpl --> Generate["generate(..., onBatch)"]
Generate --> Batches{"onBatch chunks?"}
Batches --> |Yes| EmitChunk["trySend(GenEvent.Chunk)"]
EmitChunk --> Batches
Batches --> |No| Result{"result < 0?"}
Result --> |Yes| SendErr["Send Error(lastError)"]
Result --> |No| SendDone["Send Done"]
SendErr --> Close2["close(null)"]
SendDone --> Close2
Close2 --> End(["Flow closed"])
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

**Section sources**
- [LlamaLlmEngine.kt:26-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L134)

### LlamaNative (expect/actual) and JNI Wrapper
- expect object declares synchronous methods; comments note all calls are made from one dedicated inference thread.
- Android actual loads the library eagerly and wraps each call with availability checks.
- JNI layer registers natives, converts arrays/strings, and invokes the C ABI. Batch callback attaches/detaches threads as needed and scopes local references.

```mermaid
classDiagram
class LlamaNative_expect {
+load(path, nCtx, nGpuLayers, flashAttn, kvQ8) Long
+applyTemplate(handle, roles, contents, addGenPrompt) String
+generate(handle, prompt, params, onBatch) Int
+cancel(handle) void
+unload(handle) void
+lastError() String
}
class LlamaNative_actual {
-available : Boolean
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
class JNI_wrapper {
+native_load(...)
+native_apply_template(...)
+native_generate(...)
+native_cancel(...)
+native_unload(...)
+native_last_error(...)
+batch_cb(user, utf8, len)
}
class C_ABI {
+bonsai_load(...)
+bonsai_apply_template(...)
+bonsai_generate(...)
+bonsai_cancel(...)
+bonsai_unload(...)
+bonsai_last_error(...)
}
LlamaNative_expect <|.. LlamaNative_actual : "actual"
LlamaNative_actual --> JNI_wrapper : "calls external natives"
JNI_wrapper --> C_ABI : "invokes C ABI"
```

**Diagram sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L82)
- [llama_jni.cpp:151-191](file://native/jni/llama_jni.cpp#L151-L191)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

**Section sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

### AppGraph: Global Scope and Lifecycle Coordination
- A global `CoroutineScope(SupervisorJob() + Dispatchers.Default)` coordinates app-wide tasks.
- Memory pressure handler cancels and unloads the engine to free memory.
- Lazy model loading ensures the model is present before first turn.

```mermaid
sequenceDiagram
participant App as "AppGraph"
participant Engine as "LlamaLlmEngine"
participant Downloader as "ModelDownloader"
participant FS as "FileSystem"
App->>App : init()
App->>Downloader : create downloader
App->>Engine : create LlamaLlmEngine
App->>App : ensureModelLoaded()
App->>FS : check downloaded path exists
FS-->>App : exists?
App->>Engine : loadModel(path, config)
Note over Engine : serialized by loadMutex + inferenceDispatcher
```

**Diagram sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [AppGraph.kt:119-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L119-L133)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

### Parallel Operations: Web Search and Downloads
- Web search augmentation uses `coroutineScope` with `async` to fetch multiple pages concurrently, bounded by timeouts and failure degradation.
- Model download is a single flow per file with retry/backoff; it does not use a shared thread pool but relies on Ktor’s IO dispatcher internally.

```mermaid
flowchart TD
Start(["augment(query)"]) --> Search["provider.search(topK)"]
Search --> Hits{"hits empty?"}
Hits --> |Yes| Fallback["Return notice only"]
Hits --> |No| Fetch["coroutineScope { async(fetchPage) x N }"]
Fetch --> Timeout{"withTimeout(pageTimeoutMs)"}
Timeout --> |Success| Chunks["chunk + bm25Rank"]
Timeout --> |Failure|nullHit["null -> degrade to snippets"]
Chunks --> Build["buildContext(cap)"]
nullHit --> Build
Build --> Return["Return Augmentation(context, sources, notice?)"]
```

**Diagram sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)

**Section sources**
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)

## Dependency Analysis
Threading dependencies and contracts:
- LlamaLlmEngine depends on LlamaNative (platform-specific).
- LlamaNative.actual depends on JNI functions declared in the same file.
- JNI depends on the stable C ABI defined in bonsai_bridge.h.
- AppGraph composes components and provides a global scope for background tasks.

```mermaid
graph LR
AppGraph["AppGraph"] --> LlamaLlmEngine["LlamaLlmEngine"]
LlamaLlmEngine --> LlamaNative["LlamaNative (expect)"]
LlamaNative --> LlamaNativeActual["LlamaNative (android actual)"]
LlamaNativeActual --> JNI["llama_jni.cpp"]
JNI --> ABI["bonsai_bridge.h"]
```

**Diagram sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [LlamaLlmEngine.kt:26-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L134)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [LlamaLlmEngine.kt:26-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L134)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Performance Considerations
- Inference serialization: `limitedParallelism(1)` prevents concurrent decode on a single llama context, avoiding undefined behavior and race conditions.
- UI coalescing: `.conflate()` reduces emissions to the latest chunk per collector tick, smoothing UI frames.
- Batch size: native batching emits complete UTF-8 batches (~8 tokens / ~25 ms), reducing overhead.
- Download progress: throttled progress events every 250 ms to avoid excessive UI churn.
- Search concurrency: bounded page fetches with timeouts prevent unbounded resource usage.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and mitigations:
- Deadlock risk during nested launches: the engine avoids launching another coroutine inside the already-captured `inferenceDispatcher` block; comments explicitly warn against nesting to prevent deadlock.
- Thread starvation: using `limitedParallelism(1)` confines heavy work to a small, controlled pool; avoid blocking calls on the inference dispatcher.
- Exception propagation: errors from native calls surface as `GenEvent.Error` with last error text; cancellations are handled cooperatively and do not leak resources.
- JNI thread attachment: the JNI callback attaches/detaches threads and scopes local refs to prevent crashes when invoked from native threads.
- Library availability: Android actual guards against missing libbonsai with a clear exception message.

**Section sources**
- [LlamaLlmEngine.kt:88-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L88-L111)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [LlamaNative.android.kt:17-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L17-L21)

## Conclusion
Bonsai Chat’s threading model centers on a single-inference dispatcher and a narrow native ABI to guarantee safe, deterministic llama.cpp usage. Kotlin-side synchronization (mutex, volatile handle) and cooperative cancellation provide robust lifecycle control. Parallel operations like web search and downloads are isolated from inference and use bounded concurrency and timeouts. This design minimizes race conditions, deadlocks, and UI jank while keeping the system maintainable and platform-agnostic where possible.

[No sources needed since this section summarizes without analyzing specific files]