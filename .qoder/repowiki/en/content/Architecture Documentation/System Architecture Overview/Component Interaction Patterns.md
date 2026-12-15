# Component Interaction Patterns

<cite>
**Referenced Files in This Document**
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [MainActivity.kt](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
- [ChatModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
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
This document explains how the four architectural layers communicate in Bonsai Chat: UI, ViewModels (domain), repositories (business/data coordination), and native inference. It focuses on:
- Hand-wired dependency injection via AppGraph as a central container initialized once per platform entry point.
- The observer pattern where ViewModels expose StateFlow streams observed reactively by the UI.
- Repository abstractions that coordinate between business logic and data access, including ChatRepository’s role alongside LlamaLlmEngine, ModelDownloader, and SettingsStore.
- Concrete examples for registering new components in AppGraph and accessing them throughout the app.
- Lifecycle management of heavy resources such as model instances and native bridges.
- Error propagation patterns across layer boundaries and how exceptions are handled and transformed between native and Kotlin code.

## Project Structure
Bonsai Chat is a multiplatform Kotlin project with shared domain and UI logic in `shared`, thin platform shells in `androidApp` and `iosApp`, and native inference under `native`. The key interaction points live in `shared`:
- AppGraph wires singletons once per platform entry point.
- ChatViewModel orchestrates chat turns and exposes reactive state.
- DownloadRepository and ModelDownloader manage model downloads.
- LlamaLlmEngine wraps native llama.cpp through a stable bridge.
- SettingsStore persists user settings.

```mermaid
graph TB
subgraph "Platform Entry"
MA["MainActivity<br/>Android"]
end
subgraph "Shared - Composition Root"
AG["AppGraph<br/>singleton container"]
end
subgraph "Shared - Domain / UI Layer"
VM["ChatViewModel<br/>StateFlow streams"]
CM["ChatModels<br/>UI state + DTOs"]
end
subgraph "Shared - Business / Data Coordination"
DR["DownloadRepository"]
MD["ModelDownloader"]
CR["ChatRepository"]
SS["SettingsStore"]
end
subgraph "Shared - Native Bridge"
LE["LlamaLlmEngine"]
LI["LlmEngine interface"]
end
subgraph "Native"
NB["bonsai_bridge.h<br/>llama.cpp C API"]
end
MA --> AG
AG --> VM
AG --> DR
AG --> CR
AG --> SS
AG --> LE
DR --> MD
VM --> LE
VM --> CR
VM --> SS
LE --> LI
LE --> NB
```

**Diagram sources**
- [MainActivity.kt:10-24](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L24)
- [AppGraph.kt:28-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L90)
- [ChatViewModel.kt:22-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L47)
- [DownloadRepository.kt:15-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L43)
- [ModelDownloader.kt:25-78](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L78)
- [ChatRepository.kt:8-17](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L17)
- [LlamaLlmEngine.kt:16-37](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L37)
- [LlmEngine.kt:28-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L28-L46)

**Section sources**
- [MainActivity.kt:10-24](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L24)
- [AppGraph.kt:28-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L90)

## Core Components
- AppGraph: A hand-wired singleton container that initializes all singletons once per platform entry point. It owns SettingsStore, ModelDownloader, DownloadRepository, ChatRepository, LlamaLlmEngine, and ChatViewModel. It also provides global helpers for settings, search provider toggling, active model checks, lazy model loading, and first-launch auto-download.
- ChatViewModel: Drives one chat turn end-to-end, exposing a StateFlow-based UI state. It coordinates optional web search augmentation, builds engine history, streams tokens from the engine, partitions thinking vs answer, persists results, and manages lifecycle of generation jobs.
- ChatRepository: Persists conversations to JSON files under a dedicated directory. Provides list/save/delete/newConversation operations with robust error handling.
- DownloadRepository: Orchestrates per-model download jobs, reconciles disk state at startup, exposes a stable StateFlow map of model statuses, and supports start/pause/discard/deleteDownloaded.
- ModelDownloader: Resumable downloader with ETag-aware resume, streaming SHA-256 verification, atomic promotion, exponential backoff, and cooperative pause semantics.
- LlamaLlmEngine: Implements LlmEngine over the native bridge. Serializes inference calls, maps events to GenEvent, handles cancellation, and exposes unload/load lifecycle.
- SettingsStore: Simple JSON persistence for AppSettings.

**Section sources**
- [AppGraph.kt:28-149](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L149)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [ChatRepository.kt:8-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L56)
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)
- [ModelDownloader.kt:25-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L347)
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)

