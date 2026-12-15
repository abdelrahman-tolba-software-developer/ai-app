# Data Flow Architecture

<cite>
**Referenced Files in This Document**
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [StreamPartitioner.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
- [ChatScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt)
- [StreamPartitionerTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/StreamPartitionerTest.kt)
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
This document explains the data flow architecture of Bonsai Chat, focusing on how user input flows through a four-layer system into native inference and back to the UI. It covers unidirectional data flow from ViewModels to repositories and native engines, streaming token generation using Kotlin Flows, partitioning raw tokens into thinking and answer sections, reactive state management with StateFlow, error propagation, and performance considerations for large data flows and memory management during streaming.

## Project Structure
The relevant data-flow components live primarily in the shared module:
- ViewModel layer orchestrates chat turns and exposes UI state via StateFlow.
- Repository layer persists conversations and manages model downloads.
- Engine layer abstracts native inference behind an interface and streams events as Flows.
- Thinking utilities split streamed tokens into reasoning and answer segments.
- UI observes StateFlow and renders streaming thinking and answer sections.

```mermaid
graph TB
subgraph "UI Layer"
ChatScreen["ChatScreen<br/>observes StateFlow"]
end
subgraph "Domain Layer"
ChatVM["ChatViewModel<br/>StateFlow + orchestration"]
StreamPart["StreamPartitioner<br/>thinking/answer split"]
end
subgraph "Data Layer"
ChatRepo["ChatRepository<br/>JSON persistence"]
DownloadRepo["DownloadRepository<br/>model downloads"]
end
subgraph "Native Layer"
LlmIntf["LlmEngine (interface)"]
LlamaImpl["LlamaLlmEngine<br/>native bridge"]
end
ChatScreen --> ChatVM
ChatVM --> StreamPart
ChatVM --> ChatRepo
ChatVM --> LlmIntf
LlmIntf --> LlamaImpl
DownloadRepo --> ChatVM
```

**Diagram sources**
- [ChatScreen.kt:230-277](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L230-L277)
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)
- [ChatRepository.kt:1-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L1-L55)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)

**Section sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ChatRepository.kt:1-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L1-L55)
- [ChatScreen.kt:230-277](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L230-L277)

## Core Components
- ChatViewModel: Orchestrates a single chat turn end-to-end, exposing a stable StateFlow for UI observation. It handles optional search augmentation, builds engine history, streams tokens, partitions them, persists results, and settles UI state.
- StreamPartitioner: Pure parser that splits a raw assistant token stream into thinking and answer sections based on delimiters; emits incremental deltas per chunk and finalizes at the end of a turn.
- LlmEngine and LlamaLlmEngine: Define the contract for loading models, streaming turns, and cancellation. The implementation serializes access to the native context, maps events to GenEvent, and coalesces chunks for smooth UI frames.
- DownloadRepository: Manages per-model download jobs, exposes a snapshot of states via StateFlow, supports pause/resume semantics, and reconciles disk state at startup.
- ChatRepository: Persists conversations as JSON files and provides list/save/delete operations.

Key responsibilities and interactions are detailed in the following diagrams and sections.

**Section sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ChatRepository.kt:1-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L1-L55)

## Architecture Overview
The system follows a unidirectional data flow:
- User input triggers ChatViewModel.send, which updates local conversation state and launches a turn job.
- The ViewModel optionally augments the prompt with search results, constructs engine history, and calls engine.streamTurn.
- LlamaLlmEngine bridges to native inference, emitting GenEvent.Chunk, GenEvent.Error, or GenEvent.Done.
- StreamPartitioner processes each chunk into thinking/answer deltas; the ViewModel updates StateFlow for UI observation.
- On completion, the ViewModel persists the assistant message (including thinking and answer) via ChatRepository and settles UI state.

