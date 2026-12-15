# Architecture Documentation

<cite>
**Referenced Files in This Document**
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [MainActivity.kt](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt)
- [iOSApp.swift](file://iosApp/iosApp/iOSApp.swift)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
- [SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [App.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt)
- [AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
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
This document describes the Bonsai Chat system architecture across UI, business logic, data, and native inference layers. It explains the layered design, component interaction patterns (hand-wired dependency injection via AppGraph, StateFlow-driven reactive UI updates, and strategy-based search providers), and the native integration boundary defined by bonsai_bridge.h that separates Kotlin from C++ implementations. It also covers data flows, memory management strategies for mobile constraints, threading model for streaming inference, and cross-cutting concerns such as error handling, logging, and resource cleanup.

## Project Structure
The project is organized into platform-specific entry points, a shared Kotlin multiplatform module containing UI, domain, data, and engine abstractions, and a native layer exposing a narrow C ABI over llama.cpp.

```mermaid
graph TB
subgraph "Android"
A_Main["MainActivity<br/>Android shell"]
end
subgraph "iOS"
I_App["iOSApp<br/>Swift entry"]
end
subgraph "Shared (KMP)"
S_UI["UI: App + Screens"]
S_VM["Business: ChatViewModel"]
S_REPO["Data: ChatRepository"]
S_ENGINE["Engine: LlmEngine / LlamaLlmEngine"]
S_SEARCH["Strategy: SearchProvider + RagAugmentor"]
S_GRAPH["AppGraph (DI)"]
end
subgraph "Native"
N_JNI["JNI: llama_jni.cpp"]
N_BRIDGE["C ABI: bonsai_bridge.*"]
N_LLAMA["llama.cpp (vendored)"]
end
A_Main --> S_UI
I_App --> S_UI
S_UI --> S_GRAPH
S_GRAPH --> S_VM
S_GRAPH --> S_ENGINE
S_GRAPH --> S_REPO
S_GRAPH --> S_SEARCH
S_VM --> S_ENGINE
S_VM --> S_REPO
S_VM --> S_SEARCH
S_ENGINE --> N_JNI
N_JNI --> N_BRIDGE
N_BRIDGE --> N_LLAMA
```

**Diagram sources**
- [MainActivity.kt:10-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L34)
- [iOSApp.swift:1-30](file://iosApp/iosApp/iOSApp.swift#L1-L30)
- [App.kt:31-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L107)
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [ChatRepository.kt:8-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L55)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [SearchProvider.kt:18-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L163)
- [RagAugmentor.kt:13-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L13-L43)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [MainActivity.kt:10-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L34)
- [iOSApp.swift:1-30](file://iosApp/iosApp/iOSApp.swift#L1-L30)
- [App.kt:31-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L107)
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

## Core Components
- UI Layer (Jetpack Compose): Root composable orchestrates navigation between Model Picker, Download Progress, Chat, and Settings screens. It observes download states and active model readiness through AppGraph.
- Business Logic Layer: ChatViewModel coordinates turn lifecycle, optional RAG augmentation, streaming partitioning, and persistence. It exposes a single StateFlow consumed by the UI.
- Data Layer: ChatRepository persists conversations to JSON files under a root directory using Okio and kotlinx.serialization.
- Native Inference Layer: LlamaLlmEngine implements LlmEngine and bridges to native code via a stable C ABI (bonsai_bridge.h). The JNI wrapper registers methods and marshals callbacks for streaming batches.

Key responsibilities:
- AppGraph wires dependencies once per platform entry point and exposes settings, downloads, chat, engine, and search provider.
- LlamaLlmEngine serializes inference on a single dispatcher, streams token batches, and manages load/unload/cancel lifecycles.
- ChatViewModel drives end-to-end turns with timeout, partitioning, and error propagation.
- SearchProvider strategy enables pluggable web search; RagAugmentor builds bounded context blocks.

**Section sources**
- [App.kt:31-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L107)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [ChatRepository.kt:8-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L55)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [SearchProvider.kt:18-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L163)
- [RagAugmentor.kt:13-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L13-L43)
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

## Architecture Overview
The system follows a layered architecture with clear separation of concerns:
- UI Layer: Jetpack Compose screens observe StateFlow from ViewModel.
- Business Layer: ViewModels orchestrate use cases, coordinate repositories and engines, and manage UI state.
- Data Layer: Repositories abstract file storage and serialization.
- Engine Layer: LlmEngine abstraction isolates native inference details.
- Native Layer: Stable C ABI (bonsai_bridge.h) decouples Kotlin from C++ implementation, enabling stock vs fork swaps without Kotlin changes.

```mermaid
graph TB
UI["Compose UI<br/>App + Screens"] --> VM["ChatViewModel"]
VM --> REPO["ChatRepository"]
VM --> ENG["LlmEngine (interface)"]
ENG --> IMPL["LlamaLlmEngine"]
IMPL --> JNI["JNI Wrapper<br/>llama_jni.cpp"]
JNI --> ABI["bonsai_bridge.h/.cpp"]
ABI --> LLAMA["llama.cpp (vendored)"]
VM --> SEARCH["SearchProvider (strategy)"]
SEARCH --> RAG["RagAugmentor"]
APPGRAPH["AppGraph (DI)"] --> VM
APPGRAPH --> ENG
APPGRAPH --> REPO
APPGRAPH --> SEARCH
```

**Diagram sources**
- [App.kt:31-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L107)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [ChatRepository.kt:8-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L55)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

## Detailed Component Analysis

### Dependency Injection via AppGraph
AppGraph is a hand-wired object graph initialized once per platform. It constructs SettingsStore, ModelDownloader, DownloadRepository, ChatRepository, LlamaLlmEngine, and ChatViewModel. It also selects the SearchProvider based on settings and provides global utilities like ensureModelLoaded and firstLaunchAutoStart. Platform-specific GPU/KV cache behavior is resolved via expect/actual functions.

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
+ensureModelLoaded(model)
+firstLaunchAutoStart()
+setSearchEnabled(enabled)
}
class ChatViewModel
class LlamaLlmEngine
class ChatRepository
class SearchProvider
class NoopSearchProvider
class DuckDuckGoProvider
AppGraph --> ChatViewModel : "constructs"
AppGraph --> LlamaLlmEngine : "constructs"
AppGraph --> ChatRepository : "constructs"
AppGraph --> SearchProvider : "selects"
SearchProvider <|-- NoopSearchProvider
SearchProvider <|-- DuckDuckGoProvider
```

**Diagram sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [SearchProvider.kt:18-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L163)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

### Reactive UI Updates with StateFlow
ChatViewModel exposes a single StateFlow<ChatUiState>. The UI collects this flow and renders conversation messages, thinking sections, and streaming text. ViewModel updates are triggered by user actions (send, stop generation) and background events (stream chunks, errors).

```mermaid
sequenceDiagram
participant UI as "Compose UI"
participant VM as "ChatViewModel"
participant ENG as "LlamaLlmEngine"
participant NATIVE as "bonsai_bridge"
participant REPO as "ChatRepository"
UI->>VM : send(text)
VM->>REPO : save(user message)
VM->>ENG : streamTurn(history, params)
ENG->>NATIVE : generate(prompt, params, callback)
NATIVE-->>ENG : batch_cb(utf8)
ENG-->>VM : GenEvent.Chunk
VM->>VM : partitioner.push(...)
VM-->>UI : StateFlow update
NATIVE-->>ENG : Done/Error
ENG-->>VM : GenEvent.Done/Error
VM->>REPO : save(assistant message)
VM-->>UI : final StateFlow update
```

**Diagram sources**
- [ChatViewModel.kt:77-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L251)
- [LlamaLlmEngine.kt:61-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L134)
- [bonsai_bridge.h:45-56](file://native/bridge/bonsai_bridge.h#L45-L56)
- [ChatRepository.kt:36-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L55)

**Section sources**
- [ChatViewModel.kt:46-75](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L46-L75)
- [ChatViewModel.kt:77-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L251)

### Strategy Pattern for Search Providers
SearchProvider defines a simple interface with name and search(query, topK). NoopSearchProvider returns empty results when disabled or unavailable. DuckDuckGoProvider scrapes HTML endpoints with timeouts and regex extraction. RagAugmentor consumes hits, fetches pages, ranks, and builds a bounded context block with a notice on partial failure.

```mermaid
flowchart TD
Start(["augment(query)"]) --> Hits{"provider.search()"}
Hits --> |Empty| Notice["Return Augmentation with notice"]
Hits --> |Non-empty| Fetch["Fetch top pages with timeout"]
Fetch --> Rank["BM25-rank against query"]
Rank --> Build["Build context block (cap chars)"]
Build --> Return["Return Augmentation(contextBlock, sources)"]
```

**Diagram sources**
- [SearchProvider.kt:18-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L163)
- [RagAugmentor.kt:13-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L13-L43)

**Section sources**
- [SearchProvider.kt:18-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L163)
- [RagAugmentor.kt:13-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L13-L43)

### Native Integration Architecture (C ABI Boundary)
The stable C ABI in bonsai_bridge.h defines the contract between Kotlin and C++. It includes session handles, generation parameters, batch callbacks, template application, and last-error access. On Android, llama_jni.cpp registers native methods and marshals strings, arrays, and callbacks. The bridge implements session lifecycle, KV prefix reuse, sampler chain, batching, and cancellation.

```mermaid
sequenceDiagram
participant KOTLIN as "LlamaLlmEngine"
participant JNI as "llama_jni.cpp"
participant BRIDGE as "bonsai_bridge.cpp"
participant LLAMA as "llama.cpp"
KOTLIN->>JNI : nativeLoad(path, n_ctx, n_gpu_layers, flash_attn, kv_q8)
JNI->>BRIDGE : bonsai_load(...)
BRIDGE->>LLAMA : llama_model_load_from_file(...)
BRIDGE-->>JNI : handle (>0)
JNI-->>KOTLIN : handle
KOTLIN->>JNI : nativeGenerate(handle, prompt, params, callback)
JNI->>BRIDGE : bonsai_generate(handle, prompt, params, batch_cb, user)
BRIDGE->>LLAMA : llama_tokenize / llama_decode / llama_sampler_sample
BRIDGE-->>JNI : batch_cb(utf8)
JNI-->>KOTLIN : GenerateCallback.onBatch(bytes)
BRIDGE-->>JNI : generated count or -1
JNI-->>KOTLIN : result
```

**Diagram sources**
- [LlamaLlmEngine.kt:39-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L134)
- [llama_jni.cpp:52-191](file://native/jni/llama_jni.cpp#L52-L191)
- [bonsai_bridge.h:14-63](file://native/bridge/bonsai_bridge.h#L14-L63)
- [bonsai_bridge.cpp:133-362](file://native/bridge/bonsai_bridge.cpp#L133-L362)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

### Memory Management and Resource Cleanup
- Model loading uses a context-size ladder to fall back to smaller contexts if allocation fails.
- Session objects own model and context resources; destructors free them.
- Memory pressure triggers unload of the warm model; it reloads lazily on next turn.
- Android forwards trim-memory signals; iOS posts memory warnings to the shared bridge.

```mermaid
stateDiagram-v2
[*] --> Unloaded
Unloaded --> Loaded : "loadModel()"
Loaded --> Unloaded : "unload()"
Loaded --> Unloaded : "memory pressure"
Unloaded --> Loaded : "ensureModelLoaded()"
```

**Diagram sources**
- [AppGraph.kt:85-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L85-L90)
- [MainActivity.kt:26-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L26-L34)
- [iOSApp.swift:6-15](file://iosApp/iosApp/iOSApp.swift#L6-L15)
- [bonsai_bridge.cpp:159-176](file://native/bridge/bonsai_bridge.cpp#L159-L176)

**Section sources**
- [AppGraph.kt:85-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L85-L90)
- [MainActivity.kt:26-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L26-L34)
- [iOSApp.swift:6-15](file://iosApp/iosApp/iOSApp.swift#L6-L15)
- [bonsai_bridge.cpp:159-176](file://native/bridge/bonsai_bridge.cpp#L159-L176)

### Threading Model for Streaming Inference
- Exactly one inference dispatcher serializes all decode operations; llama contexts are not thread-safe for concurrent decoding.
- Generation runs on the inference dispatcher; cancel() flips an atomic flag and is safe from any thread.
- Token batches arrive coalesced natively (~8 tokens / 25 ms) and are conflated once more on the Kotlin side for smooth UI frames.

```mermaid
flowchart TD
Start(["streamTurn()"]) --> CheckHandle{"handle != 0?"}
CheckHandle --> |No| Error["Send GenEvent.Error('no model loaded')"]
CheckHandle --> |Yes| Dispatch["withContext(inferenceDispatcher)"]
Dispatch --> ApplyTemplate["applyTemplate(history)"]
ApplyTemplate --> Generate["generate(prompt, params, callback)"]
Generate --> Batches["batch_cb(utf8) -> GenEvent.Chunk"]
Generate --> Result{"result >= 0?"}
Result --> |Yes| Done["Send GenEvent.Done"]
Result --> |No| Err["Send GenEvent.Error(lastError)"]
Batches --> Conflate["conflate() for UI frame smoothing"]
Conflate --> Collect["UI collects Flow"]
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L134)

**Section sources**
- [LlamaLlmEngine.kt:26-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L134)

## Dependency Analysis
Components depend on well-defined interfaces and contracts:
- UI depends on AppGraph and ViewModel StateFlow.
- ViewModel depends on LlmEngine, ChatRepository, SettingsStore, and RagAugmentor.
- LlamaLlmEngine depends on LlamaNative (generated bindings) which maps to JNI and C ABI.
- SearchProvider is a strategy injected via AppGraph; RagAugmentor wraps it.

```mermaid
graph LR
UI["UI"] --> VM["ChatViewModel"]
VM --> ENG["LlmEngine"]
VM --> REPO["ChatRepository"]
VM --> RAG["RagAugmentor"]
RAG --> SP["SearchProvider"]
ENG --> JNI["JNI"]
JNI --> ABI["bonsai_bridge"]
APP["AppGraph"] --> VM
APP --> ENG
APP --> REPO
APP --> SP
```

**Diagram sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [SearchProvider.kt:18-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L163)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [SearchProvider.kt:18-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L163)

## Performance Considerations
- Context size ladder reduces allocation failures by trying n_ctx, n_ctx/2, n_ctx/4.
- Quantized KV cache halves memory footprint on Metal; Android CPU path keeps f16 KV until fork upgrade.
- Batched token emission (~8 tokens / 25 ms) plus Kotlin-side conflation yields smooth UI updates.
- Single inference dispatcher prevents concurrent decode contention.
- Platform-specific GPU offloading: iOS Metal offloads every layer; Android stock build runs CPU.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and mitigations:
- Model load failures: LlamaLlmEngine throws LlmException with last error from native bridge; UI surfaces error state.
- Prompt too long: Native bridge sets error when prompt exceeds context window; ViewModel catches and reports.
- Timeout during generation: ViewModel wraps collection with wall-clock cap; on timeout, sets error state.
- Search unavailability: RagAugmentor returns a notice; UI can explain degraded behavior.
- Memory pressure: AppGraph unloads model; ensureModelLoaded reloads lazily on next turn.

**Section sources**
- [LlamaLlmEngine.kt:39-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L134)
- [ChatViewModel.kt:119-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L251)
- [RagAugmentor.kt:13-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L13-L43)
- [AppGraph.kt:85-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L85-L90)

## Conclusion
Bonsai Chat employs a clean layered architecture with explicit boundaries: UI observes reactive state, business logic orchestrates workflows, data layer persists conversations, and native inference is isolated behind a stable C ABI. Hand-wired DI via AppGraph simplifies initialization and platform configuration. Strategy-based search providers enable flexible augmentation, while careful memory and threading management ensures robust performance on mobile devices. The two-stage native upgrade gate ensures safe transitions between stock and fork builds without Kotlin changes.

[No sources needed since this section summarizes without analyzing specific files]