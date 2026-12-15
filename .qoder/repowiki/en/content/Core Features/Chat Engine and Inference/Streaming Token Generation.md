# Streaming Token Generation

<cite>
**Referenced Files in This Document**
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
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
This document explains the streaming token generation architecture built on Kotlin Flow. It focuses on how a single-turn conversation is streamed from native inference to the UI with backpressure, cancellation, and frame coalescing. The key elements are:
- A sealed event hierarchy for token chunks, completion, and errors.
- A callbackFlow-backed stream that bridges synchronous native calls into a reactive Flow.
- Sampling parameter mapping from application TurnParams to NativeGenParams.
- Prompt template rendering and conversation history marshalling to native code.
- Conflation for UI frame coalescing where the newest chunk wins per collector tick.
- Proper consumption patterns, error handling, and cancellation semantics.

## Project Structure
The streaming pipeline spans three layers:
- Engine layer: defines the public LlmEngine interface, GenEvent types, and TurnParams.
- Implementation layer: LlamaLlmEngine builds the Flow, maps parameters, applies templates, and invokes the native bridge.
- Bridge layer: platform-specific LlamaNative implementations call into the shared C ABI (Android via JNI, iOS via cinterop).

```mermaid
graph TB
subgraph "Kotlin Shared"
LLM["LlmEngine<br/>interface + GenEvent + TurnParams"]
IMPL["LlamaLlmEngine<br/>callbackFlow + conflate"]
VIEW["ChatViewModel<br/>collects Flow"]
end
subgraph "Bridge"
NATIVE["LlamaNative<br/>expect object"]
ANDROID["LlamaNative.android<br/>JNI"]
IOS["LlamaNative.ios<br/>cinterop"]
end
subgraph "Native"
CABI["bonsai_* C ABI"]
LLAMA["llama.cpp (vendored)"]
end
VIEW --> LLM
VIEW --> IMPL
IMPL --> NATIVE
NATIVE --> ANDROID
NATIVE --> IOS
ANDROID --> CABI
IOS --> CABI
CABI --> LLAMA
```

**Diagram sources**
- [LlmEngine.kt:21-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L21-L60)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:32-110](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L32-L110)

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)

## Core Components
- GenEvent: Sealed interface representing streamed events:
  - Chunk(text): partial token text emitted by the engine.
  - Done: successful completion signal.
  - Error(message): failure state with a human-readable message.
- TurnParams: Application-level sampling configuration including temperature, topP, topK, minP, presence penalty, repeat penalty, repeatLastN, maxTokens, and stopTags.
- LlmEngine: Public seam exposing loadModel, streamTurn, cancel, unload, and isLoaded.
- LlamaLlmEngine: Concrete implementation that creates a Flow using callbackFlow, serializes access to the native context, maps TurnParams to NativeGenParams, applies the chat template, and emits GenEvent values.
- LlamaNative: Platform-agnostic expect object defining load, applyTemplate, generate, cancel, unload, and lastError. Actuals on Android and iOS wrap the shared C ABI.

Key responsibilities:
- Backpressure: callbackFlow buffers until consumed; conflate() coalesces rapid emissions so the UI receives at most one update per collector tick.
- Threading: all native calls run on a single-inference dispatcher to avoid concurrent decode.
- Cancellation: awaitClose cancels the native handle and the internal job when the Flow is cancelled or closed.

**Section sources**
- [LlmEngine.kt:21-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L21-L60)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:9-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L9-L51)

## Architecture Overview
The streaming flow starts in the ViewModel, which collects a Flow produced by LlamaLlmEngine.streamTurn. The engine:
- Validates model availability.
- Marshals conversation history into role/content lists.
- Applies the embedded chat template to produce a prompt string.
- Maps TurnParams to NativeGenParams.
- Calls the native generate function, which invokes a batch callback as tokens are produced.
- Emits GenEvent.Chunk for each batch, then either GenEvent.Error or GenEvent.Done.
- Conflates emissions before delivering them to the collector.

