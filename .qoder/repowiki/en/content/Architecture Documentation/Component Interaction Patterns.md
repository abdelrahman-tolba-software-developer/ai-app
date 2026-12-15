# Component Interaction Patterns

<cite>
**Referenced Files in This Document**
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
- [ChatModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt)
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
This document explains the component interaction patterns used throughout Bonsai Chat, focusing on how singletons are initialized, how search is pluggable, how reactive UI state flows to Compose, and how data access is abstracted. It also shows how ChatViewModel orchestrates engine calls, repository operations, and RAG augmentation while keeping concerns separated.

## Project Structure
Bonsai Chat organizes shared logic under a common module with platform-specific wiring for native inference settings. The central initialization point is AppGraph, which wires repositories, engines, search providers, and ViewModels into a hand-wired dependency graph. Platform-specific behavior (GPU offload and KV cache quantization) is provided via expect/actual functions.

```mermaid
graph TB
subgraph "Shared"
AG["AppGraph"]
VM["ChatViewModel"]
CR["ChatRepository"]
SP["SearchProvider<br/>Noop / DuckDuckGo"]
RA["RagAugmentor"]
MC["ModelCatalog"]
end
subgraph "Platform"
A["AppGraph.android.kt"]
I["AppGraph.ios.kt"]
end
AG --> VM
AG --> CR
AG --> SP
AG --> RA
AG --> MC
A --> AG
I --> AG
```

**Diagram sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

## Core Components
- Hand-wired DI via AppGraph: a single object that initializes all singletons once per platform entry point and exposes them to the rest of the app.
- Strategy pattern for SearchProvider: pluggable DuckDuckGo and Noop implementations selected at runtime based on user settings.
- Observer pattern via StateFlow: ChatViewModel exposes immutable state; Compose observes it reactively.
- Factory pattern in ModelCatalog: creates or selects model instances and metadata appropriate for device capabilities.
- Repository pattern for data access: ChatRepository abstracts JSON persistence of conversations.

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [SearchProvider.kt:18-32](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L32)
- [ChatViewModel.kt:22-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L47)
- [ModelCatalog.kt:64-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L160)
- [ChatRepository.kt:8-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L55)

## Architecture Overview
The application uses a layered architecture:
- Presentation layer observes StateFlow from ViewModels.
- ViewModel coordinates orchestration: optional RAG augmentation, engine streaming, partitioning, and persistence.
- Repositories abstract storage.
- Search strategy is swappable.
- Engine abstraction isolates native inference.
- AppGraph wires everything together as a central initialization point.

