# Thread Safety Patterns

<cite>
**Referenced Files in This Document**
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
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
This document explains the thread safety patterns used by the LlamaLlmEngine wrapper around the native bridge that drives llama.cpp. It focuses on:
- Serialization of inference so only one decode runs at a time.
- Cancellation through `bonsai_cancel` and its integration with Kotlin coroutines and streaming.
- Thread-local error storage via `bonsai_last_error()` and how errors propagate back to Kotlin.
- The callback threading model where `bonsai_batch_cb` is invoked from native code and must safely reach Kotlin.
- Coroutine integration, exception handling across the native boundary, debugging techniques for thread-related issues, and performance best practices.

The native bridge exposes a narrow C ABI defined in `bonsai_bridge.h`. That ABI is shared between Android JNI and iOS cinterop, making it the stability boundary between Kotlin and llama.cpp.

## Project Structure
The relevant thread-safety surface spans three layers:
- Kotlin engine layer: `LlamaLlmEngine` serializes access to the native context and streams results as a coroutine Flow.
- Platform bridge layer: `LlamaNative.android.kt` (JNI) and `LlamaNative.ios.kt` (cinterop) translate Kotlin calls into native calls.
- Native bridge layer: `bonsai_bridge.cpp` implements session state, KV cache reuse, cancellation, batching, and thread-local errors over llama.cpp.