```mermaid
sequenceDiagram
participant VM as "ChatViewModel"
participant ENG as "LlamaLlmEngine"
participant BR as "LlamaNative"
participant NAT as "Native Layer"
VM->>ENG : streamTurn(history, params)
ENG->>ENG : validate handle != 0
ENG->>ENG : map roles + contents
ENG->>BR : applyTemplate(handle, roles, contents, addGenPrompt=true)
BR-->>ENG : prompt string
ENG->>ENG : map TurnParams -> NativeGenParams
ENG->>BR : generate(prompt, params, onBatch)
loop token batches
NAT-->>BR : UTF-8 batch
BR-->>ENG : onBatch(chunk)
ENG-->>VM : GenEvent.Chunk(chunk)
end
alt success
ENG-->>VM : GenEvent.Done
else failure
ENG-->>VM : GenEvent.Error(message)
end
Note over VM,ENG : .conflate() ensures newest chunk per collector tick
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)

## Detailed Component Analysis

### GenEvent Sealed Hierarchy
GenEvent models the lifecycle of a streaming turn:
- Chunk(text): incremental token text delivered in batches.
- Done: terminal success marker.
- Error(message): terminal failure marker with details.

Consumers should handle all branches and treat Done as cleanup. Errors may occur after some Chunks have already been emitted.

```mermaid
classDiagram
class GenEvent {
<<sealed>>
}
class Chunk {
+text : String
}
class Done {
}
class Error {
+message : String
}
GenEvent <|-- Chunk
GenEvent <|-- Done
GenEvent <|-- Error
```

**Diagram sources**
- [LlmEngine.kt:21-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L21-L26)

**Section sources**
- [LlmEngine.kt:21-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L21-L26)

### streamTurn() Implementation and Backpressure
streamTurn returns a Flow<GenEvent> created with callbackFlow:
- Early exit if no model is loaded, emitting an Error and closing the Flow.
- Launches a coroutine that runs on a single-inference dispatcher to serialize native calls.
- Marshals history into roles and contents, applies the template, and maps TurnParams to NativeGenParams.
- Invokes LlamaNative.generate with a batch callback that emits GenEvent.Chunk.
- On return, emits GenEvent.Error if the native result indicates failure, otherwise GenEvent.Done.
- Wraps everything in try/catch to emit a final Error on unexpected exceptions.
- Uses awaitClose to set a cancellation flag, call LlamaNative.cancel, and cancel the internal job.
- Chains .conflate() to coalesce rapid emissions so the UI receives the newest chunk per collector tick.

```mermaid
flowchart TD
Start(["Enter streamTurn"]) --> CheckHandle{"handle == 0?"}
CheckHandle --> |Yes| SendErr["trySend(GenEvent.Error('no model loaded'))"]
SendErr --> Close["close(null)"]
Close --> End(["Exit"])
CheckHandle --> |No| Launch["launch { run on inferenceDispatcher }"]
Launch --> MapHistory["Map history to roles + contents"]
MapHistory --> ApplyTpl["applyTemplate(handle, roles, contents, addGenPrompt=true)"]
ApplyTpl --> MapParams["Map TurnParams -> NativeGenParams"]
MapParams --> Generate["LlamaNative.generate(prompt, params, onBatch)"]
Generate --> BatchLoop{"onBatch(chunk)"}
BatchLoop --> |Yes| EmitChunk["trySend(GenEvent.Chunk(chunk))"]
EmitChunk --> BatchLoop
BatchLoop --> |No| ReturnCode{"return code < 0?"}
ReturnCode --> |Yes| SendErr2["trySend(GenEvent.Error(lastError()))"]
ReturnCode --> |No| SendDone["trySend(GenEvent.Done)"]
SendErr2 --> Close2["close(null)"]
SendDone --> Close2
Close2 --> End
Launch --> Catch["catch Throwable"]
Catch --> SendErr3["trySend(GenEvent.Error(t.message ?: 'inference failure'))"]
SendErr3 --> Close3["close(null)"]
Close3 --> End
subgraph "awaitClose"
CancelFlag["cancelled = true"]
CallCancel["LlamaNative.cancel(handle)"]
CancelJob["job.cancel()"]
end
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

