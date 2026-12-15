# Llama Engine Implementation

<cite>
**Referenced Files in This Document**
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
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
10. [Appendices](#appendices)

## Introduction
This document explains the LlamaLlmEngine implementation that wraps native llama.cpp inference through a narrow C ABI bridge. It focuses on thread safety, model loading lifecycle, handle management, configuration mapping, error handling, and practical usage patterns for mobile environments. The engine exposes a single-threaded inference dispatcher to serialize access to native contexts, ensuring safe concurrent use from Kotlin coroutines while keeping the underlying llama.cpp context non-concurrent.

## Project Structure
The engine lives in shared Kotlin code and delegates platform-specific calls to a thin native bridge:
- Shared Kotlin API and engine implementation under `shared/src/commonMain/kotlin/com/bonsai/chat/engine`.
- Platform bridge abstraction under `shared/src/*/kotlin/com/bonsai/chat/bridge`.
- Native C ABI header and Android JNI wrapper under `native/bridge` and `native/jni`.

```mermaid
graph TB
subgraph "Kotlin Shared"
A["LlmEngine interface"]
B["LlamaLlmEngine"]
C["ModelConfig / TurnParams / GenEvent"]
D["LlamaNative (expect)"]
end
subgraph "Platform Bridges"
E["Android LlamaNative.actual"]
F["iOS LlamaNative.actual"]
end
subgraph "Native Layer"
G["bonsai_* C ABI"]
H["Android JNI -> libbonsai"]
end
A --> B
B --> D
D --> E
D --> F
E --> H
F --> G
H --> G
C --> B
```

**Diagram sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

## Core Components
- LlmEngine interface defines the contract: load, stream, cancel, unload, and loaded state.
- LlamaLlmEngine implements the contract with:
  - A single inference dispatcher using limitedParallelism(1).
  - A load mutex to serialize load/unload operations.
  - Handle-based resource tracking for native contexts.
  - Error wrapping via LlmException for load failures.
- ModelConfig maps high-level options into native parameters:
  - contextTokens → n_ctx
  - gpuLayers → n_gpu_layers
  - flashAttention → flash_attn
  - quantizedKvCache → kv_q8
- NativeGenParams carries sampling knobs across the bridge.
- Platform bridges implement LlamaNative for Android (JNI) and iOS (cinterop).

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)

## Architecture Overview
The engine serializes all llama.cpp interactions through one dispatcher. Load and generation both run on this dispatcher. Cancel is thread-safe and can be invoked from any thread. The native layer exposes a stable C ABI; Android uses JNI, iOS uses cinterop.

```mermaid
sequenceDiagram
participant App as "App Code"
participant Engine as "LlamaLlmEngine"
participant Bridge as "LlamaNative"
participant Native as "bonsai_* C ABI"
participant JNI as "Android JNI"
App->>Engine : loadModel(path, config)
Engine->>Bridge : load(nCtx, nGpuLayers, flashAttn, kvQ8)
Bridge->>JNI : nativeLoad(...)
JNI->>Native : bonsai_load(...)
Native-->>JNI : handle or 0
JNI-->>Bridge : handle
Bridge-->>Engine : handle
Engine-->>App : success or throw LlmException
App->>Engine : streamTurn(history, params)
Engine->>Bridge : applyTemplate(handle, roles, contents, addGenPrompt)
Bridge->>Native : bonsai_apply_template(...)
Native-->>Bridge : prompt string
Bridge-->>Engine : prompt
Engine->>Bridge : generate(handle, prompt, params, onBatch)
Bridge->>JNI : nativeGenerate(...)
JNI->>Native : bonsai_generate(...)
Native-->>JNI : batch callbacks
JNI-->>Bridge : UTF-8 bytes
Bridge-->>Engine : text chunks
Engine-->>App : Flow<GenEvent>
```

**Diagram sources**
- [LlamaLlmEngine.kt:39-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L130)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:23-80](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L80)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)

## Detailed Component Analysis

### Thread-Safe Inference Dispatcher
- A single CoroutineDispatcher created with Dispatchers.Default.limitedParallelism(1) ensures serialized access to native llama.cpp contexts.
- Both loadModel() and streamTurn() execute native calls within this dispatcher.
- cancel() is explicitly designed to be called from any thread; it flips the native abort flag without blocking.