```mermaid
sequenceDiagram
participant UI as "ChatScreen"
participant VM as "ChatViewModel"
participant Repo as "ChatRepository"
participant Eng as "LlmEngine"
participant Impl as "LlamaLlmEngine"
participant Part as "StreamPartitioner"
UI->>VM : send(text)
VM->>VM : update local conversation + StateFlow
VM->>Eng : streamTurn(history, params)
Eng->>Impl : bridge to native generate()
Impl-->>Eng : GenEvent.Chunk / Error / Done
Eng-->>VM : Flow<GenEvent>
VM->>Part : push(chunk)
Part-->>VM : Delta(thinking, answer)
VM->>VM : update StateFlow.streamingThinking/Answer
VM->>Repo : save(updated conversation)
VM-->>UI : settled StateFlow (isGenerating=false)
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [StreamPartitioner.kt:40-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L40-L127)
- [ChatRepository.kt:36-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L43)

## Detailed Component Analysis

### ChatViewModel: Unidirectional Orchestration and Reactive State
- Exposes a stable StateFlow<ChatUiState> for UI subscription.
- send(...) creates or reuses a conversation, persists the user message immediately, sets isGenerating and streaming fields, and launches runTurn.
- runTurn ensures the model is loaded, optionally augments with search, builds engine history (excluding thinking traces to keep prompts small), streams tokens with a wall-clock timeout, partitions into thinking/answer, and persists the assistant message including sources and reasoning level.
- stopGeneration cancels both the engine and the turn job.

```mermaid
flowchart TD
Start(["send(text)"]) --> UpdateConv["Update conversation + persist user message"]
UpdateConv --> EnsureModel{"Model loaded?"}
EnsureModel --> |No| LoadModel["ensureModelLoaded()"]
LoadModel --> CheckLoaded{"Loaded?"}
CheckLoaded --> |No| SetError["Set error + settle UI"]
CheckLoaded --> |Yes| Augment["Optional search augmentation"]
EnsureModel --> |Yes| Augment
Augment --> BuildHistory["Build engine history (system + messages)"]
BuildHistory --> Stream["engine.streamTurn(history, params)"]
Stream --> Partition["StreamPartitioner.push(chunk)"]
Partition --> UpdateState["Update StateFlow streamingThinking/Answer"]
UpdateState --> TimeoutCheck{"Timeout/Error?"}
TimeoutCheck --> |Yes| SetError
TimeoutCheck --> |No| Finish["partitioner.finish()"]
Finish --> Persist["Persist assistant message (content + thinking + sources)"]
Persist --> Settle["Settle UI (isGenerating=false, collapse thinking)"]
Settle --> End(["Done"])
SetError --> End
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)

**Section sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)

### StreamPartitioner: Token Streaming Splitter
- Maintains an accumulated buffer and computes thinking vs answer per chunk.
- Detects delimiters to mark the transition from thinking to answer; hides partial delimiter fragments to avoid flashing incomplete markers.
- Emits incremental deltas by comparing against last values to minimize UI churn.
- finish() returns fully trimmed (thinking, answer) pair.

```mermaid
classDiagram
class StreamPartitioner {
-StringBuilder sb
-String lastThinking
-String lastAnswer
-String[] delimiters
-Int answerStart
-Int delimiterStart
+push(chunk) Delta
+currentThinking() String
+currentAnswer() String
+finish() Pair~String,String~
-firstDelimiter() Pair~Int,Int~
-hidePartialDelimiter(until) Int
-trimAnswer(s) String
-stripOpen(s) String
}
class Delta {
+String thinking
+String answer
}
StreamPartitioner --> Delta : "returns"
```

**Diagram sources**
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)

