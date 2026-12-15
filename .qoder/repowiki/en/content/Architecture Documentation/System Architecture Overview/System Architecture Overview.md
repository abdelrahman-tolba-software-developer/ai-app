# System Architecture Overview

<cite>
**Referenced Files in This Document**
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [App.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt)
- [ChatScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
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
This document explains the layered architecture used by Bonsai Chat and how its components collaborate across Android and iOS through Kotlin Multiplatform. The system is organized into four layers:
- UI layer (Jetpack Compose screens and navigation)
- Business logic layer (ViewModels and repositories)
- Data layer (model management, download orchestration, settings persistence)
- Native inference layer (llama.cpp integration via a stable C ABI)

A hand-wired dependency container, AppGraph, initializes all singletons once per platform entry point. Reactive UI updates are driven by StateFlow from ViewModels. Platform-specific behaviors such as GPU offloading and memory pressure handling are resolved with expect/actual declarations.

## Project Structure
The project follows a multi-module layout:
- shared contains common Kotlin code for UI, business logic, data, and platform abstractions
- native contains the C bridge over llama.cpp and platform build scripts
- androidApp and iosApp are thin platform entry points that bootstrap the shared module

```mermaid
graph TB
subgraph "UI Layer"
A["App.kt<br/>Navigation + theme"]
B["ChatScreen.kt<br/>Streaming UI + controls"]
end
subgraph "Business Logic Layer"
C["ChatViewModel.kt<br/>StateFlow state + turn orchestration"]
D["DownloadRepository.kt<br/>Per-model job orchestration"]
end
subgraph "Data Layer"
E["ModelDownloader.kt<br/>Resumable downloads + checksum"]
F["ChatRepository.kt<br/>Conversation JSON files"]
G["AppSettings.kt<br/>settings.json persistence"]
end
subgraph "Native Inference Layer"
H["bonsai_bridge.h<br/>C ABI contract"]
end
A --> C
A --> D
B --> C
C --> E
C --> F
C --> G
D --> E
C --> H
```

**Diagram sources**
- [App.kt:31-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L100)
- [ChatScreen.kt:45-227](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L45-L227)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)
- [ModelDownloader.kt:25-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L347)
- [ChatRepository.kt:8-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L56)
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [App.kt:31-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L100)
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

## Core Components
- AppGraph: Central container that wires dependencies once per platform, exposes reactive settings and model readiness, and coordinates first-launch auto-download and memory-pressure cleanup.
- UI layer: App composable drives simple enum-based navigation; ChatScreen observes ViewModel state and streams tokens to the UI.
- Business logic: ChatViewModel orchestrates search augmentation, engine streaming, partitioning of thinking vs answer, timeouts, and persistence. DownloadRepository manages per-model jobs and exposes a stable snapshot of statuses.
- Data layer: ModelDownloader provides resumable, verifiable downloads with backoff and cooperative pause. ChatRepository persists conversations as JSON. SettingsStore persists AppSettings.
- Native inference: bonsai_bridge.h defines the stable C ABI surface consumed by platform wrappers around llama.cpp.

Key responsibilities and interactions:
- AppGraph.init() constructs SettingsStore, ModelDownloader, DownloadRepository, ChatRepository, LlmEngine, RagAugmentor, and ChatViewModel, then reconciles downloads and registers memory-pressure handling.
- ChatScreen reads AppGraph.chat.state via collectAsState and calls send/stopGeneration on the ViewModel.
- ChatViewModel uses ChatRepository for persistence, SettingsStore for configuration, and the engine for streaming generation. It also triggers ensureModelLoaded lazily.
- DownloadRepository.start launches a coroutine that collects ModelDownloader.download events and updates a StateFlow map for the UI.

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [App.kt:31-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L100)
- [ChatScreen.kt:45-227](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L45-L227)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)
- [ModelDownloader.kt:25-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L347)
- [ChatRepository.kt:8-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L56)
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)

## Architecture Overview
The application uses a clean separation of concerns across four layers. Dependency injection is hand-wired through AppGraph, which acts as the composition root. Reactive UI updates flow from StateFlow in ViewModels to Compose screens.

