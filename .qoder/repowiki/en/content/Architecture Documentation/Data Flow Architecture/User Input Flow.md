# User Input Flow

<cite>
**Referenced Files in This Document**
- [ChatScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
- [ChatModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [StreamPartitioner.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt)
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

## Introduction
This document explains the complete user input flow from the Compose UI through application layers to native inference and back. It focuses on how a typed message travels from ChatScreen into ChatViewModel, is persisted by ChatRepository, streamed via LlamaLlmEngine through the native bridge into llama.cpp, and returns as real-time tokens using Kotlin Flow with backpressure handling. It also details how thinking traces are extracted from raw token streams and partitioned into thinking and answer sections, plus error handling strategies and thread-safety considerations for coroutine-based asynchronous processing.

## Project Structure
The user input flow spans UI, domain, engine, and native layers:
- UI layer: ChatScreen composes the chat surface, collects ViewModel state, and triggers send() on user action.
- Domain layer: ChatViewModel orchestrates one turn end-to-end, including optional search augmentation, prompt construction, streaming collection, partitioning, persistence, and UI settlement.
- Engine layer: LlamaLlmEngine implements LlmEngine, serializes access to the native context, exposes a Flow of GenEvent, and bridges to platform-specific LlamaNative.
- Native layer: LlamaNative (expect object) maps to Android JNI or iOS cinterop; both call into bonsai_bridge.h, which wraps llama.cpp.

```mermaid
graph TB
subgraph "UI Layer"
CS["ChatScreen"]
end
subgraph "Domain Layer"
VM["ChatViewModel"]
CR["ChatRepository"]
SP["StreamPartitioner"]
end
subgraph "Engine Layer"
LE["LlamaLlmEngine"]
LI["LlmEngine interface"]
end
subgraph "Bridge Layer"
LN["LlamaNative (expect)"]
JNI["Android JNI (llama_jni.cpp)"]
H["bonsai_bridge.h"]
end
subgraph "Native Library"
LLAMA["llama.cpp (vendored)"]
end
CS --> VM
VM --> CR
VM --> LE
LE --> LI
LE --> LN
LN --> JNI
JNI --> H
H --> LLAMA
VM --> SP
```

**Diagram sources**
- [ChatScreen.kt:53-227](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L227)
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [LlamaLlmEngine.kt:26-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L130)
- [LlmEngine.kt:28-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L28-L61)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

**Section sources**
- [ChatScreen.kt:53-227](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L227)
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [LlamaLlmEngine.kt:26-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L130)
- [LlmEngine.kt:28-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L28-L61)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

## Core Components
- ChatScreen: Collects ViewModel state, renders messages and streaming output, and invokes send() when the user taps Send.
- ChatViewModel: Owns conversation state, persists user messages, builds system prompt and history, streams via engine, partitions tokens into thinking/answer, and settles final state.
- ChatRepository: Persists conversations as JSON files under a root directory; provides list/save/delete/newConversation.
- LlamaLlmEngine: Implements LlmEngine; serializes native context access, converts history to template, runs generation, emits GenEvent stream, and handles cancellation.
- StreamPartitioner: Splits raw assistant text into thinking and answer based on delimiters and reasoning level configuration.
- LlamaNative: expect object exposing load/applyTemplate/generate/cancel/unload/lastError; Android side implemented via JNI.
- bonsai_bridge.h: Stable C ABI boundary between Kotlin and native code; llama.cpp is a vendored dependency behind this boundary.

Key data structures:
- StoredMessage and Conversation model the persisted chat content, including optional thinking trace and error field.
- ChatUiState holds current conversation, streaming fragments, flags, and one-shot toast/error notices.
- GenEvent represents Chunk/Done/Error events from the engine.
- TurnParams and ModelConfig carry sampling and model configuration.

**Section sources**
- [ChatScreen.kt:53-227](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L227)
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:7-49](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L7-L49)
- [LlamaLlmEngine.kt:26-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L130)
- [LlmEngine.kt:28-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L28-L61)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [StreamPartitioner.kt:14-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L137)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

## Architecture Overview
The user input flow follows a layered pipeline:
- UI triggers send(text) on ChatViewModel.
- ChatViewModel persists the user message, sets generating state, and launches a turn job.
- The turn optionally augments the prompt with web search results, constructs the system prompt and history, then calls engine.streamTurn().
- LlamaLlmEngine serializes access to the native context, applies the chat template, and runs synchronous generate() on a dedicated dispatcher, emitting GenEvent.Chunk items via a Flow.
- The JNI wrapper translates batches to Kotlin callbacks; the engine forwards them as Flow events.
- ChatViewModel partitions each chunk into thinking/answer using StreamPartitioner and updates UI state.
- On completion or error, the ViewModel persists the assistant message (including thinking trace and error), clears streaming state, and stops generation if needed.

```mermaid
sequenceDiagram
participant UI as "ChatScreen"
participant VM as "ChatViewModel"
participant REPO as "ChatRepository"
participant ENG as "LlamaLlmEngine"
participant NATIVE as "LlamaNative"
participant JNI as "JNI Wrapper"
participant BRIDGE as "bonsai_bridge.h"
participant CORE as "llama.cpp"
UI->>VM : send(text, overrideSearchEnabled)
VM->>REPO : save(user message)
VM->>ENG : streamTurn(history, params)
ENG->>NATIVE : applyTemplate(...)
NATIVE->>JNI : applyTemplate(...)
JNI->>BRIDGE : bonsai_apply_template(...)
BRIDGE-->>JNI : prompt string
JNI-->>NATIVE : prompt
NATIVE-->>ENG : prompt
ENG->>NATIVE : generate(prompt, params, onBatch)
NATIVE->>JNI : generate(...)
JNI->>BRIDGE : bonsai_generate(...)
BRIDGE->>CORE : decode loop
CORE-->>BRIDGE : token batches
BRIDGE-->>JNI : batch_cb(utf8)
JNI-->>NATIVE : onBatch(bytes)
NATIVE-->>ENG : GenEvent.Chunk
ENG-->>VM : Flow<GenEvent>
VM->>VM : StreamPartitioner.push(chunk)
VM->>UI : update streamingThinking/streamingAnswer
CORE-->>BRIDGE : stop / done
BRIDGE-->>JNI : return status
JNI-->>NATIVE : result
NATIVE-->>ENG : Done or Error
ENG-->>VM : GenEvent.Done/Error
VM->>REPO : save(assistant message with thinking + error)
VM->>UI : settle state (isGenerating=false)
```

**Diagram sources**
- [ChatScreen.kt:215-224](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L215-L224)
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [ChatRepository.kt:36-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L43)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [bonsai_bridge.h:37-56](file://native/bridge/bonsai_bridge.h#L37-L56)

## Detailed Component Analysis

### Message Entry and Persistence
- ChatScreen captures user input and calls vm.send(text, overrideSearchEnabled). It disables sending while the model is not ready and shows a Stop button during generation.
- ChatViewModel creates a StoredMessage for the user, appends it to the conversation, immediately saves via ChatRepository.save(), and flips UI state to generating with empty streaming fields.

```mermaid
flowchart TD
Start(["User taps Send"]) --> Validate["Trim input<br/>Check enabled"]
Validate --> |Empty| End(["No-op"])
Validate --> |Non-empty| CreateMsg["Create StoredMessage(USER)"]
CreateMsg --> AppendConv["Append to conversation.messages"]
AppendConv --> SaveRepo["ChatRepository.save(conversation)"]
SaveRepo --> SetState["Set isGenerating=true,<br/>streamingThinking='', streamingAnswer=''"]
SetState --> LaunchTurn["Launch turnJob"]
LaunchTurn --> End
```

**Diagram sources**
- [ChatScreen.kt:215-224](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L215-L224)
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [ChatRepository.kt:36-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L43)

**Section sources**
- [ChatScreen.kt:215-224](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L215-L224)
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [ChatRepository.kt:36-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L43)

### Streaming Generation and Backpressure
- ChatViewModel.runTurn ensures the model is loaded, builds the system prompt and history, then calls engine.streamTurn(history, params).
- LlamaLlmEngine.streamTurn uses callbackFlow to emit GenEvent.Chunk items. It runs generate() on a single-threaded limitedParallelism(1) dispatcher to serialize native context access.
- The Flow is conflate()ed so that rapid token batches are coalesced per collector tick, providing smooth UI frames without overwhelming the UI thread.
- Backpressure is handled by Flow semantics: if the UI cannot consume fast enough, upstream batching and conflation reduce pressure; cancellation propagates via awaitClose to set cancelled flag and call LlamaNative.cancel.

```mermaid
classDiagram
class LlmEngine {
+isLoaded : Boolean
+loadModel(modelPath, config)
+streamTurn(history, params) Flow~GenEvent~
+cancel()
+unload()
}
class LlamaLlmEngine {
-inferenceDispatcher
-loadMutex
-handle : Long
+streamTurn(history, params) Flow~GenEvent~
+cancel()
+unload()
}
class GenEvent {
<<sealed>>
}
class Chunk {
+text : String
}
class Done
class Error {
+message : String
}
LlamaLlmEngine ..|> LlmEngine
GenEvent <|-- Chunk
GenEvent <|-- Done
GenEvent <|-- Error
```

**Diagram sources**
- [LlmEngine.kt:28-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L28-L61)
- [LlamaLlmEngine.kt:26-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L130)

**Section sources**
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlmEngine.kt:28-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L28-L61)

### Thinking Trace Partitioning
- StreamPartitioner accumulates chunks and detects delimiters that mark the end of thinking (e.g., close tags, turn end markers, or section boundaries).
- While still thinking, partial delimiter fragments at the tail are hidden to avoid flashing incomplete markers in the UI.
- Once a delimiter completes, the partitioner switches to answer mode; subsequent delimiters within the answer zone truncate the answer accordingly.
- The ViewModel pushes each chunk, reads currentThinking/currentAnswer deltas, and updates UI state. At the end, finish() yields the final (thinking, answer) pair persisted in the assistant message.

```mermaid
flowchart TD
Push(["push(chunk)"]) --> Append["Append to buffer"]
Append --> CheckMode{"Thinking enabled<br/>and no answer yet?"}
CheckMode --> |Yes| FindDelim["Scan for first delimiter"]
FindDelim --> Found{"Delimiter found?"}
Found --> |Yes| MarkStart["Set answerStart = idx + len"]
Found --> |No| HidePartial["Hide partial delimiter tail"]
MarkStart --> ComputeDelta["Compute delta(thinking, answer)"]
HidePartial --> ComputeDelta
CheckMode --> |No| AnswerOnly["Compute answer only"]
AnswerOnly --> ComputeDelta
ComputeDelta --> Return(["Return Delta"])
```

**Diagram sources**
- [StreamPartitioner.kt:40-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L40-L127)

**Section sources**
- [StreamPartitioner.kt:14-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L137)
- [ChatViewModel.kt:180-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L234)

### Native Bridge and llama.cpp Integration
- LlamaNative is an expect object defining the contract for load, applyTemplate, generate, cancel, unload, and lastError.
- On Android, llama_jni.cpp registers native methods and translates Java types to C strings and arrays, invoking bonsai_* functions from bonsai_bridge.h.
- The bridge’s generate function runs synchronously on the calling thread, emitting UTF-8 batches via a callback; the JNI wrapper calls back into Kotlin via GenerateCallback.onBatch.
- The stable C ABI allows swapping stock llama.cpp for a fork without Kotlin changes, provided the public API remains compatible.

```mermaid
sequenceDiagram
participant ENG as "LlamaLlmEngine"
participant NATIVE as "LlamaNative"
participant JNI as "llama_jni.cpp"
participant BR as "bonsai_bridge.h"
participant CORE as "llama.cpp"
ENG->>NATIVE : generate(handle, prompt, params, onBatch)
NATIVE->>JNI : nativeGenerate(...)
JNI->>BR : bonsai_generate(...)
BR->>CORE : decode loop
CORE-->>BR : token batches
BR-->>JNI : batch_cb(utf8)
JNI-->>NATIVE : onBatch(bytes)
NATIVE-->>ENG : GenEvent.Chunk
CORE-->>BR : stop/done
BR-->>JNI : return status
JNI-->>NATIVE : result
NATIVE-->>ENG : Done or Error
```

**Diagram sources**
- [LlamaLlmEngine.kt:74-104](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L74-L104)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [bonsai_bridge.h:37-56](file://native/bridge/bonsai_bridge.h#L37-L56)

**Section sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [bonsai_bridge.h:37-56](file://native/bridge/bonsai_bridge.h#L37-L56)

### Error Handling Strategies
- Model loading errors: If ensureModelLoaded fails, ChatViewModel sets an error message and resets generating state; the UI displays the error inline.
- Network failures: Optional search augmentation is wrapped in runCatching; failures do not block generation but surface a notice.
- Generation timeouts: A wall-clock timeout derived from ReasoningLevel caps generation; TimeoutCancellationException is caught and converted to an error message.
- Engine errors: GenEvent.Error carries messages from native lastError or exceptions; the ViewModel stores the error in the assistant message and UI shows it.
- Cancellation: stopGeneration calls engine.cancel() and cancels the turn job; awaitClose sets the cancelled flag and calls LlamaNative.cancel to abort promptly.

**Section sources**
- [ChatViewModel.kt:125-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L125-L137)
- [ChatViewModel.kt:139-146](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L139-L146)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)
- [ChatViewModel.kt:236-239](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L236-L239)
- [LlamaLlmEngine.kt:96-110](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L110)

### Thread Safety and Coroutine-Based Asynchronous Processing
- Single inference dispatcher: LlamaLlmEngine uses Dispatchers.Default.limitedParallelism(1) to serialize all native context operations, preventing concurrent decode.
- Mutex for load/unload: loadMutex protects handle lifecycle transitions across threads.
- Cancel safety: cancel() is safe from any thread; it flips a flag and calls LlamaNative.cancel.
- Flow backpressure: conflate() reduces UI frame pressure; collect() suspends naturally when downstream is slow.
- ViewModel turn job: Each send() launches a new Job; stopGeneration cancels it and the engine.

**Section sources**
- [LlamaLlmEngine.kt:28-32](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L28-L32)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:113-118](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L113-L118)
- [ChatViewModel.kt:114-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L114-L117)
- [ChatViewModel.kt:236-239](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L236-L239)

### Message State Transitions and Streaming Event Handling
- Initial state: isGenerating=false, streamingThinking="", streamingAnswer="".
- After send(): isGenerating=true, streaming fields reset, user message persisted.
- During streaming: GenEvent.Chunk updates streamingThinking/streamingAnswer; auto-collapse thinking once answer starts.
- Completion: GenEvent.Done finalizes partitioner, persists assistant message with thinking and error, sets isGenerating=false, clears streaming fields.
- Errors: GenEvent.Error sets error message; final assistant message includes error; UI shows inline warning.

```mermaid
stateDiagram-v2
[*] --> Idle
Idle --> Generating : "send()"
Generating --> Streaming : "first GenEvent.Chunk"
Streaming --> Settling : "GenEvent.Done"
Streaming --> ErrorState : "GenEvent.Error or Timeout"
ErrorState --> Settling : "persist assistant with error"
Settling --> Idle : "clear streaming, isGenerating=false"
```

**Diagram sources**
- [ChatViewModel.kt:104-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L104-L117)
- [ChatViewModel.kt:180-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L234)

**Section sources**
- [ChatViewModel.kt:104-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L104-L117)
- [ChatViewModel.kt:180-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L234)

## Dependency Analysis
- ChatScreen depends on AppGraph.chat (ChatViewModel) and AppGraph.settings.
- ChatViewModel depends on LlmEngine, ChatRepository, SettingsStore, RagAugmentor, and platform utilities.
- LlamaLlmEngine depends on LlamaNative and implements LlmEngine.
- LlamaNative depends on platform-specific implementation (Android JNI or iOS cinterop).
- JNI depends on bonsai_bridge.h; bridge depends on llama.cpp.

```mermaid
graph LR
CS["ChatScreen"] --> VM["ChatViewModel"]
VM --> REPO["ChatRepository"]
VM --> ENG["LlmEngine"]
ENG --> LN["LlamaNative"]
LN --> JNI["llama_jni.cpp"]
JNI --> BR["bonsai_bridge.h"]
BR --> CORE["llama.cpp"]
```

**Diagram sources**
- [ChatScreen.kt:53-227](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L227)
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [LlamaLlmEngine.kt:26-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L130)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

**Section sources**
- [ChatScreen.kt:53-227](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L227)
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [LlamaLlmEngine.kt:26-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L130)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

## Performance Considerations
- Token batching: Native bridge emits complete UTF-8 batches (~8 tokens or ~25 ms); conflate() further coalesces for UI frames.
- Serialization: Single-threaded inference dispatcher prevents concurrent decode and avoids lock contention on native contexts.
- Memory pressure: Lazy model loading ensures models are reloaded only when needed; unload() releases resources safely.
- Prompt size: Thinking traces are excluded from conversation history to keep prompt tokens low; only final answers are replayed.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Model load failure: Check ensureModelLoaded path; ViewModel sets error and resets state; verify model path and configuration.
- No model loaded: LlamaLlmEngine emits GenEvent.Error("no model loaded"); ensure loadModel was called before streamTurn.
- Generation timeout: Wall-clock timeout is tied to ReasoningLevel; increase level.wallClockSeconds or optimize sampling parameters.
- Network issues during augmentation: Search augmentation failures are non-fatal; check network connectivity and provider availability.
- Cancellation not taking effect: Verify cancel() is called and awaitClose sets cancelled flag; ensure stopGeneration cancels both engine and turnJob.

**Section sources**
- [ChatViewModel.kt:125-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L125-L137)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [ChatViewModel.kt:236-239](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L236-L239)

## Conclusion
The user input flow integrates UI, domain, engine, and native layers to deliver real-time, on-device inference with robust error handling and thread-safe streaming. ChatScreen initiates sends, ChatViewModel orchestrates persistence, prompting, streaming, and partitioning, LlamaLlmEngine serializes native access and emits a Flow of events, and the native bridge connects to llama.cpp. Thinking traces are cleanly separated from answers, and backpressure is managed via Flow semantics and conflation. Proper error handling and cancellation ensure resilience across network, model loading, and generation scenarios.

[No sources needed since this section summarizes without analyzing specific files]