**Section sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

### NativeGenParams Mapping for Sampling Parameters
TurnParams are mapped directly to NativeGenParams before calling generate:
- temperature -> temp
- topP -> topP
- topK -> topK
- minP -> minP
- presencePenalty -> presencePenalty
- repeatPenalty -> repeatPenalty
- repeatLastN -> repeatLastN
- maxTokens -> maxTokens
- stopTags -> stopTags

These values mirror the reference Bonsai sampling documented in the model card. The native layer passes these fields through to the C ABI, which forwards them to llama.cpp.

```mermaid
flowchart LR
TP["TurnParams"] --> NGP["NativeGenParams"]
TP -.temp.-> NGP
TP -.topP.-> NGP
TP -.topK.-> NGP
TP -.minP.-> NGP
TP -.presencePenalty.-> NGP
TP -.repeatPenalty.-> NGP
TP -.repeatLastN.-> NGP
TP -.maxTokens.-> NGP
TP -.stopTags.-> NGP
```

**Diagram sources**
- [LlamaLlmEngine.kt:79-89](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L79-L89)
- [LlamaNative.kt:9-19](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L9-L19)

**Section sources**
- [LlamaLlmEngine.kt:79-89](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L79-L89)
- [LlamaNative.kt:9-19](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L9-L19)

### Prompt Template Application and Conversation History Marshalling
Before generating, the engine:
- Extracts ChatRole.wire values and content strings from EngineMessage list.
- Calls LlamaNative.applyTemplate with roles, contents, and addGenPrompt=true to render the embedded chat template.
- Passes the resulting prompt string to LlamaNative.generate along with NativeGenParams.

On Android, the actual implementation converts arrays and delegates to JNI functions registered in native/jni/llama_jni.cpp. On iOS, it allocates C arrays of CStrings and calls bonsai_apply_template, freeing the returned string afterward.

```mermaid
sequenceDiagram
participant ENG as "LlamaLlmEngine"
participant BR as "LlamaNative"
participant AND as "Android JNI"
participant IOS as "iOS cinterop"
ENG->>BR : applyTemplate(handle, roles, contents, addGenPrompt=true)
alt Android
BR->>AND : nativeApplyTemplate(handle, roles[], contents[], addGenPrompt)
AND-->>BR : String
else iOS
BR->>IOS : bonsai_apply_template(handle, rolePtrs, contentPtrs, n, addGenPrompt)
IOS-->>BR : C string
IOS-->>BR : free string
end
BR-->>ENG : prompt
```

**Diagram sources**
- [LlamaLlmEngine.kt:75-79](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L75-L79)
- [LlamaNative.android.kt:28-36](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L28-L36)
- [LlamaNative.ios.kt:39-54](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L39-L54)

**Section sources**
- [LlamaLlmEngine.kt:75-79](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L75-L79)
- [LlamaNative.android.kt:28-36](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L28-L36)
- [LlamaNative.ios.kt:39-54](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L39-L54)

### Consuming the Flow, Handling Events, and Cancellation Semantics
In ChatViewModel.runTurn:
- Ensures the model is loaded before starting.
- Optionally augments the prompt with search results.
- Builds the system prompt and conversation history, excluding thinking traces to keep prompts small.
- Collects the Flow with a timeout based on reasoning level.
- For GenEvent.Chunk, pushes text into a partitioner and updates streaming UI state.
- For GenEvent.Error, sets the error field in UI state.
- For GenEvent.Done, performs cleanup.
- After collection, persists assistant message and settles UI state.
- stopGeneration calls engine.cancel() and cancels the turn Job.

Cancellation semantics:
- If the collector scope is cancelled (e.g., due to timeout), awaitClose sets cancelled=true, calls LlamaNative.cancel(handle), and cancels the internal job.
- The engine also exposes cancel() for immediate termination from any thread.