```mermaid
graph TB
subgraph "UI Layer"
U1["App.kt"]
U2["ChatScreen.kt"]
end
subgraph "Business Logic"
V1["ChatViewModel.kt"]
V2["DownloadRepository.kt"]
end
subgraph "Data Layer"
D1["ModelDownloader.kt"]
D2["ChatRepository.kt"]
D3["AppSettings.kt"]
end
subgraph "Native Inference"
N1["bonsai_bridge.h"]
end
C["AppGraph.kt"]
U1 --> C
U2 --> V1
V1 --> D1
V1 --> D2
V1 --> D3
V2 --> D1
V1 --> N1
C --> V1
C --> V2
C --> D1
C --> D2
C --> D3
```

**Diagram sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [App.kt:31-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L100)
- [ChatScreen.kt:45-227](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L45-L227)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)
- [ModelDownloader.kt:25-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L347)
- [ChatRepository.kt:8-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L56)
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Detailed Component Analysis

### AppGraph: Hand-wired Dependency Container
AppGraph is a singleton object that:
- Initializes SettingsStore, ModelDownloader, DownloadRepository, ChatRepository, LlmEngine, RagAugmentor, and ChatViewModel exactly once
- Exposes reactive settings accessors and active model helpers
- Coordinates first-launch auto-download on unmetered networks
- Registers memory-pressure callbacks to unload the model when needed
- Uses expect/actual functions to configure GPU layers and KV cache quantization per platform

```mermaid
classDiagram
class AppGraph {
+init()
+settings()
+updateSettings(next)
+setSearchEnabled(enabled)
+activeModelReady()
+activeModel()
+ensureModelLoaded(model)
+firstLaunchAutoStart()
}
class SettingsStore
class ModelDownloader
class DownloadRepository
class ChatRepository
class ChatViewModel
class RagAugmentor
AppGraph --> SettingsStore : "creates"
AppGraph --> ModelDownloader : "creates"
AppGraph --> DownloadRepository : "creates"
AppGraph --> ChatRepository : "creates"
AppGraph --> ChatViewModel : "creates"
AppGraph --> RagAugmentor : "creates"
```

**Diagram sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

### UI Layer: Navigation and Streaming Chat
App composable:
- Calls AppGraph.init() once at startup
- Observes download states and routes between MODEL, DOWNLOAD, CHAT, SETTINGS screens
- Triggers first-launch auto-download and navigates to DOWNLOAD when it starts

ChatScreen:
- Reads AppGraph.chat.state via collectAsState
- Renders messages, streaming thinking/answer, reasoning-level chips, and search override toggle
- Delegates sending and stopping generation to ChatViewModel

```mermaid
sequenceDiagram
participant UI as "App.kt / ChatScreen.kt"
participant VM as "ChatViewModel.kt"
participant Repo as "ChatRepository.kt"
participant DL as "ModelDownloader.kt"
participant ENG as "bonsai_bridge.h"
UI->>VM : send(text, overrideSearchEnabled)
VM->>Repo : save(conversation)
VM->>ENG : streamTurn(history, params)
ENG-->>VM : GenEvent.Chunk / Error / Done
VM->>Repo : save(updated conversation)
VM-->>UI : StateFlow updates (streamingThinking, streamingAnswer, conversation)
```

**Diagram sources**
- [App.kt:31-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L100)
- [ChatScreen.kt:45-227](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L45-L227)
- [ChatViewModel.kt:77-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L251)
- [ChatRepository.kt:8-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L56)
- [ModelDownloader.kt:25-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L347)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [App.kt:31-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L100)
- [ChatScreen.kt:45-227](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L45-L227)

### Business Logic Layer: ChatViewModel and DownloadRepository
ChatViewModel:
- Maintains a StateFlow<ChatUiState> observed by the UI
- Orchestrates each turn: optional search augmentation, prompt construction, streaming generation with timeout, partitioning thinking vs answer, and persistence
- Handles battery-aware reasoning level downgrade and error/toast messaging

DownloadRepository:
- Manages per-model download jobs and exposes a StateFlow map of ModelState
- Performs preflight checks (storage), starts/resumes flows, and maps events to status transitions
- Supports cooperative pause via coroutine cancellation

