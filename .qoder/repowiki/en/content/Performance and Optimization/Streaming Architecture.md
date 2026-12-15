# Streaming Architecture

<cite>
**Referenced Files in This Document**
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [StreamPartitioner.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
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
This document explains the streaming architecture that powers real-time token generation and delivery from native inference to the UI. It focuses on:
- Coroutine-based streaming using `Flow<GenEvent>` for backpressure-aware delivery.
- Stream partitioning that separates thinking traces from final answers via `StreamPartitioner`.
- Backpressure handling, buffering strategies, chunk sizing, and memory-efficient concatenation.
- Error handling for interrupted streams, RAG augmentation failures, and native inference errors.
- Performance considerations including allocation minimization, efficient data structures, and split detection optimization.

The native inference layer is a third-party dependency (stock llama.cpp), with a narrow C ABI boundary defined by `bonsai_bridge.h`. The Kotlin side never exposes native types; it uses `LlmEngine` as the seam.

## Project Structure
Streaming touches several layers:
- Engine abstraction and events: `engine/LlmEngine.kt`, `engine/LlamaLlmEngine.kt`
- Native bridge: `bridge/LlamaNative.kt`, platform actual `bridge/LlamaNative.android.kt`, JNI wrapper `jni/llama_jni.cpp`, C ABI `bridge/bonsai_bridge.h`
- Partitioning and reasoning levels: `thinking/StreamPartitioner.kt`, `thinking/ReasoningLevel.kt`
- Orchestration and UI state: `chat/ChatViewModel.kt`
- Optional RAG augmentation: `search/RagAugmentor.kt`
- Dependency pin policy: `native/PIN.md`

```mermaid
graph TB
UI["UI State<br/>StateFlow"] --> VM["ChatViewModel"]
VM --> ENG["LlmEngine<br/>streamTurn()"]
ENG --> NAT["LlamaNative<br/>generate()"]
NAT --> JNI["JNI Wrapper<br/>llama_jni.cpp"]
JNI --> ABI["C ABI<br/>bonsai_bridge.h"]
ABI --> NAI["Native Inference<br/>llama.cpp"]
VM --> PART["StreamPartitioner"]
VM --> RAG["RagAugmentor"]
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [llama_jni.cpp:100-137](file://native/jni/llama_jni.cpp#L100-L137)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [StreamPartitioner.kt:14-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L137)
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [StreamPartitioner.kt:1-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L138)
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

## Core Components
- `LlmEngine` defines the contract: load, stream, cancel, unload, and typed events (`GenEvent.Chunk`, `Done`, `Error`).
- `LlamaLlmEngine` implements the contract over the native bridge, serializing access to the native context and emitting `Flow<GenEvent>`.
- `LlamaNative` is the expect/actual bridge to platform-specific code; Android uses JNI.
- `StreamPartitioner` splits raw tokens into thinking and answer segments based on delimiters.
- `ReasoningLevel` configures budgets, wall-clock caps, sampling parameters, and stop tags.
- `ChatViewModel` orchestrates RAG augmentation, engine streaming, partitioning, timeout, persistence, and UI state updates.
- `RagAugmentor` performs search, fetch, chunking, BM25 ranking, and bounded context assembly.

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [StreamPartitioner.kt:1-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L138)
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)

## Architecture Overview
The streaming pipeline runs end-to-end as follows:
- `ChatViewModel.send` prepares conversation history, optional RAG augmentation, and reasoning level settings.
- `ChatViewModel.runTurn` lazily loads the model if needed, then calls `engine.streamTurn(history, params)` which returns a `Flow<GenEvent>`.
- Each `Chunk` is fed to `StreamPartitioner.push`, which updates both `streamingThinking` and `streamingAnswer` in UI state.
- A wall-clock timeout wraps collection; on completion or error, results are persisted and UI settles.
- Native inference runs on a single-threaded dispatcher; batches arrive already coalesced (~8 tokens / 25 ms) and are conflated once more for smooth UI frames.

```mermaid
sequenceDiagram
participant UI as "UI"
participant VM as "ChatViewModel"
participant ENG as "LlamaLlmEngine"
participant NAT as "LlamaNative"
participant JNI as "JNI Wrapper"
participant ABI as "C ABI"
participant NAI as "Native Inference"
UI->>VM : send(text)
VM->>VM : build system prompt + history
VM->>ENG : streamTurn(history, params)
ENG->>NAT : generate(handle, prompt, params, onBatch)
NAT->>JNI : nativeGenerate(...)
JNI->>ABI : bonsai_generate(...)
ABI->>NAI : decode loop
NAI-->>ABI : batch_cb(utf8,len)
ABI-->>JNI : batch_cb
JNI-->>NAT : onBatch(bytes)
NAT-->>ENG : GenEvent.Chunk
ENG-->>VM : Flow<GenEvent>
VM->>VM : partitioner.push(chunk)
VM->>UI : update streamingThinking/streamingAnswer
alt Done/Error/Timeout
VM->>VM : persist assistant message
VM->>UI : settle state
end
```

**Diagram sources**
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [llama_jni.cpp:100-137](file://native/jni/llama_jni.cpp#L100-L137)
- [bonsai_bridge.h:45-56](file://native/bridge/bonsai_bridge.h#L45-L56)

## Detailed Component Analysis

### LlmEngine and LlamaLlmEngine
Responsibilities:
- Define typed streaming events and turn parameters.
- Serialize native context access with a single-dispatcher coroutine scope.
- Convert history to template prompt, map sampling parameters, emit chunks, and finalize with `Done` or `Error`.
- Support cancellation from any thread via `cancel()`.

Key behaviors:
- Exactly one inference dispatcher prevents concurrent decode on the native context.
- Batches are emitted as `GenEvent.Chunk`; the flow is `.conflate()` so only the latest chunk per collector tick reaches the UI.
- Errors propagate through `GenEvent.Error`; `lastError()` is used when native returns a negative result.

```mermaid
classDiagram
class LlmEngine {
+isLoaded : Boolean
+loadModel(modelPath, config)
+streamTurn(history, params) Flow~GenEvent~
+cancel()
+unload()
}
class GenEvent {
<<interface>>
}
class Chunk {
+text : String
}
class Done {
}
class Error {
+message : String
}
class LlamaLlmEngine {
-inferenceDispatcher
-loadMutex
-handle
+streamTurn(history, params) Flow~GenEvent~
+cancel()
+unload()
}
LlmEngine <|.. LlamaLlmEngine
GenEvent <|-- Chunk
GenEvent <|-- Done
GenEvent <|-- Error
```

**Diagram sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)

### Native Bridge and JNI Layer
Responsibilities:
- Provide a stable Kotlin `expect object LlamaNative` with synchronous methods.
- Android actual converts byte arrays to UTF-8 strings and forwards to JNI.
- JNI wrapper registers natives eagerly and invokes `bonsai_*` functions.
- C ABI defines parameter structs, batch callback, and lifecycle functions.

Key behaviors:
- `batch_cb` attaches/detaches threads as needed, manages local frames, and calls the Kotlin callback.
- `bonsai_generate` returns token count or -1 on error; cancellation is supported via `bonsai_cancel`.
- The C ABI is intentionally minimal to allow swapping stock vs fork builds without Kotlin changes.

```mermaid
flowchart TD
Start(["Kotlin call generate"]) --> NAT["LlamaNative.generate(...)"]
NAT --> JNI["nativeGenerate(...)"]
JNI --> ABI["bonsai_generate(params, cb)"]
ABI --> NAI["Native decode loop"]
NAI -- "batch_cb(utf8,len)" --> JNI
JNI -- "onBatch(bytes)" --> NAT
NAT -- "UTF-8 String" --> ENG["LlamaLlmEngine.onBatch -> GenEvent.Chunk"]
ENG --> Flow["Flow<GenEvent>"]
```

**Diagram sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [llama_jni.cpp:100-137](file://native/jni/llama_jni.cpp#L100-L137)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

### StreamPartitioner: Thinking vs Answer Splitting
Responsibilities:
- Maintain an internal buffer and compute delta updates for thinking and answer text.
- Detect delimiter boundaries to transition from thinking to answer.
- Hide partial delimiter fragments to avoid flashing incomplete markers in the UI.
- Provide `finish()` for final trimmed pairs.

Algorithm highlights:
- Delimiter list includes close/open markers and turn boundaries.
- On each push, append to buffer, find earliest delimiter while still thinking, set answer start index, and compute deltas relative to last values.
- `hidePartialDelimiter` trims tail fragments that match prefix of any delimiter.
- `trimAnswer` cuts at next delimiter inside answer zone.

```mermaid
flowchart TD
Enter(["push(chunk)"]) --> Append["Append chunk to buffer"]
Append --> Check{"thinkingEnabled && answerStart < 0?"}
Check --> |Yes| Find["firstDelimiter()"]
Find --> Found{"delimiter found?"}
Found --> |Yes| SetIdx["Set delimiterStart and answerStart"]
Found --> |No| KeepIdx["Keep current indices"]
SetIdx --> Compute["Compute currentThinking/currentAnswer"]
KeepIdx --> Compute
Compute --> Delta["Compute delta vs lastThinking/lastAnswer"]
Delta --> Update["Update lastThinking/lastAnswer"]
Update --> Exit(["Return Delta"])
```

**Diagram sources**
- [StreamPartitioner.kt:40-58](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L40-L58)
- [StreamPartitioner.kt:60-71](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L60-L71)
- [StreamPartitioner.kt:73-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L73-L117)

**Section sources**
- [StreamPartitioner.kt:1-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L138)

### ReasoningLevel and Turn Parameters
Responsibilities:
- Configure whether thinking is enabled, token budgets, wall-clock cap, and MTP draft settings.
- Map to `TurnParams` with sampling knobs and stop tags aligned with partitioner delimiters.

Key behaviors:
- QUICK disables thinking; STANDARD/EXTENDED/DEEP enable it with increasing budgets and longer timeouts.
- Stop tags include close/open markers and turn boundaries to ensure clean splitting.

**Section sources**
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)

### ChatViewModel Orchestration
Responsibilities:
- Manage conversation state, settings, and RAG augmentation.
- Build system prompt with optional RAG context and thinking markers.
- Stream tokens, partition them, update UI state, enforce timeout, and persist results.

Key behaviors:
- Lazy model loading with fallback error display.
- RAG augmentation failure degrades gracefully; notice shown to user.
- Wall-clock timeout wraps collection; errors surfaced via `GenEvent.Error` or timeout exception.
- Final assistant message includes answer, thinking trace, sources, reasoning level, timestamp, and error if any.

```mermaid
flowchart TD
Send(["send(text)"]) --> Prepare["Prepare conversation + settings"]
Prepare --> Load{"Model loaded?"}
Load --> |No| Ensure["ensureModelLoaded()"]
Ensure --> Loaded{"Loaded?"}
Loaded --> |No| ShowErr["Show error, return"]
Loaded --> |Yes| Augment["Optional RAG augment()"]
Augment --> BuildPrompt["Build system prompt + history"]
BuildPrompt --> Stream["engine.streamTurn(history, params)"]
Stream --> Collect["collect { event }"]
Collect --> Chunk{"GenEvent.Chunk?"}
Chunk --> |Yes| Partition["partitioner.push(event.text)"]
Partition --> Update["Update streamingThinking/streamingAnswer"]
Update --> Collect
Chunk --> |No| Done{"GenEvent.Done/Error?"}
Done --> |Done| Finish["partitioner.finish()"]
Done --> |Error| PersistErr["Persist error"]
Finish --> Persist["Persist assistant message"]
PersistErr --> Persist
Persist --> Settle["Settle UI state"]
```

**Diagram sources**
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)

**Section sources**
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)

### RagAugmentor: Search and Context Assembly
Responsibilities:
- Search provider integration, page fetching, chunking, BM25 ranking, and bounded context assembly.
- Failures degrade to snippets-only or empty context with a notice.

Key behaviors:
- Parallel page fetches with per-page timeout; null results ignored.
- If all pages fail, fall back to snippets.
- `buildContext` packs ranked chunks until character cap; truncates first chunk if it alone exceeds cap.
- Returns augmented block with inline citation instructions and source list.

**Section sources**
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)

## Dependency Analysis
High-level dependencies:
- `ChatViewModel` depends on `LlmEngine`, `ChatRepository`, `SettingsStore`, `RagAugmentor`, and `StreamPartitioner`.
- `LlamaLlmEngine` depends on `LlamaNative` and emits `GenEvent`.
- `LlamaNative` (Android) depends on JNI wrapper and C ABI.
- JNI wrapper depends on `bonsai_bridge.h` and llama.cpp internals.
- `StreamPartitioner` depends on `CotTags` from `ReasoningLevel`.

```mermaid
graph LR
VM["ChatViewModel"] --> ENG["LlmEngine"]
VM --> PART["StreamPartitioner"]
VM --> RAG["RagAugmentor"]
ENG --> NAT["LlamaNative"]
NAT --> JNI["JNI Wrapper"]
JNI --> ABI["bonsai_bridge.h"]
PART --> TAGS["CotTags"]
```

**Diagram sources**
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [StreamPartitioner.kt:1-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L138)
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)

**Section sources**
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [StreamPartitioner.kt:1-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L138)
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)

## Performance Considerations
- Single-threaded inference: `LlamaLlmEngine` uses a limited parallelism(1) dispatcher to serialize access to the native context, preventing concurrent decode and avoiding deadlocks.
- Batch coalescing: Native batches are ~8 tokens / 25 ms; Kotlin-side `.conflate()` ensures only the newest chunk per collector tick reaches the UI, smoothing frames.
- Memory efficiency:
  - `StreamPartitioner` maintains a single `StringBuilder` and computes deltas against previous values to minimize allocations.
  - `RagAugmentor.buildContext` uses a `StringBuilder` and a `LinkedHashSet` for deduplicated sources; chunks are capped by character budget.
  - JNI layer reuses local frames and releases string chars promptly to avoid leaks.
- Token accumulation:
  - `StreamPartitioner` recomputes full thinking/answer strings per chunk but leverages substring and prefix checks to emit minimal deltas.
  - `trimAnswer` scans for next delimiter to bound answer length.
- Split detection optimization:
  - Delimiter scanning is linear over accumulated buffer; chunk sizes are small relative to buffer size, making rescans negligible.
  - Partial delimiter hiding avoids extra passes beyond necessary suffix checks.
- RAG performance:
  - BM25 ranking is implemented in pure Kotlin with HashMaps for term frequency and document frequency; no external model cost.
  - Page fetches run concurrently with per-page timeout; fallback to snippets keeps latency bounded.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and handling:
- Model not loaded:
  - `LlamaLlmEngine.streamTurn` emits `GenEvent.Error("no model loaded")` and closes the flow.
  - `ChatViewModel.runTurn` attempts lazy load and shows an error toast if it fails.
- Native inference errors:
  - Negative return from `bonsai_generate` triggers `GenEvent.Error(LlamaNative.lastError())`.
  - Exceptions during generation are caught and converted to `GenEvent.Error`.
- Interruption/cancellation:
  - `awaitClose` sets a flag and calls `LlamaNative.cancel(h)`; `cancelled` prevents error emission on normal abort.
  - `ChatViewModel.stopGeneration` cancels the engine and the turn job.
- RAG augmentation failures:
  - Empty hits return a notice; network fetch failures fall back to snippets; unreadable content returns a notice.
  - `ChatViewModel` surfaces `searchNotice` in UI state.
- Timeout:
  - `withTimeout(level.wallClockSeconds * 1_000L)` wraps collection; timeout sets an error and persists partial results.

**Section sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)

## Conclusion
The streaming architecture cleanly separates concerns:
- `LlmEngine` abstracts native inference behind typed events and a single-threaded dispatcher.
- `StreamPartitioner` provides deterministic, low-allocation splitting of thinking and answer segments.
- `ChatViewModel` orchestrates augmentation, streaming, partitioning, timeout, and persistence with robust error handling.
- The narrow C ABI and JNI wrapper ensure platform stability and enable safe swaps between stock and fork builds per the dependency pin policy.

This design delivers responsive UI updates under backpressure, graceful degradation when RAG or native inference fails, and efficient memory usage suitable for on-device constraints.

[No sources needed since this section summarizes without analyzing specific files]