```mermaid
flowchart TD
Start(["Call site"]) --> Check["Check if already on inferenceDispatcher"]
Check --> |Yes| RunNative["Run native call directly"]
Check --> |No| Switch["withContext(inferenceDispatcher)"]
Switch --> RunNative
RunNative --> End(["Return result or event"])
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-31](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L31)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:61-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L130)

**Section sources**
- [LlamaLlmEngine.kt:26-31](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L31)
- [LlamaLlmEngine.kt:61-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L130)

### Model Loading Lifecycle
- loadMutex.withLock serializes load/unload to prevent races between threads.
- Inside the lock, execution switches to the inference dispatcher.
- If a previous handle exists, it is unloaded before creating a new one.
- LlamaNative.load returns a handle > 0 on success; otherwise, an LlmException is thrown with the last native error message.
- On success, the handle is stored and exposed via isLoaded.

```mermaid
flowchart TD
Enter(["loadModel(modelPath, config)"]) --> Lock["Acquire loadMutex"]
Lock --> Scope["Enter inferenceDispatcher scope"]
Scope --> HasHandle{"handle != 0?"}
HasHandle --> |Yes| UnloadPrev["LlamaNative.unload(handle); handle = 0"]
HasHandle --> |No| CallLoad["LlamaNative.load(...)"]
UnloadPrev --> CallLoad
CallLoad --> Result{"handle == 0?"}
Result --> |Yes| Throw["throw LlmException(lastError())"]
Result --> |No| Store["handle = h"]
Store --> Done(["Return"])
Throw --> Done
```

**Diagram sources**
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)

**Section sources**
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)

### Handle Management Pattern
- A volatile Long field holds the native session handle.
- isLoaded checks whether the handle is non-zero.
- unload() cancels any running generation and releases the native context, then resets the handle to zero.
- streamTurn() captures the handle at entry and emits an error event if no model is loaded.
- cancel() reads the current handle and invokes the native cancel when present.

```mermaid
classDiagram
class LlamaLlmEngine {
-inferenceDispatcher : CoroutineDispatcher
-loadMutex : Mutex
-handle : Long
+isLoaded : Boolean
+loadModel(modelPath, config) : suspend
+streamTurn(history, params) : Flow
+cancel() : void
+unload() : suspend
}
class LlmEngine {
<<interface>>
+isLoaded : Boolean
+loadModel(modelPath, config) : suspend
+streamTurn(history, params) : Flow
+cancel() : void
+unload() : suspend
}
LlamaLlmEngine ..|> LlmEngine
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L134)
- [LlmEngine.kt:33-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L46)

**Section sources**
- [LlamaLlmEngine.kt:34-37](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L34-L37)
- [LlamaLlmEngine.kt:61-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L130)

### ModelConfig Parameter Mapping
- contextTokens → n_ctx passed to native load.
- gpuLayers → n_gpu_layers passed to native load.
- flashAttention → flash_attn boolean flag passed to native load.
- quantizedKvCache → kv_q8 boolean flag passed to native load.

These mappings are applied inside loadModel() when calling LlamaNative.load().