```mermaid
flowchart TD
Start(["send(text)"]) --> EnsureLoad["Ensure model loaded"]
EnsureLoad --> Augment{"Search enabled?"}
Augment --> |Yes| DoAugment["RagAugmentor.augment()"]
Augment --> |No| BuildHistory["Build engine history"]
DoAugment --> BuildHistory
BuildHistory --> Stream["engine.streamTurn(...)"]
Stream --> Partition["StreamPartitioner.push(chunk)"]
Partition --> UpdateState["Update StateFlow (thinking/answer)"]
UpdateState --> TimeoutCheck{"Timeout?"}
TimeoutCheck --> |Yes| SetError["Set error state"]
TimeoutCheck --> |No| Persist["Persist assistant message"]
SetError --> Persist
Persist --> End(["isGenerating = false"])
```

**Diagram sources**
- [ChatViewModel.kt:77-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L251)

**Section sources**
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)

### Data Layer: Downloads, Conversations, and Settings
ModelDownloader:
- Resumable downloads with Range/If-Range support
- Streaming SHA-256 verification against catalog hashes
- Atomic promotion from .part to final file and persistent download.state.json
- Exponential backoff with jitter and cooperative pause

ChatRepository:
- Persists conversations as JSON under a dedicated directory
- Provides list/save/delete/newConversation operations

SettingsStore:
- Persists AppSettings to settings.json
- Loads defaults when missing or corrupted

```mermaid
flowchart TD
S(["download(model,file)"]) --> Probe["HEAD url -> etag/size"]
Probe --> ResumeCheck{"Partial exists & ETag matches?"}
ResumeCheck --> |Yes| Continue["Resume from .part"]
ResumeCheck --> |No| Restart["Delete stale .part"]
Continue --> Fetch["GET with Range"]
Restart --> Fetch
Fetch --> StreamHash["Stream bytes + update hasher"]
StreamHash --> Progress["Emit Progress + write state"]
Progress --> Verify["verifyAndPromote*"]
Verify --> Promote["atomicRename(.part -> final)"]
Promote --> Complete(["Completed"])
```

**Diagram sources**
- [ModelDownloader.kt:82-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L347)

**Section sources**
- [ModelDownloader.kt:25-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L347)
- [ChatRepository.kt:8-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L56)
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)

### Native Inference Layer: Stable C ABI Contract
bonsai_bridge.h defines the narrow C ABI boundary between Kotlin and llama.cpp:
- Parameter struct for generation options
- Batch callback signature for streaming UTF-8 chunks
- Load/unload, template application, synchronous generate with batching, cancel, and last-error access

This stability allows swapping stock llama.cpp for a fork without Kotlin changes.

```mermaid
classDiagram
class BonsaiBridge {
+bonsai_load(path, n_ctx, n_gpu_layers, flash_attn, kv_q8) int64_t
+bonsai_unload(handle) void
+bonsai_apply_template(handle, roles, contents, n, add_gen_prompt) char*
+bonsai_generate(handle, prompt, params, on_batch, user) int32_t
+bonsai_cancel(handle) void
+bonsai_last_error() const char*
}
```

**Diagram sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

### Cross-Platform Expect/Actual: GPU Offloading and Memory Pressure
- AppGraph declares internal expect functions for platformGpuLayers and platformQuantizedKv
- Android actual sets CPU-only inference and f16 KV cache
- iOS actual enables Metal offloading and q8_0 KV cache for long contexts
- AppGraph registers onMemoryPressure to unload the model, which reloads lazily on next turn

```mermaid
flowchart TD
Init["AppGraph.init()"] --> Config["Read device RAM + network"]
Config --> Reconcile["DownloadRepository.reconcile(deviceRamGb)"]
Config --> MemHook["onMemoryPressure { unload }"]
Config --> EngineCfg["platformGpuLayers(), platformQuantizedKv()"]
EngineCfg --> Load["ensureModelLoaded()"]
```

