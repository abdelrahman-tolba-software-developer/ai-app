# Data Flow Architecture

<cite>
**Referenced Files in This Document**
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
- [StreamPartitioner.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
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
This document explains how data moves through the application layers: user input, model download, web search augmentation, settings propagation, streaming generation, and conversation persistence. It focuses on the primary data pathways, error handling, retry mechanisms, and performance considerations for mobile devices.

## Project Structure
The data flow spans shared Kotlin modules that are platform-agnostic, with a thin native bridge to llama.cpp. The key layers are:
- UI layer (Kotlin Multiplatform UI) observes reactive state from view models.
- Domain layer orchestrates chat turns, search augmentation, and persistence.
- Engine layer abstracts native inference behind a stable interface.
- Native bridge exposes a C ABI boundary for loading, templating, generating, canceling, and unloading models.
- Download subsystem handles resumable downloads with SHA256 verification and atomic promotion.
- Search subsystem provides pluggable providers and BM25 reranking.
- Settings subsystem persists configuration and is consumed reactively by the domain layer.

```mermaid
graph TB
UI["UI Layer<br/>StateFlow observers"] --> VM["ChatViewModel<br/>turn orchestration"]
VM --> ENG["LlmEngine<br/>streamTurn()"]
ENG --> BRIDGE["LlamaNative<br/>C ABI"]
BRIDGE --> NATIVE["llama.cpp<br/>stock or fork"]
VM --> RAG["RagAugmentor<br/>search + BM25"]
RAG --> SP["SearchProvider<br/>DuckDuckGo / Noop"]
VM --> PART["StreamPartitioner<br/>thinking vs answer"]
VM --> PERSIST["ChatRepository<br/>JSON conversations"]
VM --> SETTINGS["SettingsStore<br/>settings.json"]
MODEL["ModelCatalog<br/>quant selection"] --> DOWN["ModelDownloader<br/>resumable + SHA256"]
DOWN --> FS["File System<br/>.part -> final rename"]
```

**Diagram sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [ModelDownloader.kt:39-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L347)
- [ModelCatalog.kt:64-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L160)
- [RagAugmentor.kt:19-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L158)
- [SearchProvider.kt:23-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L163)
- [AppSettings.kt:23-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L23-L44)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)
- [ChatRepository.kt:12-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L56)

**Section sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [ModelDownloader.kt:39-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L347)
- [RagAugmentor.kt:19-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L158)
- [SearchProvider.kt:23-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L163)
- [AppSettings.kt:23-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L23-L44)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)
- [ChatRepository.kt:12-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L56)
- [ModelCatalog.kt:64-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L160)

## Core Components
- ChatViewModel drives end-to-end turns: optional search augmentation, engine streaming, partitioning into thinking and answer, and persistence.
- LlamaLlmEngine serializes access to the native context, streams token batches, and applies backpressure via Flow conflation.
- ModelDownloader performs resumable downloads with ETag-aware Range requests, streaming SHA256 verification, and atomic promotion.
- RagAugmentor fetches top pages, chunks text, ranks with BM25, and assembles a bounded context block.
- StreamPartitioner splits raw assistant output into thinking trace and final answer using delimiter detection.
- SettingsStore persists AppSettings; ChatViewModel refreshes settings per turn and rebuilds augmentor when provider changes.
- ChatRepository persists conversations as JSON files under a dedicated directory.

**Section sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [ModelDownloader.kt:39-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L347)
- [RagAugmentor.kt:19-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L158)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)
- [AppSettings.kt:23-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L23-L44)
- [ChatRepository.kt:12-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L56)

## Architecture Overview
The system uses layered architecture with clear seams:
- UI observes StateFlow from ChatViewModel.
- ChatViewModel composes search augmentation, engine streaming, partitioning, and persistence.
- LlmEngine abstracts native inference; LlamaLlmEngine implements it with strict single-threaded access to the native context.
- ModelDownloader integrates with ModelCatalog quant selection and file system for safe downloads.
- Search abstraction allows pluggable providers; default DuckDuckGo implementation degrades gracefully.
- SettingsStore is read per turn and can be refreshed without restart.