**Section sources**
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)
- [StreamPartitionerTest.kt:87-102](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/StreamPartitionerTest.kt#L87-L102)

### LlmEngine and LlamaLlmEngine: Native Inference Bridge
- LlmEngine defines load/unload, streamTurn returning Flow<GenEvent>, and cancel.
- LlamaLlmEngine serializes access to the native context using a limited parallelism dispatcher, maps native callbacks to GenEvent, and conflates events for UI frame smoothing.
- Errors propagate as GenEvent.Error; cancellation flips the native abort flag and closes the flow.

```mermaid
classDiagram
class LlmEngine {
<<interface>>
+Boolean isLoaded
+loadModel(modelPath, config)
+streamTurn(history, params) Flow~GenEvent~
+cancel()
+unload()
}
class LlamaLlmEngine {
-CoroutineDispatcher inferenceDispatcher
-Mutex loadMutex
-Long handle
+isLoaded Boolean
+loadModel(modelPath, config)
+streamTurn(history, params) Flow~GenEvent~
+cancel()
+unload()
}
class GenEvent {
<<sealed>>
}
class Chunk {
+String text
}
class Done
class Error {
+String message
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

### DownloadRepository: Model Downloads and State Snapshots
- Reconciles device RAM constraints and on-disk files to set initial states.
- start(...) performs preflight checks (free space), launches a coroutine to collect DownloadEvent progress, and updates a StateFlow<Map<BonsaiModelId, ModelState>>.
- pause/cancel cooperatively stops the job while preserving partial files; discard/delete reset status and remove artifacts.

```mermaid
flowchart TD
Start(["start(model)"]) --> Preflight["Check free bytes + required size"]
Preflight --> Allowed{"Allowed?"}
Allowed --> |No| Block["onPreflightBlocked(message)"]
Allowed --> |Yes| Launch["Launch download job"]
Launch --> Collect["Collect DownloadEvent"]
Collect --> Progress{"Progress/Started/Verifying?"}
Progress --> |Yes| UpdateState["Update StateFlow with event"]
Progress --> |Completed| Ready["Set READY + Completed event"]
Progress --> |Failed| NotDown["Set NOT_DOWNLOADED + Failed event"]
UpdateState --> Collect
Ready --> End(["Done"])
NotDown --> End
Block --> End
```

**Diagram sources**
- [DownloadRepository.kt:29-123](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L29-L123)

**Section sources**
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)

### ChatRepository: Conversation Persistence
- Persists each conversation as a JSON file under a root directory.
- Provides list/save/delete and newConversation helpers; ignores corrupt files gracefully.

```mermaid
flowchart TD
Save(["save(conversation)"]) --> CreateDir["Create directories if needed"]
CreateDir --> Write["Write JSON file"]
Write --> End(["Done"])
```

**Diagram sources**
- [ChatRepository.kt:36-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L43)

**Section sources**
- [ChatRepository.kt:1-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L1-L55)

### UI Subscription and Backpressure Handling
- ChatScreen observes StateFlow and renders streaming thinking and answer sections, auto-collapsing thinking once the answer begins.
- LlamaLlmEngine uses conflate() on the Flow to ensure only the latest chunk per collector tick reaches the UI, mitigating backpressure during high-frequency token emission.

```mermaid
sequenceDiagram
participant VM as "ChatViewModel"
participant UI as "ChatScreen"
participant Engine as "LlamaLlmEngine"
UI->>VM : observe state
VM-->>UI : StateFlow updates (streamingThinking/Answer)
Engine-->>VM : Flow<GenEvent> (conflated)
VM-->>UI : Smoothed UI updates
```

**Diagram sources**
- [ChatScreen.kt:230-277](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L230-L277)
- [LlamaLlmEngine.kt:111-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L111-L111)

**Section sources**
- [ChatScreen.kt:230-277](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L230-L277)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

## Dependency Analysis
- ChatViewModel depends on LlmEngine, ChatRepository, SettingsStore, RagAugmentor, and StreamPartitioner.
- LlamaLlmEngine depends on the native bridge (LlamaNative) and implements LlmEngine.
- DownloadRepository depends on ModelDownloader and exposes StateFlow for UI consumption.
- ChatRepository depends on FileSystem and kotlinx-serialization for JSON persistence.

```mermaid
graph TB
ChatVM["ChatViewModel"] --> LlmIntf["LlmEngine"]
ChatVM --> ChatRepo["ChatRepository"]
ChatVM --> StreamPart["StreamPartitioner"]
LlmIntf --> LlamaImpl["LlamaLlmEngine"]
DownloadRepo["DownloadRepository"] --> ChatVM
```

**Diagram sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ChatRepository.kt:1-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L1-L55)

**Section sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ChatRepository.kt:1-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L1-L55)

## Performance Considerations
- Streaming throughput: LlamaLlmEngine uses a single inference dispatcher to serialize native decode and conflates emitted chunks to reduce UI recomposition pressure.
- Memory management: StreamPartitioner accumulates text in a StringBuilder and trims output; it avoids leaking delimiter fragments and minimizes delta sizes by comparing against last values.
- Large data flows: Conflation ensures only the latest chunk per collector tick is processed, preventing backlog when the UI cannot keep up.
- Prompt size control: Thinking traces are excluded from engine history to keep prompt tokens low; only answers are persisted and replayed.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Generation errors: LlamaLlmEngine sends GenEvent.Error with native lastError or exception message; ChatViewModel surfaces this in StateFlow.error.
- Timeouts: WithTimeout around stream collection sets a clear error message when generation exceeds the configured wall-clock seconds.
- Cancellation: stopGeneration cancels the engine and turn job; LlamaLlmEngine’s awaitClose flips the native abort flag and closes the flow.
- Download failures: DownloadRepository updates ModelState with Failed event and resets status to NOT_DOWNLOADED; UI can offer retry.

**Section sources**
- [LlamaLlmEngine.kt:96-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L111)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)
- [DownloadRepository.kt:75-87](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L75-L87)

## Conclusion
Bonsai Chat’s data flow is unidirectional and reactive: user actions drive ViewModels, which coordinate repositories and native inference, then expose stable StateFlow snapshots to the UI. Streaming tokens are partitioned into thinking and answer sections, errors propagate consistently, and performance is managed through serialization of native access, event conflation, and careful memory handling. This architecture ensures predictable state transitions, robust error handling, and efficient real-time rendering.