**Diagram sources**
- [AppGraph.kt:56-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

**Section sources**
- [AppGraph.kt:56-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

### How StateFlow Enables Reactive UI Updates
- ChatViewModel exposes a StateFlow<ChatUiState> that the UI observes via collectAsState
- Each turn updates streamingThinking, streamingAnswer, conversation, and flags like isGenerating
- ChatScreen reacts to these updates to scroll, render thinking sections, and show errors or toasts
- DownloadRepository exposes a StateFlow<Map<BonsaiModelId, ModelState>> for download progress and status

```mermaid
sequenceDiagram
participant VM as "ChatViewModel"
participant SF as "StateFlow<ChatUiState>"
participant UI as "ChatScreen"
VM->>SF : emit(ChatUiState(...))
UI->>SF : collectAsState()
SF-->>UI : new state
UI-->>UI : recompose only affected parts
```

**Diagram sources**
- [ChatViewModel.kt:46-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L46-L55)
- [ChatScreen.kt:59-79](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L59-L79)

**Section sources**
- [ChatViewModel.kt:46-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L46-L55)
- [ChatScreen.kt:59-79](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L59-L79)

### Practical Integration Example: Adding a New Feature
To integrate a new component following this architecture:
- Define a data interface in commonMain if it needs platform behavior; provide expect/actual where necessary
- Implement the data source in the data layer (e.g., a repository or downloader)
- Wire it into AppGraph during init so it becomes a singleton accessible from ViewModels
- Expose reactive state via StateFlow in a ViewModel and observe it in Compose screens
- For native features, extend bonsai_bridge.h only if absolutely necessary; prefer reusing the existing C ABI

Example steps:
- Add a new repository class in the data layer that uses FileSystem and serialization
- Create a ViewModel method that calls the repository and updates StateFlow
- In AppGraph, construct the repository and inject it into the ViewModel
- In the UI, read the new StateFlow field and render accordingly

[No sources needed since this section provides general guidance]

## Dependency Analysis
AppGraph centralizes wiring and reduces coupling between layers. Dependencies flow downward:
- UI depends on ViewModels and repositories exposed by AppGraph
- ViewModels depend on data repositories and the native inference layer
- Data repositories depend on filesystem and networking utilities
- Native inference depends on the stable C ABI

```mermaid
graph LR
UI["UI Layer"] --> BL["Business Logic"]
BL --> DL["Data Layer"]
BL --> NI["Native Inference"]
DL --> FS["FileSystem"]
DL --> NET["Networking"]
NI --> ABI["bonsai_bridge.h"]
```

**Diagram sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

## Performance Considerations
- GPU offloading: iOS uses Metal offloading for every layer; Android runs CPU-only until a future feature-flagged upgrade
- KV cache quantization: iOS uses q8_0 to halve memory footprint for long contexts; Android keeps f16 for safety
- Context size: adaptive based on device RAM (larger context on devices with more memory)
- Memory pressure: automatic unload of the warm model to free resources; lazy reload on next turn
- Download efficiency: resumable downloads with Range/If-Range, streaming hash verification, and exponential backoff with jitter

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and their architectural handling:
- Generation timeout: ChatViewModel catches timeout and sets an error state; UI displays the error
- Model not downloaded: ensureModelLoaded throws if the file is missing; UI gates send button behind activeModelReady
- Network failures during download: ModelDownloader emits Failed events with retryable flags; DownloadRepository maps them to NOT_DOWNLOADED status
- Corrupted partial downloads: ModelDownloader deletes stale .part and restarts; resume relies on ETag validation
- Memory pressure: AppGraph unloads the model; next turn attempts lazy load again

**Section sources**
- [ChatViewModel.kt:207-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L207-L211)
- [AppGraph.kt:119-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L119-L133)
- [ModelDownloader.kt:149-249](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L149-L249)
- [DownloadRepository.kt:64-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L64-L90)

## Conclusion
Bonsai Chat’s layered architecture cleanly separates UI, business logic, data, and native inference concerns. AppGraph provides a simple, explicit composition root that initializes singletons once per platform. StateFlow enables efficient, reactive UI updates while keeping business logic testable and decoupled. Platform-specific behaviors are isolated using expect/actual declarations, enabling safe cross-platform operation. The stable C ABI ensures that native upgrades can be performed without touching Kotlin code.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices
- Fork upgrade gate: When enabling the PrismML fork, validate stock-path smoke tests first, then rebuild with the fork and run the same smoke tests on both Android and iOS before flipping the catalog to PQ2_0 files. This is a two-stage gate, not optional cleanup.
- Stock and fork compatibility: Both share the same public llama.cpp C API, so enabling the fork requires only a submodule pointer swap plus rebuild. bonsai_bridge.h remains the stability boundary.

[No sources needed since this section provides general guidance]