```mermaid
sequenceDiagram
participant UI as "Compose UI"
participant VM as "ChatViewModel"
participant RA as "RagAugmentor"
participant SP as "SearchProvider"
participant ENG as "LlmEngine"
participant REPO as "ChatRepository"
UI->>VM : send(text)
VM->>REPO : save(user message)
alt search enabled
VM->>RA : augment(query)
RA->>SP : search(query)
SP-->>RA : hits
RA-->>VM : Augmentation(contextBlock, sources, notice)
end
VM->>ENG : streamTurn(history, params)
ENG-->>VM : GenEvent.Chunk/Error/Done
VM->>REPO : save(assistant message + thinking + sources)
VM-->>UI : StateFlow updates
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [SearchProvider.kt:23-32](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L32)
- [ChatRepository.kt:36-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L47)

## Detailed Component Analysis

### Hand-Wired Dependency Injection with AppGraph
AppGraph is an object that initializes all singletons once and exposes them globally. It constructs SettingsStore, ModelDownloader, DownloadRepository, ChatRepository, LlmEngine, SearchProvider, RagAugmentor, and ChatViewModel. It also manages lifecycle concerns such as memory pressure handling and lazy model loading. Platform-specific GPU/KV settings are resolved through expect/actual functions.

Key behaviors:
- Initialization guard ensures single construction.
- Search provider selection depends on settings.
- ChatViewModel receives dependencies including a lambda to ensure model loading.
- Memory pressure triggers engine unload.

```mermaid
classDiagram
class AppGraph {
+settingsStore
+downloader
+downloadRepo
+chatRepo
+engine
+chat
+searchProvider
+init()
+setSearchEnabled(enabled)
+ensureModelLoaded(model)
}
class ChatViewModel
class ChatRepository
class LlmEngine
class SearchProvider
class RagAugmentor
class SettingsStore
AppGraph --> ChatViewModel : "constructs"
AppGraph --> ChatRepository : "constructs"
AppGraph --> LlmEngine : "constructs"
AppGraph --> SearchProvider : "selects"
AppGraph --> RagAugmentor : "constructs"
AppGraph --> SettingsStore : "constructs"
```

**Diagram sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

### Strategy Pattern for SearchProvider
SearchProvider defines a simple interface with search and name. Two implementations exist:
- NoopSearchProvider returns empty results when search is disabled or unavailable.
- DuckDuckGoProvider scrapes HTML without an API key, parses results, and handles timeouts and errors gracefully.

AppGraph switches between these strategies based on settings and exposes updateRag to rebuild the augmentor when toggled.

```mermaid
classDiagram
class SearchProvider {
<<interface>>
+search(query, topK) SearchHit[]
+name String
}
class NoopSearchProvider {
+name = "off"
+search(query, topK) []
}
class DuckDuckGoProvider {
-client
+name = "duckduckgo"
+search(query, topK) SearchHit[]
}
SearchProvider <|.. NoopSearchProvider
SearchProvider <|.. DuckDuckGoProvider
```

**Diagram sources**
- [SearchProvider.kt:18-32](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L32)
- [SearchProvider.kt:39-151](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L39-L151)

**Section sources**
- [SearchProvider.kt:18-32](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L32)
- [SearchProvider.kt:39-151](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L39-L151)
- [AppGraph.kt:65-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L65-L105)

### Observer Pattern with StateFlow and ChatViewModel
ChatViewModel exposes a StateFlow of ChatUiState. Compose observes this flow to render conversation, streaming parts, and notices. The ViewModel encapsulates turn orchestration:
- Optional RAG augmentation.
- Building system prompt and history.
- Streaming generation with partitioning.
- Persisting assistant messages and thinking traces.

```mermaid
flowchart TD
Start(["send(text)"]) --> EnsureLoad["Ensure model loaded"]
EnsureLoad --> SearchCheck{"Search enabled?"}
SearchCheck --> |Yes| Augment["RagAugmentor.augment(query)"]
SearchCheck --> |No| BuildPrompt["Build system + history"]
Augment --> BuildPrompt
BuildPrompt --> Stream["engine.streamTurn(history, params)"]
Stream --> Partition["StreamPartitioner.push(chunk)"]
Partition --> UpdateState["Update StateFlow fields"]
UpdateState --> Done{"Done or Error?"}
Done --> |Error| SetError["Set error in state"]
Done --> |Done| Persist["Persist assistant + thinking + sources"]
Persist --> Settle["Settle UI state"]
Settle --> End(["End"])
SetError --> End
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)

**Section sources**
- [ChatViewModel.kt:22-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L47)
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [ChatModels.kt:36-49](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L36-L49)

### Factory Pattern in ModelCatalog
ModelCatalog acts as a factory and configuration source for models:
- Provides ALL available models with metadata (repo, files, sizes, hashes).
- Offers byId, default, recommendedFor, and visibleFor to select appropriate models based on device RAM and experimental flags.

```mermaid
classDiagram
class ModelCatalog {
+ALL BonsaiModel[]
+byId(id) BonsaiModel
+default() BonsaiModel
+recommendedFor(deviceRamGb) BonsaiModel
+visibleFor(deviceRamGb, showExperimental) BonsaiModel[]
}
class BonsaiModel {
+id
+displayName
+hfRepo
+stockFile
+forkFile
+forkMtpFile
+mtpAvailable
+minRamGb
+experimental
}
ModelCatalog --> BonsaiModel : "creates/selects"
```

**Diagram sources**
- [ModelCatalog.kt:64-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L160)

**Section sources**
- [ModelCatalog.kt:64-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L160)