```mermaid
graph TB
subgraph "Kotlin Engine"
LLM["LlamaLlmEngine"]
IFACE["LlmEngine interface"]
end
subgraph "Platform Bridge"
ANDROID["LlamaNative.android.kt<br/>JNI shell"]
IOS["LlamaNative.ios.kt<br/>cinterop shell"]
end
subgraph "Native Bridge"
HEADER["bonsai_bridge.h"]
IMPL["bonsai_bridge.cpp"]
JNI["llama_jni.cpp"]
end
subgraph "Third Party"
LLAMA["llama.cpp"]
end
IFACE --> LLM
LLM --> ANDROID
LLM --> IOS
ANDROID --> JNI
IOS --> HEADER
JNI --> HEADER
HEADER --> IMPL
IMPL --> LLAMA
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:30-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L30-L119)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [bonsai_bridge.cpp:37-359](file://native/bridge/bonsai_bridge.cpp#L37-L359)
- [llama_jni.cpp:15-149](file://native/jni/llama_jni.cpp#L15-L149)

**Section sources**
- [LlamaLlmEngine.kt:16-31](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L31)
- [LlmEngine.kt:28-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L28-L46)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Core Components
- `LlamaLlmEngine`: Provides exactly-one-inference serialization using a single-permit dispatcher, safe cancellation, and a conflated Flow for UI-friendly streaming.
- `LlamaNative` platform actuals: Android uses JNI; iOS uses cinterop. Both forward to the same `bonsai_*` C ABI.
- `bonsai_bridge.cpp`: Implements session state, mutex-guarded generation, atomic cancellation flag, thread-local last error, UTF-8 batch flushing, and KV prefix reuse.
- `llama_jni.cpp`: Attaches/detaches threads when needed and invokes the Java callback safely from native code.

Key responsibilities:
- Serialize all `generate` calls to one llama context.
- Allow `cancel` from any thread.
- Propagate errors via thread-local storage read by Kotlin.
- Ensure callbacks are safe even if invoked off the expected thread.

**Section sources**
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.android.kt:23-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L81)
- [LlamaNative.ios.kt:34-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L119)
- [bonsai_bridge.cpp:31-359](file://native/bridge/bonsai_bridge.cpp#L31-L359)
- [llama_jni.cpp:22-49](file://native/jni/llama_jni.cpp#L22-L49)

## Architecture Overview
The engine enforces a strict execution contract:
- One permit limits concurrent access to the native context.
- Generation is synchronous from the perspective of the serialized dispatcher but emits batches through a callback.
- Cancellation is an atomic flag checked at prefill and sampling boundaries.
- Errors are stored per-thread in native code and read by Kotlin after the call returns.

```mermaid
sequenceDiagram
participant UI as "UI / Domain Code"
participant Engine as "LlamaLlmEngine"
participant Dispatcher as "limitedParallelism(1)"
participant Bridge as "LlamaNative (Android/iOS)"
participant Native as "bonsai_generate"
participant Session as "Session + cancel flag"
participant Callback as "bonsai_batch_cb"
UI->>Engine : streamTurn(history, params)
Engine->>Dispatcher : withContext(inferenceDispatcher)
Dispatcher->>Bridge : generate(handle, prompt, params, onBatch)
Bridge->>Native : bonsai_generate(...)
Native->>Session : lock(mu), reset cancel
loop until max_tokens or stop/EOT
Native->>Session : check cancel flag
Native->>Native : sample + llama_decode
Native->>Callback : emit UTF-8 batch
Callback-->>Bridge : onBatch(text)
Bridge-->>Engine : GenEvent.Chunk
end
Native-->>Bridge : generated count or -1
Bridge-->>Engine : Done or Error(lastError)
Engine-->>UI : Flow events
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [llama_jni.cpp:100-137](file://native/jni/llama_jni.cpp#L100-L137)

## Detailed Component Analysis

### Serialization: Exactly One Inference Call
- A single-permit `CoroutineDispatcher` ensures only one `generate` runs against a given context at a time.
- Loading and unloading are protected by a separate `loadMutex`, preventing concurrent load/unload races.
- The native `Session` holds a `std::mutex` guarding template rendering and generation entry points.

```mermaid
flowchart TD
Start(["streamTurn"]) --> CheckHandle{"handle != 0?"}
CheckHandle --> |No| SendError["Send GenEvent.Error('no model loaded')"]
CheckHandle --> |Yes| LaunchJob["launch job"]
LaunchJob --> WithCtx["withContext(inferenceDispatcher)"]
WithCtx --> ApplyTemplate["applyTemplate(...)"]
ApplyTemplate --> BuildParams["Build NativeGenParams"]
BuildParams --> Generate["LlamaNative.generate(...)"]
Generate --> ReturnOrError{"result < 0?"}
ReturnOrError --> |Yes| LastErr["Send GenEvent.Error(lastError)"]
ReturnOrError --> |No| Done["Send GenEvent.Done"]
SendError --> Close(["close Flow"])
Done --> Close
LastErr --> Close
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

**Section sources**
- [LlamaLlmEngine.kt:28-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L28-L59)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [bonsai_bridge.cpp:178-194](file://native/bridge/bonsai_bridge.cpp#L178-L194)
- [bonsai_bridge.cpp:210-220](file://native/bridge/bonsai_bridge.cpp#L210-L220)

### Cancellation Mechanism and Streaming Abort
- `bonsai_cancel` sets an atomic boolean inside the session.
- `bonsai_generate` checks this flag before prefill chunks and at the start of each sampling iteration.
- On cancellation, pending bytes are flushed once, then the function returns early.
- Kotlin’s `awaitClose` flips a local flag, calls `LlamaNative.cancel`, and cancels the job.

```mermaid
sequenceDiagram
participant Caller as "Caller Thread"
participant Engine as "LlamaLlmEngine"
participant Bridge as "LlamaNative"
participant Native as "bonsai_cancel"
participant Session as "Session.cancel"
Caller->>Engine : cancel()
Engine->>Bridge : cancel(handle)
Bridge->>Native : bonsai_cancel(handle)
Native->>Session : cancel.store(true)
Note over Session : Flag visible to running generate()
```

**Diagram sources**
- [LlamaLlmEngine.kt:106-118](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L106-L118)
- [LlamaNative.android.kt:55-57](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L55-L57)
- [LlamaNative.ios.kt:101-103](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L101-L103)
- [bonsai_bridge.cpp:200-204](file://native/bridge/bonsai_bridge.cpp#L200-L204)
- [bonsai_bridge.cpp:257-261](file://native/bridge/bonsai_bridge.cpp#L257-L261)
- [bonsai_bridge.cpp:312-316](file://native/bridge/bonsai_bridge.cpp#L312-L316)

**Section sources**
- [LlamaLlmEngine.kt:106-118](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L106-L118)
- [bonsai_bridge.cpp:200-204](file://native/bridge/bonsai_bridge.cpp#L200-L204)
- [bonsai_bridge.cpp:257-261](file://native/bridge/bonsai_bridge.cpp#L257-L261)
- [bonsai_bridge.cpp:312-316](file://native/bridge/bonsai_bridge.cpp#L312-L316)

### Thread-Local Error Storage and Propagation
- Native code stores the most recent error message in a `thread_local std::string`.
- `bonsai_last_error()` returns a pointer to that string.
- Kotlin reads the error after a failed native call or when returning a negative result.

```mermaid
flowchart TD
NStart(["Native call fails"]) --> SetErr["set_error(message)"]
SetErr --> TLErr["g_last_error = message"]
TLErr --> ReturnNeg["Return -1"]
ReturnNeg --> KRead["Kotlin: lastError()"]
KRead --> ReadTLErr["bonsai_last_error()"]
ReadTLErr --> EmitErr["Emit GenEvent.Error(message)"]
```

**Diagram sources**
- [bonsai_bridge.cpp:31-35](file://native/bridge/bonsai_bridge.cpp#L31-L35)
- [bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)
- [LlamaNative.android.kt:63-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L63-L63)
- [LlamaNative.ios.kt:109-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L109-L109)

**Section sources**
- [bonsai_bridge.cpp:31-35](file://native/bridge/bonsai_bridge.cpp#L31-L35)
- [bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)
- [LlamaNative.android.kt:63-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L63-L63)
- [LlamaNative.ios.kt:109-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L109-L109)

### Callback Threading Model: Safe Communication from Native to Kotlin
- On Android, `batch_cb` may be called from a different thread than the one that invoked `generate`. It obtains a fresh `JNIEnv`, attaches the current thread if needed, scopes local references, copies bytes, and invokes the Java method.
- On iOS, the cinterop callback receives a heap box containing the Kotlin lambda and invokes it directly. Because `bonsai_generate` is synchronous and runs on the serialized dispatcher, the callback executes within that context.

```mermaid
sequenceDiagram
participant Native as "bonsai_generate"
participant JNI as "batch_cb"
participant JVM as "JavaVM"
participant Java as "GenerateCallback.onBatch"
participant Bridge as "LlamaNative.generate"
participant Engine as "LlamaLlmEngine"
Native->>JNI : batch_cb(user, utf8, len)
JNI->>JVM : GetEnv / AttachCurrentThread
JNI->>JNI : PushLocalFrame
JNI->>JNI : NewByteArray + SetByteArrayRegion
JNI->>Java : CallVoidMethod(onBatch)
Java-->>Bridge : String(bytes)
Bridge-->>Engine : trySend(GenEvent.Chunk)
JNI->>JNI : PopLocalFrame
JNI->>JVM : DetachCurrentThread (if attached)
```

**Diagram sources**
- [llama_jni.cpp:22-49](file://native/jni/llama_jni.cpp#L22-L49)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)
- [LlamaLlmEngine.kt:92-94](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L92-L94)

**Section sources**
- [llama_jni.cpp:22-49](file://native/jni/llama_jni.cpp#L22-L49)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)

### Exception Handling Across the Native Boundary
- Native failures set an error message and return `-1`.
- Kotlin converts these into `GenEvent.Error` messages.
- Exceptions thrown during template application or parameter building are caught and surfaced as `GenEvent.Error`.
- Load failures throw `LlmException` with the last error message.

```mermaid
flowchart TD
A["Native call"] --> B{"Result >= 0?"}
B --> |Yes| C["Continue flow"]
B --> |No| D["Read lastError()"]
D --> E["Emit GenEvent.Error"]
F["Template/params build"] --> G{"Throws?"}
G --> |Yes| H["Catch -> GenEvent.Error"]
G --> |No| I["Proceed"]
J["Load model"] --> K{"handle == 0?"}
K --> |Yes| L["Throw LlmException(lastError)"]
K --> |No| M["Store handle"]
```

**Diagram sources**
- [LlamaLlmEngine.kt:53-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L53-L55)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)
- [bonsai_bridge.cpp:210-219](file://native/bridge/bonsai_bridge.cpp#L210-L219)
- [bonsai_bridge.cpp:223-245](file://native/bridge/bonsai_bridge.cpp#L223-L245)
- [bonsai_bridge.cpp:321-325](file://native/bridge/bonsai_bridge.cpp#L321-L325)

**Section sources**
- [LlamaLlmEngine.kt:53-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L53-L55)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)
- [bonsai_bridge.cpp:210-219](file://native/bridge/bonsai_bridge.cpp#L210-L219)
- [bonsai_bridge.cpp:223-245](file://native/bridge/bonsai_bridge.cpp#L223-L245)
- [bonsai_bridge.cpp:321-325](file://native/bridge/bonsai_bridge.cpp#L321-L325)

### Data Structures and State
- `Session` holds the model, context, vocabulary, cancellation flag, mutex, and exact token list for KV prefix reuse.
- `bonsai_gen_params` carries sampler settings and stop tags.
- Kotlin `GenEvent` represents streamed output, completion, and errors.

```mermaid
classDiagram
class Session {
+model
+ctx
+vocab
+atomic~bool~ cancel
+mutex mu
+vector~llama_token~ kv_tokens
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
class GenEvent {
<<interface>>
}
class Chunk {
+text
}
class Done
class Error {
+message
}
Session --> bonsai_gen_params : "uses"
GenEvent <|.. Chunk
GenEvent <|.. Done
GenEvent <|.. Error
```

**Diagram sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.h:14-25](file://native/bridge/bonsai_bridge.h#L14-L25)
- [LlmEngine.kt:21-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L21-L26)

**Section sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.h:14-25](file://native/bridge/bonsai_bridge.h#L14-L25)
- [LlmEngine.kt:21-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L21-L26)

## Dependency Analysis
- `LlamaLlmEngine` depends on `LlmEngine` interface and `LlamaNative` platform actuals.
- Android path: `LlamaNative.android.kt` → JNI methods → `llama_jni.cpp` → `bonsai_*` functions.
- iOS path: `LlamaNative.ios.kt` → cinterop bindings → `bonsai_*` functions.
- `bonsai_bridge.cpp` depends on llama.cpp headers and provides the stable ABI consumed by both platforms.

```mermaid
graph LR
LLM["LlamaLlmEngine.kt"] --> IF["LlmEngine.kt"]
LLM --> AND["LlamaNative.android.kt"]
LLM --> IOS["LlamaNative.ios.kt"]
AND --> JNI["llama_jni.cpp"]
IOS --> CABI["bonsai_bridge.h"]
JNI --> CABI
CABI --> IMP["bonsai_bridge.cpp"]
IMP --> LLAMA["llama.cpp"]
```

**Diagram sources**
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

## Performance Considerations
- Single-permit serialization avoids concurrent decode on the same context, which is not thread-safe and would otherwise cause undefined behavior.
- KV prefix reuse reduces redundant computation when prompts extend previous turns.
- Batching emits ~8 tokens or every ~25 ms, whichever comes first, balancing latency and throughput.
- Kotlin-side `conflate()` coalesces rapid emissions for smoother UI frames without dropping the latest chunk.
- Avoid nested launches inside the serialized block; the code comments explicitly warn about deadlocks with `limitedParallelism(1)`.
- Keep stop tag scanning linear in accumulated text; it is cheap relative to decoding cost.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common thread-related issues and remedies:
- Deadlock on generation: ensure no nested launch inside the serialized `withContext(inferenceDispatcher)` block.
- Callback crashes on Android: verify `GetEnv`/`AttachCurrentThread` paths and local frame scoping in the JNI callback.
- Stale or missing error messages: always read `lastError()` immediately after a negative result; do not assume it persists across unrelated calls.
- Cancellation not taking effect: confirm `cancel()` is called while a generation is active and that the caller does not hold the load mutex.
- Memory leaks on iOS: ensure the heap box holding the Kotlin callback is freed in the `finally` block after `bonsai_generate` returns.

Practical checks:
- Validate that `isLoaded` is true before streaming.
- Confirm `stopTags` are trimmed correctly by the Kotlin layer if partial delimiters were emitted.
- Use logs around `trySend` to trace event ordering and conflation behavior.

**Section sources**
- [LlamaLlmEngine.kt:90-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L90-L111)
- [llama_jni.cpp:22-49](file://native/jni/llama_jni.cpp#L22-L49)
- [LlamaNative.ios.kt:82-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L82-L99)
- [bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)

## Conclusion
The LlamaLlmEngine wrapper establishes a robust thread-safety contract:
- Exactly one inference call at a time via a single-permit dispatcher.
- Atomic cancellation checked at natural boundaries for responsive aborts.
- Thread-local error storage bridged back to Kotlin as structured events.
- Safe callback invocation from native code to Kotlin, with proper JNIEnv handling on Android and heap-boxed lambdas on iOS.
These patterns keep llama.cpp usage correct under concurrency, provide predictable streaming behavior, and make errors observable to higher layers.

[No sources needed since this section summarizes without analyzing specific files]