```mermaid
sequenceDiagram
participant UI as "UI"
participant VM as "ChatViewModel"
participant RAG as "RagAugmentor"
participant SP as "SearchProvider"
participant ENG as "LlmEngine"
participant BR as "LlamaNative"
participant PART as "StreamPartitioner"
participant REPO as "ChatRepository"
UI->>VM : send(text, overrideSearchEnabled?)
VM->>VM : build history + system prompt
alt search enabled
VM->>RAG : augment(userText)
RAG->>SP : search(query, topK)
SP-->>RAG : List<SearchHit>
RAG-->>VM : Augmentation(contextBlock, sources, notice)
end
VM->>ENG : streamTurn(history, params)
ENG->>BR : generate(prompt, params) { onBatch }
BR-->>ENG : UTF-8 batches
loop until Done/Error
ENG-->>VM : GenEvent.Chunk(text)
VM->>PART : push(text)
PART-->>VM : Delta(thinking, answer)
VM-->>UI : update StateFlow
end
ENG-->>VM : GenEvent.Done or Error
VM->>REPO : save(updated conversation)
VM-->>UI : finalize state
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [SearchProvider.kt:23-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L26)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [StreamPartitioner.kt:40-58](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L40-L58)
- [ChatRepository.kt:36-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L43)

## Detailed Component Analysis

### User Input Flow: UI → ChatViewModel → LlamaLlmEngine → Native Bridge
- ChatViewModel constructs system prompt and message history, optionally augments with search results, then calls engine.streamTurn.
- LlamaLlmEngine serializes inference via a single-dispatcher limited parallelism, maps history to roles and contents, applies template, builds native parameters, and invokes generate.
- Token batches arrive as UTF-8 strings; the engine emits GenEvent.Chunk events, conflated for smooth UI frames. Errors propagate as GenEvent.Error; completion as GenEvent.Done.
- ChatViewModel partitions each chunk into thinking and answer, updates UI state, and persists the final result.

```mermaid
flowchart TD
Start(["send(text)"]) --> BuildHistory["Build system + history"]
BuildHistory --> CheckModel{"engine.isLoaded?"}
CheckModel --> |No| EnsureLoad["ensureModelLoaded()"]
EnsureLoad --> LoadOk{"load succeeded?"}
LoadOk --> |No| SetError["Set error state"]
LoadOk --> |Yes| MaybeRAG["Optional search augmentation"]
CheckModel --> |Yes| MaybeRAG
MaybeRAG --> Stream["engine.streamTurn(history, params)"]
Stream --> Partition["partitioner.push(chunk)"]
Partition --> UpdateUI["Update StateFlow"]
UpdateUI --> Done{"GenEvent.Done/Error?"}
Done --> |Done| Persist["Persist assistant message"]
Done --> |Error| PersistErr["Persist with error"]
Persist --> End(["Finalize UI"])
PersistErr --> End
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

**Section sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlmEngine.kt:33-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L46)

### Model Download Flow: ModelCatalog → ModelDownloader → File System with SHA256 Verification
- ModelCatalog defines model metadata including stock and fork quant files with expected SHA256 hashes.
- ModelDownloader selects the correct file based on useForkQuants, probes remote metadata, validates ETag, resumes partial downloads with Range requests, streams bytes while computing SHA256, retries with exponential backoff and jitter, verifies checksum, and atomically promotes .part to final.
- If checksum fails, the partial file is discarded and the UI can retry from persisted state.

```mermaid
flowchart TD
Select["Select file from ModelCatalog"] --> Probe["HEAD url, get ETag + size"]
Probe --> ResumeCheck{"partial exists + ETag matches?"}
ResumeCheck --> |Yes| Continue["Resume from .part"]
ResumeCheck --> |No| Restart["Delete stale .part, start fresh"]
Continue --> Fetch["GET with Range + If-Range"]
Restart --> Fetch
Fetch --> StreamWrite["Stream bytes to .part + update hasher"]
StreamWrite --> Progress["Emit progress + write state.json"]
Progress --> Retry{"Network error?"}
Retry --> |Yes| Backoff["Exponential backoff + jitter"]
Backoff --> Fetch
Retry --> |No| Verify["Verify SHA256"]
Verify --> Promote{"checksum OK?"}
Promote --> |Yes| AtomicRename["Atomic .part -> final + state.json"]
Promote --> |No| Discard["Discard .part, emit Failed"]
AtomicRename --> Complete(["Completed"])
Discard --> RetryUI(["Retry from persisted state"])
```

**Diagram sources**
- [ModelCatalog.kt:11-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L11-L16)
- [ModelCatalog.kt:64-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L160)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelDownloader.kt:252-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L347)

