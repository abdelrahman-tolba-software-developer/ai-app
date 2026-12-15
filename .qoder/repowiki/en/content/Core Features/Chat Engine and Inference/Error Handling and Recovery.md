# Error Handling and Recovery

<cite>
**Referenced Files in This Document**
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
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
This document explains how the chat engine handles errors and recovers from failures across the Kotlin layer, JNI bridge, and native C ABI. It covers:
- The `LlmException` class and where it is thrown for model loading failures.
- How inference exceptions are propagated through the streaming pipeline using `GenEvent.Error`.
- The cancellation mechanism via `cancel()` that flips the native abort flag safely from any thread.
- Retry strategies and graceful degradation patterns used by the view model.
- Error logging and debugging approaches for diagnosing inference issues.
- Examples of handling different error types, implementing user-friendly messages, and recovering from failed operations.
- Memory pressure handling and resource cleanup on error paths.

## Project Structure
The error-handling surface spans three layers:
- Kotlin engine and UI layer: `LlmEngine`, `LlamaLlmEngine`, `GenEvent`, and `ChatViewModel`.
- Platform bridge: `LlamaNative` expect object and Android actual implementation.
- Native boundary: `bonsai_bridge.h` and `llama_jni.cpp`.

```mermaid
graph TB
VM["ChatViewModel<br/>UI state + turn orchestration"] --> ENG["LlamaLlmEngine<br/>Flow<GenEvent> + cancel()"]
ENG --> BRIDGE["LlamaNative (expect)<br/>platform abstraction"]
BRIDGE --> JNI["llama_jni.cpp<br/>JNI wrapper"]
JNI --> ABI["bonsai_bridge.h<br/>C ABI"]
ABI --> NATIVE["libbonsai / llama.cpp"]
ENG -.->|throws LlmException| VM
ENG -.->|GenEvent.Error| VM
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L133)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)

## Core Components
- `GenEvent`: Sealed interface with `Chunk`, `Done`, and `Error` variants. Errors flow as `GenEvent.Error(message)` downstream to the UI.
- `LlmEngine`: Interface defining `loadModel`, `streamTurn`, `cancel`, and `unload`. Its contract requires `cancel()` to be safe from any thread.
- `LlamaLlmEngine`: Concrete engine wrapping the native bridge. It serializes inference on a single dispatcher, emits `GenEvent` values, throws `LlmException` on load failure, and implements `cancel()` and `unload()`.
- `LlmException`: A simple exception subclass used to signal fatal engine-level failures such as model load errors.
- `LlamaNative`: Expect object exposing synchronous calls into the native bridge; Android actual loads `libbonsai`, validates availability, decodes UTF-8 batches, and forwards errors via `lastError()`.
- `bonsai_bridge.h`: Stable C ABI over llama.cpp. Documents return semantics: `bonsai_load` returns 0 on failure, `bonsai_generate` returns negative on error, and `bonsai_cancel` aborts promptly.
- `llama_jni.cpp`: JNI wrapper that maps Kotlin calls to `bonsai_*` functions, manages callbacks, and exposes `lastError`.

Key responsibilities for error handling:
- Model load failures throw `LlmException` with the last native error message.
- Inference failures emit `GenEvent.Error` with either the native last error or a generic fallback message.
- Cancellation flips the native abort flag and closes the stream without throwing.
- Resource cleanup cancels and unloads the handle under a mutex and single-threaded dispatcher.

**Section sources**
- [LlmEngine.kt:21-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L21-L46)
- [LlamaLlmEngine.kt:26-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L133)
- [LlamaNative.kt:21-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L21-L51)
- [LlamaNative.android.kt:23-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L63)
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)

## Architecture Overview
The streaming pipeline converts native events into typed Kotlin events and propagates errors uniformly.

```mermaid
sequenceDiagram
participant VM as "ChatViewModel"
participant ENG as "LlamaLlmEngine"
participant BR as "LlamaNative (Android)"
participant JNI as "llama_jni.cpp"
participant ABI as "bonsai_bridge.h"
participant NAT as "libbonsai / llama.cpp"
VM->>ENG : streamTurn(history, params)
ENG->>BR : generate(handle, prompt, params, onBatch)
BR->>JNI : nativeGenerate(...)
JNI->>ABI : bonsai_generate(...)
ABI-->>JNI : batch_cb(utf8)
JNI-->>BR : onBatch(bytes)
BR-->>ENG : chunk text
ENG-->>VM : GenEvent.Chunk(text)
alt generation error
ABI-->>JNI : -1
JNI-->>BR : -1
BR-->>ENG : -1
ENG-->>VM : GenEvent.Error(lastError)
else normal completion
ABI-->>JNI : token count >= 0
JNI-->>BR : token count
BR-->>ENG : token count
ENG-->>VM : GenEvent.Done
end
Note over VM,ENG : cancel() flips native abort flag from any thread
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-118](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L118)
- [LlamaNative.android.kt:38-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L63)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [bonsai_bridge.h:45-56](file://native/bridge/bonsai_bridge.h#L45-L56)

## Detailed Component Analysis

### LlmException and Load Failure Path
- `LlmException` is thrown when `bonsai_load` returns 0. The message includes the last native error string.
- The caller (`ChatViewModel`) catches this during lazy model loading and surfaces a user-friendly error while resetting UI state.

```mermaid
flowchart TD
Start(["loadModel"]) --> CheckHandle{"handle != 0?"}
CheckHandle --> |Yes| UnloadOld["unload(old)"]
CheckHandle --> |No| CallLoad["call native load"]
UnloadOld --> CallLoad
CallLoad --> Result{"handle == 0?"}
Result --> |Yes| Throw["throw LlmException(lastError)"]
Result --> |No| SetHandle["set handle"]
Throw --> End(["Exit"])
SetHandle --> End
```

**Diagram sources**
- [LlamaLlmEngine.kt:39-58](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L58)
- [LlamaLlmEngine.kt:133-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L133-L134)
- [ChatViewModel.kt:125-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L125-L137)

**Section sources**
- [LlamaLlmEngine.kt:39-58](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L58)
- [LlamaLlmEngine.kt:133-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L133-L134)
- [ChatViewModel.kt:125-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L125-L137)

### Streaming Pipeline and GenEvent.Error Propagation
- `streamTurn` builds the prompt via `applyTemplate`, then calls `generate` on the single inference dispatcher.
- Batches arrive as `GenEvent.Chunk`; completion is `GenEvent.Done`; errors are `GenEvent.Error`.
- If `generate` returns a negative value and the stream was not cancelled, the engine sends `GenEvent.Error(LlamaNative.lastError())`.
- Any throwable inside the generation block is caught and converted to `GenEvent.Error` with a fallback message.

```mermaid
flowchart TD
Enter(["streamTurn"]) --> HandleCheck{"handle == 0?"}
HandleCheck --> |Yes| SendErr["send GenEvent.Error('no model loaded')"]
HandleCheck --> |No| LaunchJob["launch job on inferenceDispatcher"]
LaunchJob --> BuildPrompt["applyTemplate(...)"]
BuildPrompt --> Generate["generate(..., onBatch)"]
Generate --> ReturnCode{"return < 0 AND !cancelled?"}
ReturnCode --> |Yes| SendGenErr["send GenEvent.Error(lastError)"]
ReturnCode --> |No| SendDone["send GenEvent.Done"]
Generate --> CatchT{"Throwable?"}
CatchT --> |Yes| SendCatchErr["send GenEvent.Error(fallback)"]
CatchT --> |No| Close["close(null)"]
SendGenErr --> Close
SendDone --> Close
SendCatchErr --> Close
SendErr --> Close
Close --> Exit(["Exit"])
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

**Section sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

### Cancellation Mechanism
- `cancel()` reads the current handle and calls `LlamaNative.cancel(handle)` if non-zero.
- On Android, `cancel` is a no-op if the library is unavailable, avoiding crashes on missing ABI builds.
- The native `bonsai_cancel` flips an abort flag checked by the underlying generator; it is documented to abort promptly.
- When the flow is closed (e.g., user taps stop), `awaitClose` sets a local `cancelled` flag, calls `LlamaNative.cancel(h)`, and cancels the job.

```mermaid
sequenceDiagram
participant UI as "User Action"
participant VM as "ChatViewModel.stopGeneration"
participant ENG as "LlamaLlmEngine"
participant BR as "LlamaNative"
participant JNI as "llama_jni.cpp"
participant ABI as "bonsai_bridge.h"
UI->>VM : stopGeneration()
VM->>ENG : cancel()
ENG->>BR : cancel(handle)
BR->>JNI : nativeCancel(handle)
JNI->>ABI : bonsai_cancel(handle)
Note over ABI : Flips native abort flag
ENG-->>VM : done
```

**Diagram sources**
- [LlamaLlmEngine.kt:113-118](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L113-L118)
- [LlamaNative.android.kt:55-57](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L55-L57)
- [llama_jni.cpp:139-141](file://native/jni/llama_jni.cpp#L139-L141)
- [bonsai_bridge.h:53-56](file://native/bridge/bonsai_bridge.h#L53-L56)
- [ChatViewModel.kt:236-239](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L236-L239)

**Section sources**
- [LlamaLlmEngine.kt:106-118](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L106-L118)
- [LlamaNative.android.kt:55-57](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L55-L57)
- [llama_jni.cpp:139-141](file://native/jni/llama_jni.cpp#L139-L141)
- [bonsai_bridge.h:53-56](file://native/bridge/bonsai_bridge.h#L53-L56)
- [ChatViewModel.kt:236-239](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L236-L239)

### Retry Strategies and Graceful Degradation
- Lazy reload: Before streaming, the view model checks `engine.isLoaded`. If unloaded (e.g., due to memory pressure), it attempts to reload once and surfaces an error if still unavailable.
- Wall-clock timeout: Each turn is wrapped in a timeout based on the reasoning level. Timeout results in a user-facing error message.
- Battery-aware downgrade: Deep reasoning is downgraded to Extended when battery is low and unplugged, reducing resource usage.
- RAG augmentation failure: Search augmentation is optional; failures are ignored and the turn proceeds without context.
- Persistence resilience: Repository methods wrap filesystem operations in `runCatching` to avoid crashing on I/O errors.

```mermaid
flowchart TD
Start(["send()"]) --> LazyLoad{"engine.isLoaded?"}
LazyLoad --> |No| TryReload["ensureModelLoaded()"]
TryReload --> ReloadOk{"loaded?"}
ReloadOk --> |No| ShowLoadErr["show 'Could not load model'"]
ReloadOk --> |Yes| Proceed["proceed"]
LazyLoad --> |Yes| Proceed
Proceed --> Augment["optional rag.augment()"]
Augment --> Stream["streamTurn + partitioner"]
Stream --> Timeout{"withTimeout"}
Timeout --> |OK| Finish["persist + settle UI"]
Timeout --> |Timeout| ShowTimeout["show timeout error"]
Stream --> |Error| ShowStreamErr["show GenEvent.Error"]
ShowLoadErr --> Finish
ShowTimeout --> Finish
ShowStreamErr --> Finish
```

**Diagram sources**
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [ChatRepository.kt:19-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L47)

**Section sources**
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [ChatRepository.kt:19-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L47)

### Error Logging and Debugging Approaches
- Native last error: `bonsai_last_error()` provides a thread-local message. The JNI layer exposes it via `nativeLastError`, which the Android bridge returns from `lastError()`.
- Engine diagnostics:
  - Load path: `LlmException` carries `LlamaNative.lastError()`.
  - Inference path: `GenEvent.Error` carries `LlamaNative.lastError()` when `generate` returns negative and the stream was not cancelled.
- UI diagnostics:
  - `ChatViewModel` captures both timeout and generic exceptions, setting a user-visible error field.
  - The repository wraps persistence operations in `runCatching` to prevent crashes and keep the app responsive.

Practical debugging steps:
- Inspect the error string surfaced in `GenEvent.Error.message` or `LlmException.message`.
- Verify the platform availability guard on Android; if `libbonsai` is unavailable, `lastError()` returns a descriptive message.
- Confirm the model path and configuration parameters passed to `loadModel`.
- Use the wall-clock timeout to detect slow or hung generations.

**Section sources**
- [LlamaNative.android.kt:17-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L17-L21)
- [LlamaNative.android.kt:63-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L63-L63)
- [llama_jni.cpp:147-149](file://native/jni/llama_jni.cpp#L147-L149)
- [LlamaLlmEngine.kt:53-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L53-L55)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)
- [ChatViewModel.kt:125-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L125-L137)
- [ChatViewModel.kt:207-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L207-L211)
- [ChatRepository.kt:19-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L47)

### Handling Different Error Types and User-Friendly Messages
- Model load failure:
  - Throw `LlmException` with the native last error.
  - View model shows a clear message like “Could not load model: …” and resets streaming state.
- No model loaded:
  - Engine emits `GenEvent.Error("no model loaded")` when the handle is zero.
- Inference failure:
  - Engine emits `GenEvent.Error(LlamaNative.lastError())` when `generate` returns negative and the stream was not cancelled.
  - Any thrown exception becomes `GenEvent.Error(t.message ?: "inference failure")`.
- Timeout:
  - View model catches `TimeoutCancellationException` and shows a message including the configured seconds.
- Generic failure:
  - Fallback message “Generation failed” ensures a user-visible string even if the exception has no message.

Examples of handling patterns:
- Wrap `ensureModelLoaded()` in `runCatching` and set `_state.error` with a descriptive message.
- For each `GenEvent.Error`, assign `_state.error = event.message`.
- After streaming completes or fails, persist assistant content and reset UI flags.

**Section sources**
- [LlamaLlmEngine.kt:53-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L53-L55)
- [LlamaLlmEngine.kt:66-70](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L66-L70)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)
- [ChatViewModel.kt:125-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L125-L137)
- [ChatViewModel.kt:200-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L200-L211)

### Memory Pressure Handling and Resource Cleanup
- Lazy reload:
  - If `engine.isLoaded` is false at turn start, the view model attempts to reload once before streaming.
- Single-threaded inference:
  - `limitedParallelism(1)` ensures only one decode runs at a time, preventing concurrent access to the native context.
- Safe unload:
  - `unload()` cancels the handle, unloads it, and clears the handle under a mutex and the inference dispatcher.
- Flow cleanup:
  - `awaitClose` sets `cancelled = true`, calls `LlamaNative.cancel(h)`, and cancels the job to release resources promptly.
- Android availability guard:
  - `ensureAvailable()` prevents calls when `libbonsai` is not present, returning a descriptive `lastError()` instead of crashing.

```mermaid
classDiagram
class LlmEngine {
+isLoaded : Boolean
+loadModel(modelPath, config)
+streamTurn(history, params) : Flow<GenEvent>
+cancel()
+unload()
}
class LlamaLlmEngine {
-inferenceDispatcher
-loadMutex
-handle : Long
+isLoaded : Boolean
+loadModel(...)
+streamTurn(...)
+cancel()
+unload()
}
class LlamaNative {
<<expect>>
+load(...)
+applyTemplate(...)
+generate(...)
+cancel(...)
+unload(...)
+lastError() : String
}
class LlamaNative_android {
<<actual>>
+load(...)
+applyTemplate(...)
+generate(...)
+cancel(...)
+unload(...)
+lastError() : String
}
LlamaLlmEngine ..|> LlmEngine : "implements"
LlamaNative_android ..|> LlamaNative : "actual"
```

**Diagram sources**
- [LlmEngine.kt:28-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L28-L46)
- [LlamaLlmEngine.kt:26-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L133)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)

**Section sources**
- [LlamaLlmEngine.kt:30-32](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L30-L32)
- [LlamaLlmEngine.kt:120-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L130)
- [LlamaLlmEngine.kt:106-110](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L106-L110)
- [LlamaNative.android.kt:17-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L17-L21)

## Dependency Analysis
The error-handling dependencies form a clear chain from UI to native:
- `ChatViewModel` depends on `LlmEngine` and consumes `GenEvent`.
- `LlamaLlmEngine` depends on `LlamaNative` and throws `LlmException` on load failure.
- `LlamaNative` (Android) depends on `llama_jni.cpp` and the `bonsai_*` C ABI.
- `llama_jni.cpp` depends on `bonsai_bridge.h` and the underlying native library.

```mermaid
graph LR
VM["ChatViewModel"] --> ENG["LlamaLlmEngine"]
ENG --> BR["LlamaNative (Android)"]
BR --> JNI["llama_jni.cpp"]
JNI --> ABI["bonsai_bridge.h"]
ABI --> NAT["libbonsai / llama.cpp"]
```

**Diagram sources**
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Performance Considerations
- Conflation: `streamTurn` uses `.conflate()` so the UI receives the latest chunk per collector tick, reducing redundant recompositions.
- Single inference dispatcher: `limitedParallelism(1)` avoids concurrent decode and respects the blocking nature of `generate()`.
- Batch coalescing: Native batches are already coalesced (~8 tokens / ~25 ms); Kotlin-side conflation further smooths UI updates.
- Wall-clock timeouts: Prevent long-running generations from blocking the UI thread indefinitely.
- Memory efficiency: Optional quantized KV cache and GPU layer settings reduce memory footprint; the engine reuses prompts via native KV reuse.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Model load failed:
  - Cause: `bonsai_load` returned 0.
  - Symptom: `LlmException` with last native error.
  - Resolution: Verify model path, file integrity, and platform build availability. Ensure `libbonsai` is present on the target ABI.
- No model loaded during streaming:
  - Cause: Handle is zero.
  - Symptom: `GenEvent.Error("no model loaded")`.
  - Resolution: Trigger lazy reload before streaming; ensure `ensureModelLoaded()` succeeds.
- Generation error:
  - Cause: `bonsai_generate` returned negative and stream was not cancelled.
  - Symptom: `GenEvent.Error(LlamaNative.lastError())`.
  - Resolution: Inspect last error string; check sampling parameters and stop tags; consider reducing context size or enabling quantized KV cache.
- Timeout:
  - Cause: `withTimeout` exceeded configured seconds.
  - Symptom: Error message includes seconds.
  - Resolution: Increase timeout or reduce complexity (reasoning level, search augmentation).
- Missing native library:
  - Cause: `libbonsai` not available on emulator ABI.
  - Symptom: `IllegalStateException` or `lastError()` returns “libbonsai unavailable”.
  - Resolution: Build the correct ABI or run on supported device.

**Section sources**
- [LlamaLlmEngine.kt:53-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L53-L55)
- [LlamaLlmEngine.kt:66-70](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L66-L70)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)
- [LlamaNative.android.kt:17-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L17-L21)
- [LlamaNative.android.kt:63-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L63-L63)
- [ChatViewModel.kt:125-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L125-L137)
- [ChatViewModel.kt:207-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L207-L211)

## Conclusion
The chat engine centralizes error handling through a small, well-defined surface:
- `LlmException` signals fatal load-time failures.
- `GenEvent.Error` carries runtime inference errors to the UI.
- `cancel()` provides a thread-safe abort path backed by the native abort flag.
- The view model applies retry-once, timeout, and battery-aware degradation to keep the experience resilient.
- Resource cleanup is explicit: cancel, unload, and close flows deterministically.
For robust operation, always inspect `lastError()` strings, validate platform availability, and rely on the single-inference-dispatcher contract to avoid concurrency issues.

[No sources needed since this section summarizes without analyzing specific files]