### Repository Pattern for Data Access
ChatRepository abstracts conversation persistence using JSON files:
- list reads and deserializes conversations.
- save writes a conversation file.
- delete removes a conversation file.
- newConversation creates a new Conversation instance.

```mermaid
classDiagram
class ChatRepository {
-fs FileSystem
-rootDir String
+list() Conversation[]
+save(conversation) void
+delete(id) void
+newConversation(modelId) Conversation
}
class Conversation {
+id String
+title String
+modelId String
+messages StoredMessage[]
+createdAtMs Long
}
class StoredMessage {
+role ChatRoleDto
+content String
+thinking String
+sources SearchHit[]
+reasoningLevel String
+timestampMs Long
+error String?
}
ChatRepository --> Conversation : "persists"
Conversation --> StoredMessage : "contains"
```

**Diagram sources**
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:13-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L13-L34)

**Section sources**
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:13-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L13-L34)

### How Patterns Work Together: ChatViewModel Orchestration
ChatViewModel demonstrates the integration of multiple patterns:
- Uses Repository pattern for persistence.
- Uses Strategy pattern indirectly via RagAugmentor and SearchProvider.
- Exposes Observer pattern via StateFlow.
- Coordinates with LlmEngine for streaming generation.
- Relies on AppGraph for dependency wiring and model loading.

```mermaid
sequenceDiagram
participant UI as "Compose UI"
participant VM as "ChatViewModel"
participant RA as "RagAugmentor"
participant SP as "SearchProvider"
participant ENG as "LlmEngine"
participant REPO as "ChatRepository"
UI->>VM : send(text)
VM->>REPO : save(user message)
opt search enabled
VM->>RA : augment(query)
RA->>SP : search(query)
SP-->>RA : hits
RA-->>VM : Augmentation(contextBlock, sources, notice)
end
VM->>ENG : streamTurn(history, params)
ENG-->>VM : GenEvent.Chunk/Error/Done
VM->>REPO : save(assistant message + thinking + sources)
VM-->>UI : StateFlow updates
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [SearchProvider.kt:23-32](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L32)
- [ChatRepository.kt:36-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L47)

## Dependency Analysis
AppGraph is the root of the dependency graph. It composes repositories, engines, and ViewModels, and delegates platform specifics to expect/actual functions.

```mermaid
graph LR
AG["AppGraph"] --> VM["ChatViewModel"]
AG --> CR["ChatRepository"]
AG --> ENG["LlmEngine"]
AG --> SP["SearchProvider"]
AG --> RA["RagAugmentor"]
AG --> MC["ModelCatalog"]
AG --> SS["SettingsStore"]
A["AppGraph.android.kt"] --> AG
I["AppGraph.ios.kt"] --> AG
```

**Diagram sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

## Performance Considerations
- Lazy model loading: ensureModelLoaded avoids loading weights until needed and respects memory pressure by unloading when necessary.
- Platform-specific GPU offload and KV cache quantization: iOS enables full layer offload and quantized KV; Android runs CPU-only in stock builds.
- RAG context cap: buildContext enforces a hard character cap to prevent prompt overflow.
- BM25 ranking is lightweight and avoids additional model costs.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and mitigations:
- Search unavailable: NoopSearchProvider returns empty results; RagAugmentor emits a notice so the UI can explain.
- Network failures during page fetch: RagAugmentor falls back to snippets and sets a notice.
- Generation timeout: ChatViewModel catches TimeoutCancellationException and sets an error state.
- Model not downloaded: ensureModelLoaded throws if the file is missing; UI should guide download.

**Section sources**
- [SearchProvider.kt:28-32](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L28-L32)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [ChatViewModel.kt:207-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L207-L211)
- [AppGraph.kt:119-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L119-L133)

## Conclusion
Bonsai Chat’s component interaction relies on clear separation of concerns:
- AppGraph centralizes initialization and lifecycle management.
- Strategy pattern makes search pluggable and resilient.
- Observer pattern via StateFlow keeps UI reactive and decoupled.
- Factory pattern in ModelCatalog simplifies model selection.
- Repository pattern abstracts persistence.
Together, these patterns enable a robust, testable, and maintainable chat experience across platforms.