```mermaid
sequenceDiagram
participant VM as "ChatViewModel"
participant ENG as "LlamaLlmEngine"
participant NAT as "Native Layer"
VM->>ENG : streamTurn(history, params)
ENG-->>VM : Flow<GenEvent>
loop collect
ENG-->>VM : GenEvent.Chunk(text)
VM->>VM : partitioner.push(text)
VM->>VM : update streamingThinking/streamingAnswer
end
alt Timeout or user stop
VM->>ENG : cancel()
ENG->>NAT : cancel(handle)
ENG-->>VM : close Flow
else Completion
ENG-->>VM : GenEvent.Done
end
VM->>VM : persist assistant message and settle UI
```

**Diagram sources**
- [ChatViewModel.kt:180-239](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L239)
- [LlamaLlmEngine.kt:106-110](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L106-L110)

**Section sources**
- [ChatViewModel.kt:180-239](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L239)
- [LlamaLlmEngine.kt:106-110](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L106-L110)

## Dependency Analysis
The streaming pipeline depends on:
- Engine contract: LlmEngine, GenEvent, TurnParams.
- Implementation: LlamaLlmEngine uses coroutines, Mutex, and limitedParallelism(1) to serialize native access.
- Bridge: LlamaNative expect object abstracts platform differences.
- Platform specifics: Android uses JNI; iOS uses cinterop. Both call the same C ABI.

```mermaid
graph LR
LLM["LlmEngine.kt"] --> IMPL["LlamaLlmEngine.kt"]
IMPL --> BRIDGE["LlamaNative.kt"]
BRIDGE --> AND["LlamaNative.android.kt"]
BRIDGE --> IOS["LlamaNative.ios.kt"]
IMPL --> VM["ChatViewModel.kt"]
```

**Diagram sources**
- [LlmEngine.kt:21-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L21-L60)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:32-110](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L32-L110)
- [ChatViewModel.kt:180-239](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L239)

**Section sources**
- [LlmEngine.kt:21-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L21-L60)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:32-110](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L32-L110)
- [ChatViewModel.kt:180-239](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L239)

## Performance Considerations
- Single inference dispatcher: All native calls run on a dedicated dispatcher with limitedParallelism(1) to prevent concurrent decode on llama contexts.
- Native batching: Batches arrive already coalesced (~8 tokens / 25 ms) from the native side.
- UI frame coalescing: .conflate() ensures only the newest chunk is delivered per collector tick, reducing UI churn.
- Memory pressure: Model loading is lazy and guarded by a mutex; unloading cancels and releases resources safely.
- Timeouts: The consumer wraps collection with a wall-clock timeout to bound generation time.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and remedies:
- No model loaded: streamTurn emits GenEvent.Error("no model loaded") and closes immediately. Ensure loadModel succeeded before sending messages.
- Native failures: If LlamaNative.generate returns a negative code, streamTurn emits GenEvent.Error(LlamaNative.lastError()). Inspect lastError for diagnostics.
- Unexpected exceptions: Any throwable during generation is caught and emitted as GenEvent.Error with a fallback message.
- Cancellation: If the Flow is cancelled (e.g., timeout), awaitClose sets cancelled=true, calls LlamaNative.cancel(handle), and cancels the internal job. Use engine.cancel() for immediate termination.
- Platform availability: On Android, ensure libbonsai is available for the target ABI; otherwise, an IllegalStateException is thrown.

**Section sources**
- [LlamaLlmEngine.kt:66-104](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L66-L104)
- [LlamaNative.android.kt:17-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L17-L21)
- [ChatViewModel.kt:207-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L207-L211)

## Conclusion
The streaming token generation architecture cleanly separates concerns across engine, implementation, and bridge layers. It leverages Kotlin Flow’s callbackFlow for bridging synchronous native callbacks, enforces single-threaded native access, and applies conflation for smooth UI updates. The GenEvent hierarchy provides clear signals for chunks, completion, and errors, while TurnParams map directly to NativeGenParams for consistent sampling behavior. Consumers can rely on predictable cancellation semantics and robust error handling throughout the pipeline.

[No sources needed since this section summarizes without analyzing specific files]