**Section sources**
- [LlmEngine.kt:12-19](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L12-L19)
- [LlamaLlmEngine.kt:46-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L46-L52)
- [bonsai_bridge.h:30-33](file://native/bridge/bonsai_bridge.h#L30-L33)

### Generation Flow and Batch Callbacks
- streamTurn() builds a prompt by applying the chat template with roles and contents.
- Sampling parameters are wrapped in NativeGenParams and forwarded to LlamaNative.generate().
- The native layer emits UTF-8 batches; Android decodes bytes to String, iOS converts pointers to Kotlin strings.
- The flow is conflate()ed so UI frames receive the latest chunk per collector tick.
- Errors during generation are emitted as GenEvent.Error; completion emits GenEvent.Done.

```mermaid
sequenceDiagram
participant UI as "UI Collector"
participant Engine as "LlamaLlmEngine.streamTurn"
participant Bridge as "LlamaNative"
participant Native as "bonsai_generate"
UI->>Engine : collect Flow<GenEvent>
Engine->>Bridge : applyTemplate(handle, roles, contents, true)
Bridge-->>Engine : prompt
Engine->>Bridge : generate(handle, prompt, params, onBatch)
Bridge->>Native : bonsai_generate(...)
loop batches
Native-->>Bridge : UTF-8 batch
Bridge-->>Engine : text chunk
Engine-->>UI : GenEvent.Chunk(text)
end
Native-->>Bridge : status
Bridge-->>Engine : status
alt error
Engine-->>UI : GenEvent.Error(message)
else done
Engine-->>UI : GenEvent.Done
end
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [bonsai_bridge.h:45-53](file://native/bridge/bonsai_bridge.h#L45-L53)

**Section sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)

### Error Handling Mechanism
- LlmException wraps native load failures with the last error message from the bridge.
- During streamTurn(), errors returned by native generation are surfaced as GenEvent.Error.
- Android bridge provides lastError() even when the library is unavailable.
- iOS bridge returns a fallback message when the native error pointer is null.

**Section sources**
- [LlamaLlmEngine.kt:53-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L53-L55)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)
- [LlamaNative.android.kt:63-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L63-L63)
- [LlamaNative.ios.kt:109-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L109-L109)

### Practical Usage Patterns for Mobile Environments
- Initialization:
  - Create a single LlamaLlmEngine instance per process.
  - Call loadModel() once with a valid GGUF path and a ModelConfig tuned for device memory and GPU capabilities.
- Configuration options:
  - contextTokens: set based on expected conversation length; larger values increase KV cache memory.
  - gpuLayers: 0 on Android stock build; iOS Metal offloads everything by default.
  - flashAttention: enable for performance where supported.
  - quantizedKvCache: enable q8_0 KV cache to reduce memory footprint.
- Resource management:
  - Always call unload() when the app is destroyed or when switching models.
  - Use cancel() from UI threads to stop long-running generations promptly.
  - Collect the Flow from streamTurn() and close it when the UI navigates away to ensure cancellation.

[No sources needed since this section provides general guidance]

## Dependency Analysis
The engine depends on:
- LlmEngine interface for the public API.
- LlamaNative expect object for cross-platform native calls.
- Platform actuals for Android (JNI) and iOS (cinterop).
- Native C ABI defined in bonsai_bridge.h.
- Android JNI registration in llama_jni.cpp.

```mermaid
graph LR
LlmEngine["LlmEngine.kt"] --> LlamaLlmEngine["LlamaLlmEngine.kt"]
LlamaLlmEngine --> LlamaNativeExpect["LlamaNative.kt (expect)"]
LlamaNativeExpect --> LlamaNativeAndroid["LlamaNative.android.kt"]
LlamaNativeExpect --> LlamaNativeIos["LlamaNative.ios.kt"]
LlamaNativeAndroid --> JNI["llama_jni.cpp"]
LlamaNativeIos --> ABI["bonsai_bridge.h"]
JNI --> ABI
```

**Diagram sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Performance Considerations
- Serialization: limitedParallelism(1) prevents concurrent decode on the same context, avoiding undefined behavior and deadlocks.
- Batch coalescing: native batches arrive already grouped (~8 tokens or ~25 ms), reducing callback overhead.
- UI frame coalescing: Flow.conflate() ensures only the newest chunk is delivered per collector tick, smoothing UI updates.
- Memory: quantizedKVCache reduces KV memory usage; contextTokens should match expected conversation length to avoid excessive allocation.
- GPU layers: keep gpuLayers at 0 on Android stock builds; iOS Metal handles offloading automatically.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Load failure:
  - Symptom: LlmException thrown after loadModel().
  - Cause: Invalid model path, unsupported format, or insufficient resources.
  - Action: Inspect the exception message from lastError(); verify model file integrity and path accessibility.
- No model loaded:
  - Symptom: streamTurn() emits GenEvent.Error("no model loaded").
  - Cause: loadModel() was not called or failed silently.
  - Action: Ensure loadModel() completes successfully before streaming.
- Library availability:
  - Symptom: Android IllegalStateException indicating libbonsai not available.
  - Cause: Missing native library for the target ABI.
  - Action: Build and package the correct ABI; verify System.loadLibrary succeeds.
- Cancellation:
  - Symptom: Generation continues after UI navigation.
  - Action: Call cancel() in awaitClose or lifecycle cleanup; ensure Flow collection is cancelled.

**Section sources**
- [LlamaLlmEngine.kt:53-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L53-L55)
- [LlamaLlmEngine.kt:66-70](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L66-L70)
- [LlamaNative.android.kt:17-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L17-L21)
- [LlamaNative.android.kt:55-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L55-L63)

## Conclusion
LlamaLlmEngine provides a robust, thread-safe wrapper around native llama.cpp inference. Its single-inference-dispatcher design guarantees serialized access to native contexts, while handle management and explicit unload/cancel methods ensure proper resource lifecycle control. ModelConfig cleanly maps high-level options into native parameters, and LlmException centralizes error reporting for load-time failures. Together with platform bridges, this architecture enables consistent behavior across Android and iOS while remaining simple to configure and operate in mobile environments.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### API Reference Summary
- LlmEngine:
  - isLoaded: Boolean
  - loadModel(modelPath: String, config: ModelConfig): suspend
  - streamTurn(history: List<EngineMessage>, params: TurnParams): Flow<GenEvent>
  - cancel(): void
  - unload(): suspend
- ModelConfig fields:
  - contextTokens: Int
  - gpuLayers: Int
  - flashAttention: Boolean
  - quantizedKvCache: Boolean
- NativeGenParams fields:
  - temp, topP, topK, minP, presencePenalty, repeatPenalty, repeatLastN, maxTokens, stopTags

**Section sources**
- [LlmEngine.kt:12-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L12-L61)
- [LlamaNative.kt:9-19](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L9-L19)