**Section sources**
- [ModelCatalog.kt:11-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L11-L16)
- [ModelCatalog.kt:64-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L160)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelDownloader.kt:252-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L347)

### Web Search Augmentation Flow: RagAugmentor → SearchProvider → BM25 Ranking → Context Assembly
- RagAugmentor queries SearchProvider for hits, fetches top pages concurrently with timeouts, chunks content, ranks with BM25, and assembles a bounded context block capped at ~4800 characters.
- DuckDuckGo provider scrapes HTML endpoints without API keys; failures degrade to empty lists and notices.
- bm25Rank computes term frequency-inverse document frequency scores over pre-chunked documents and returns ranked pairs.

```mermaid
flowchart TD
Query["User query"] --> Provider["SearchProvider.search(query, topK)"]
Provider --> Hits{"hits empty?"}
Hits --> |Yes| Notice1["Notice: search unavailable"]
Hits --> |No| FetchPages["Fetch top pages concurrently with timeout"]
FetchPages --> Usable{"usable content?"}
Usable --> |No| Snippets["Use snippets only"]
Usable --> |Yes| Chunk["Chunk text"]
Snippets --> Rank["bm25Rank(query, docs)"]
Chunk --> Rank
Rank --> Cap["buildContext(cap=4800 chars)"]
Cap --> Block["Assemble context block + sources"]
Block --> Return(["Augmentation(contextBlock, sources, notice?)"])
```

**Diagram sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)
- [RagAugmentor.kt:120-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L158)
- [SearchProvider.kt:23-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L26)
- [SearchProvider.kt:39-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L39-L95)

**Section sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)
- [RagAugmentor.kt:120-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L158)
- [SearchProvider.kt:23-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L26)
- [SearchProvider.kt:39-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L39-L95)

### Settings Change Propagation: SettingsStore → Reactive Updates
- SettingsStore reads/writes AppSettings as JSON; ChatViewModel loads settings per turn and refreshes them when needed.
- When the search provider changes, ChatViewModel.updateRag rebuilds the augmentor instance so subsequent turns use the new provider.
- Reasoning level influences wall-clock caps, token budgets, and whether thinking traces are produced.

```mermaid
flowchart TD
Load["SettingsStore.load()"] --> Apply["Apply active model, reasoning level, web search flag"]
Apply --> Turn["Per-turn usage in ChatViewModel"]
Turn --> Refresh["refreshSettings() on demand"]
Turn --> Rebuild{"provider changed?"}
Rebuild --> |Yes| UpdateRag["updateRag(next)"]
Rebuild --> |No| Continue["Continue with current augmentor"]
```

**Diagram sources**
- [AppSettings.kt:23-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L23-L44)
- [ChatViewModel.kt:41-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L41-L55)
- [ReasoningLevel.kt:35-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L83)

**Section sources**
- [AppSettings.kt:23-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L23-L44)
- [ChatViewModel.kt:41-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L41-L55)
- [ReasoningLevel.kt:35-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L83)

### Streaming Architecture: Kotlin Flow with Backpressure Handling
- LlamaLlmEngine.streamTurn wraps native generate in a callbackFlow, emitting GenEvent.Chunk for each batch, then Done or Error.
- A single inference dispatcher ensures serialized access to the native context; cancel flips the native abort flag safely from any thread.
- The Flow is conflate’d so UI frames receive the newest chunk per collector tick, smoothing rendering while preserving correctness.