## Architecture Overview
The application follows a layered architecture:
- Platform entry (Android/iOS) initializes platform bootstrap and composes the UI.
- AppGraph wires dependencies once and exposes singletons.
- ViewModels observe and mutate StateFlow; they orchestrate use cases.
- Repositories coordinate data access and external services.
- Engine abstraction isolates native inference behind a clean interface.

```mermaid
sequenceDiagram
participant UI as "Compose UI"
participant VM as "ChatViewModel"
participant CR as "ChatRepository"
participant SS as "SettingsStore"
participant LE as "LlamaLlmEngine"
participant NB as "Native Bridge"
UI->>VM : send(text)
VM->>SS : load()
VM->>CR : save(user message)
VM->>LE : streamTurn(history, params)
LE->>NB : generate(prompt, params)
NB-->>LE : chunks
LE-->>VM : GenEvent.Chunk/Done/Error
VM->>VM : partition + update StateFlow
VM->>CR : save(assistant message)
UI-->>VM : observe StateFlow
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

## Detailed Component Analysis

### Dependency Injection with AppGraph
AppGraph is a hand-wired object graph initialized once per platform entry point. It creates and holds singletons, wires cross-cutting concerns (scope, memory pressure), and exposes convenience methods for settings and model readiness.

Key responsibilities:
- Initialize SettingsStore, ModelDownloader, DownloadRepository, ChatRepository, LlamaLlmEngine, and ChatViewModel.
- Provide a CoroutineScope used by repositories and ViewModels.
- Toggle web search provider and rebuild RagAugmentor.
- Check active model readiness and lazily load it before first turn.
- Auto-start recommended download on first launch when network is unmetered.

How to register a new component:
- Add a property to AppGraph with private setter.
- Construct it inside init(), passing required dependencies.
- Wire it into existing components if needed.
- Expose a helper method if necessary.

Accessing components:
- Anywhere in shared code, reference AppGraph.<component>.
- For platform-specific behavior, use expect/actual functions like platformGpuLayers and platformQuantizedKv.

Lifecycle notes:
- init() is guarded by an initialized flag to ensure single initialization.
- Heavy resources (engine) are loaded lazily via ensureModelLoaded and unloaded on memory pressure or explicit unload.

```mermaid
flowchart TD
Start(["AppGraph.init"]) --> Guard{"initialized?"}
Guard --> |Yes| End(["Return"])
Guard --> |No| CreateSS["Create SettingsStore"]
CreateSS --> CreateMD["Create ModelDownloader"]
CreateMD --> CreateDR["Create DownloadRepository"]
CreateDR --> CreateCR["Create ChatRepository"]
CreateCR --> CreateLE["Create LlamaLlmEngine"]
CreateLE --> ChooseSP["Choose SearchProvider"]
ChooseSP --> BuildRAG["Build RagAugmentor"]
BuildRAG --> BuildVM["Create ChatViewModel"]
BuildVM --> Reconcile["downloadRepo.reconcile(deviceRam)"]
Reconcile --> Pressure["Register memory pressure handler"]
Pressure --> End
```

**Diagram sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)

**Section sources**
- [AppGraph.kt:28-149](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L149)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

### Observer Pattern with StateFlow in ViewModels
ChatViewModel exposes a StateFlow<ChatUiState> that the UI observes reactively. All mutations update the internal MutableStateFlow, and the UI recomposes automatically.

Key behaviors:
- send() updates conversation, sets generating flags, starts a background turn job, and persists user messages.
- runTurn() ensures the model is loaded, optionally augments input via search, builds engine history, streams tokens, partitions thinking vs answer, and persists assistant messages.
- stopGeneration() cancels both engine and turn job.
- deleteConversation() removes persisted data and resets local state.

```mermaid
classDiagram
class ChatViewModel {
-MutableStateFlow~ChatUiState~ _state
+StateFlow~ChatUiState~ state
+send(text, overrideSearchEnabled)
+stopGeneration()
+deleteConversation(id)
+listConversations()
+openConversation(id)
+newConversation(model)
+setThinkingCollapsed(collapsed)
+consumeToast()
+refreshSettings()
+updateRag(next)
}
class ChatUiState {
+conversation
+streamingThinking
+streamingAnswer
+isThinkingCollapsed
+isGenerating
+searchNotice
+error
+toast
}
ChatViewModel --> ChatUiState : "emits"
```

**Diagram sources**
- [ChatViewModel.kt:46-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L46-L47)
- [ChatModels.kt:36-49](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L36-L49)

**Section sources**
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [ChatModels.kt:36-49](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L36-L49)

### Repository Pattern Abstraction
Repositories abstract data access and coordinate multiple collaborators:
- ChatRepository persists conversations to JSON files and provides list/save/delete/newConversation.
- DownloadRepository orchestrates ModelDownloader jobs and exposes a stable StateFlow map of model statuses.
- SettingsStore persists AppSettings.

ChatRepository responsibilities:
- List conversations sorted by creation time.
- Save and delete conversations with resilient error handling.
- Generate unique IDs and timestamps.

DownloadRepository responsibilities:
- Reconcile on-disk files with in-memory status at startup.
- Start/resume downloads with preflight checks (storage).
- Pause/cancel jobs cooperatively while preserving partial files.
- Update UI-facing state snapshots.

```mermaid
classDiagram
class ChatRepository {
+list() Conversation[]
+save(conversation)
+delete(id)
+newConversation(modelId) Conversation
}
class DownloadRepository {
+states : StateFlow~Map~
+reconcile(deviceRamGb)
+start(model, onPreflightBlocked) Boolean
+pause(modelId)
+discard(model)
+deleteDownloaded(model)
}
class ModelDownloader {
+dirFor(model) Path
+fileFor(model) ModelFile
+isDownloaded(model, file) Boolean
+hasPartial(model, file) Boolean
+downloadedPath(model, file) String
+download(model, file) Flow~DownloadEvent~
+readState(dir) DownloadState?
+discard(model, file)
+deleteDownloaded(model, file)
}
class SettingsStore {
+load() AppSettings
+save(settings)
}
DownloadRepository --> ModelDownloader : "uses"
ChatViewModel --> ChatRepository : "persists"
ChatViewModel --> SettingsStore : "reads/writes"
```

**Diagram sources**
- [ChatRepository.kt:12-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L56)
- [DownloadRepository.kt:20-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L20-L140)
- [ModelDownloader.kt:39-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L347)
- [AppSettings.kt:23-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L23-L44)

**Section sources**
- [ChatRepository.kt:8-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L56)
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)
- [ModelDownloader.kt:25-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L347)
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)

### Native Inference Integration and Lifecycle Management
LlamaLlmEngine implements LlmEngine and wraps the native bridge:
- Exactly one inference dispatcher serializes decode calls.
- loadModel/unload manage native handle lifecycle.
- streamTurn emits GenEvent.Chunk/Done/Error and supports cancellation.
- cancel() flips native abort flag safely from any thread.

Lifecycle rules:
- Lazy load: ensureModelLoaded in AppGraph loads the model only when needed.
- Memory pressure: engine.cancel() and unload() are triggered on low memory.
- First turn: runTurn in ChatViewModel ensures model is loaded before streaming.

```mermaid
sequenceDiagram
participant VM as "ChatViewModel"
participant AG as "AppGraph"
participant LE as "LlamaLlmEngine"
participant NB as "Native Bridge"
VM->>AG : ensureModelLoaded()
AG->>LE : loadModel(path, config)
LE->>NB : load(path, nCtx, nGpuLayers, flashAttn, kvQ8)
NB-->>LE : handle
LE-->>AG : handle != 0
VM->>LE : streamTurn(history, params)
LE->>NB : generate(handle, prompt, params)
NB-->>LE : chunks
LE-->>VM : GenEvent.Chunk/Done/Error
Note over VM,LE : On memory pressure or explicit unload
AG->>LE : cancel()
AG->>LE : unload()
LE->>NB : cancel()/unload()
```

**Diagram sources**
- [AppGraph.kt:119-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L119-L133)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:61-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L130)

**Section sources**
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [LlmEngine.kt:28-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L28-L61)
- [AppGraph.kt:119-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L119-L133)

### Error Propagation Across Layer Boundaries
Error handling flows from native to Kotlin and up to the UI:
- Native failures surface via lastError and negative return codes.
- LlamaLlmEngine translates these into GenEvent.Error or throws LlmException during load.
- ChatViewModel catches timeouts and other exceptions, mapping them to ChatUiState.error.
- DownloadRepository and ModelDownloader emit DownloadEvent.Failed with retryable flags and preserve partial state for resume.

Patterns:
- Use sealed event types (GenEvent, DownloadEvent) to propagate outcomes without leaking implementation details.
- Wrap low-level exceptions in domain-friendly errors (e.g., LlmException).
- Preserve user-visible messages and context (e.g., timeout duration, checksum mismatch).

```mermaid
flowchart TD
NErr["Native error / negative handle"] --> LErr["LlamaLlmEngine<br/>GenEvent.Error or LlmException"]
LErr --> VMErr["ChatViewModel<br/>catch + set ChatUiState.error"]
DErr["Network / IO failure"] --> DEvt["ModelDownloader<br/>DownloadEvent.Failed(retryable)"]
DEvt --> DRSt["DownloadRepository<br/>ModelState.NOT_DOWNLOADED"]
VMErr --> UI["UI shows inline error"]
DRSt --> UI
```

**Diagram sources**
- [LlamaLlmEngine.kt:53-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L53-L55)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)
- [ChatViewModel.kt:200-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L200-L211)
- [ModelDownloader.kt:237-249](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L237-L249)
- [DownloadRepository.kt:78-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L78-L82)

**Section sources**
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [ModelDownloader.kt:82-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L347)
- [DownloadRepository.kt:49-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L140)

## Dependency Analysis
The following diagram highlights direct dependencies among core components and their roles in the interaction flow.

```mermaid
graph LR
AG["AppGraph"] --> VM["ChatViewModel"]
AG --> DR["DownloadRepository"]
AG --> CR["ChatRepository"]
AG --> SS["SettingsStore"]
AG --> LE["LlamaLlmEngine"]
DR --> MD["ModelDownloader"]
VM --> LE
VM --> CR
VM --> SS
LE --> LI["LlmEngine interface"]
LE --> NB["Native Bridge"]
```

**Diagram sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [ChatViewModel.kt:29-37](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L37)
- [DownloadRepository.kt:20-23](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L20-L23)
- [LlamaLlmEngine.kt:26-37](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L37)

**Section sources**
- [AppGraph.kt:28-149](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L149)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)
- [ModelDownloader.kt:25-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L347)
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)

## Performance Considerations
- Inference serialization: LlamaLlmEngine uses a limitedParallelism(1) dispatcher to prevent concurrent decode on the native context.
- Token coalescing: streamTurn conflate() reduces UI churn by emitting the latest chunk per collector tick.
- Context sizing: AppGraph chooses contextTokens based on device RAM; iOS offloads GPU layers; Android stays CPU for stock build.
- KV cache quantization: q8_0 KV cache halves memory footprint on Metal; disabled on Android CPU path.
- Download efficiency: ModelDownloader uses Range requests, ETag validation, streaming SHA-256, and exponential backoff with jitter.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Model not downloaded: ensureModelLoaded throws if the file is missing; check activeModelReady and start download via DownloadRepository.start.
- Generation timeout: ChatViewModel sets error with timeout duration; adjust reasoning level wall-clock seconds or reduce context size.
- Network failures: ModelDownloader emits DownloadEvent.Failed with retryable flag; UI can retry or discard partial data.
- Memory pressure: AppGraph registers a handler to cancel and unload the engine; ensure onTrimMemory forwards signals on Android.

**Section sources**
- [AppGraph.kt:119-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L119-L133)
- [ChatViewModel.kt:200-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L200-L211)
- [ModelDownloader.kt:237-249](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L237-L249)
- [MainActivity.kt:26-33](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L26-L33)

## Conclusion
Bonsai Chat’s component interaction patterns center around a hand-wired AppGraph container, reactive StateFlow-driven ViewModels, repository abstractions for data coordination, and a clean LlmEngine boundary over native inference. This design ensures:
- Single initialization per platform entry point.
- Reactive UI updates from ViewModel state.
- Robust error propagation and transformation across layers.
- Efficient lifecycle management of heavy resources like model instances and native bridges.
- Clear extension points for adding new components and behaviors.

[No sources needed since this section summarizes without analyzing specific files]