```mermaid
sequenceDiagram
participant VM as "ChatViewModel"
participant ENG as "LlamaLlmEngine"
participant BR as "LlamaNative"
participant UI as "UI"
VM->>ENG : streamTurn(history, params)
ENG->>BR : generate(handle, prompt, params) { onBatch }
BR-->>ENG : onBatch(utf8_chunk)
ENG-->>VM : trySend(GenEvent.Chunk)
VM->>VM : partitioner.push(text)
VM-->>UI : StateFlow update
BR-->>ENG : finish or error
ENG-->>VM : GenEvent.Done or GenEvent.Error
VM-->>UI : finalize state
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)

**Section sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)

### Conversation Persistence and Thinking Trace Partitioning
- ChatRepository stores one JSON file per conversation under a dedicated directory; saves include messages, timestamps, and optional fields like thinking, sources, and error.
- StreamPartitioner detects delimiters to split raw assistant output into thinking and answer; it trims partial delimiters to avoid UI flicker and supports both streaming and offline split.
- Thinking traces are not included in the prompt history to keep token budgets low; they are stored separately in the assistant message and rendered as UI state.

```mermaid
flowchart TD
Raw["Raw assistant tokens"] --> Push["partitioner.push(chunk)"]
Push --> Detect{"delimiter found?"}
Detect --> |Yes| Split["answerStart = delimiter + len"]
Detect --> |No| HidePartial["hide partial delimiter tail"]
Split --> Current["currentThinking(), currentAnswer()"]
HidePartial --> Current
Current --> Finish["finish() -> (thinking, answer)"]
Finish --> Store["ChatRepository.save(conversation)"]
```

**Diagram sources**
- [StreamPartitioner.kt:40-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L40-L127)
- [ChatRepository.kt:36-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L43)
- [ChatViewModel.kt:213-233](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L213-L233)

**Section sources**
- [StreamPartitioner.kt:40-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L40-L127)
- [ChatRepository.kt:36-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L43)
- [ChatViewModel.kt:213-233](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L213-L233)

## Dependency Analysis
- ChatViewModel depends on LlmEngine, ChatRepository, SettingsStore, RagAugmentor, and StreamPartitioner.
- LlamaLlmEngine depends on LlamaNative and emits GenEvent types defined in LlmEngine.
- ModelDownloader depends on ModelCatalog for file metadata and uses platform HTTP client and FileSystem.
- RagAugmentor depends on SearchProvider and implements BM25 ranking locally.
- SettingsStore is independent and used by ChatViewModel for per-turn configuration.

```mermaid
graph LR
VM["ChatViewModel"] --> ENG["LlmEngine"]
VM --> REPO["ChatRepository"]
VM --> SET["SettingsStore"]
VM --> RAG["RagAugmentor"]
VM --> PART["StreamPartitioner"]
ENG --> BR["LlamaNative"]
RAG --> SP["SearchProvider"]
DOWN["ModelDownloader"] --> CAT["ModelCatalog"]
```

**Diagram sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [ModelDownloader.kt:39-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L347)
- [RagAugmentor.kt:19-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L158)
- [AppSettings.kt:23-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L23-L44)

**Section sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [ModelDownloader.kt:39-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L347)
- [RagAugmentor.kt:19-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L158)
- [AppSettings.kt:23-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L23-L44)

## Performance Considerations
- Large model files: ModelDownloader streams bytes, computes SHA256 incrementally, and uses atomic promotion to minimize disk churn. ETag-aware Range requests enable resume after interruptions. Exponential backoff with jitter prevents thundering herds during transient network issues.
- Streaming responses: LlamaLlmEngine uses a single inference dispatcher to serialize native decode, avoiding concurrency hazards. Token batches are already coalesced natively; Kotlin-side conflation reduces UI frame pressure.
- Memory and latency: Reasoning levels cap wall-clock seconds and token budgets; Quick mode minimizes latency by skipping thinking traces. Battery guard downgrades DEEP to EXTENDED when low battery and unplugged.
- Search overhead: Page fetching is concurrent with per-page timeouts; BM25 runs in-process with no extra model cost. Context assembly enforces a hard character cap to bound prompt size.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Generation errors: GenEvent.Error carries messages from native lastError or exceptions; ChatViewModel sets error state and persists it in the assistant message.
- Timeout handling: WithTimeout around streamTurn enforces per-level wall-clock caps; timeout produces a specific error message.
- Download failures: ModelDownloader emits Failed events with retryable flags; UI can retry from persisted state.json. Checksum mismatches discard .part and require full restart.
- Search degradation: Empty hits or failed page fetches produce notices; fallback to snippets or model knowledge keeps the flow non-fatal.
- Fork upgrade gate: Stock-path smoke test must pass before enabling PrismML fork quants; see native/PIN.md for the two-stage gate.

**Section sources**
- [ChatViewModel.kt:180-233](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L233)
- [ModelDownloader.kt:149-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L149-L250)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

## Conclusion
The data flow architecture cleanly separates concerns across UI, domain, engine, and native layers. Streaming with Kotlin Flow and careful backpressure ensures responsive UI even under heavy native workloads. Resumable downloads with SHA256 verification protect integrity for large model files. Search augmentation is robustly degraded and bounded to preserve prompt budgets. Settings changes propagate reactively, and thinking traces are partitioned from raw token streams for both UX and efficiency.

[No sources needed since this section summarizes without analyzing specific files]