# Core Features

<cite>
**Referenced Files in This Document**
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
- [ChatModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt)
- [RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [StreamPartitioner.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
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
This document explains the core features of Bonsai Chat: model management with a catalog and download manager, the chat engine with streaming token generation and conversation management, web search augmentation using RAG, and the thinking trace system with chain-of-thought processing. It covers purpose, implementation approach, configuration options, usage patterns, relationships between features, and performance considerations for mobile environments.

## Project Structure
Bonsai Chat is organized by feature modules under shared code, with platform-specific wiring at the entry points. Key areas include:
- Model catalog and downloader for GGUF assets
- Engine abstraction over native inference
- Chat orchestration (repository, view model)
- Search augmentation (RAG)
- Thinking trace partitioning and reasoning levels
- Settings persistence

```mermaid
graph TB
subgraph "App Wiring"
AG["AppGraph"]
AS["AppSettings / SettingsStore"]
end
subgraph "Model Management"
MC["ModelCatalog"]
MD["ModelDownloader"]
end
subgraph "Chat Engine"
LE["LlmEngine (interface)"]
LLE["LlamaLlmEngine"]
CM["ChatModels"]
CR["ChatRepository"]
CVM["ChatViewModel"]
end
subgraph "Search Augmentation"
SP["SearchProvider"]
RA["RagAugmentor"]
end
subgraph "Thinking Trace"
RL["ReasoningLevel"]
SPN["StreamPartitioner"]
end
AG --> AS
AG --> MC
AG --> MD
AG --> LE
AG --> CVM
CVM --> LE
CVM --> CR
CVM --> RA
CVM --> RL
CVM --> SPN
RA --> SP
LLE --> LE
```

**Diagram sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:25-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L366)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [ChatRepository.kt:1-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L1-L56)
- [ChatModels.kt:1-50](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L1-L50)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [StreamPartitioner.kt:1-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L138)
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:25-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L366)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [ChatRepository.kt:1-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L1-L56)
- [ChatModels.kt:1-50](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L1-L50)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [StreamPartitioner.kt:1-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L138)
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)

## Core Components
- Model Catalog and Downloader: Central registry of models with stock and fork quantization variants, plus a resumable, checksum-verified downloader that persists partial state and supports retry/backoff.
- Chat Engine: Abstracts native inference behind a streaming interface; serializes access to the native context and coalesces tokens for smooth UI updates.
- Chat Orchestration: Manages conversations, persists messages, builds prompts, runs streaming turns, partitions thinking traces, and integrates optional web search augmentation.
- Web Search Augmentation (RAG): Pluggable providers, BM25 ranking, bounded context injection, and graceful degradation when network or parsing fails.
- Thinking Trace System: Chain-of-thought delimiters, stream partitioning into thinking vs answer, and multi-level reasoning budgets with wall-clock caps.

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:25-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L366)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [StreamPartitioner.kt:1-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L138)
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)

## Architecture Overview
The app wires components once at startup, exposes a global graph, and lets the UI observe state flows. The chat turn pipeline composes search augmentation, engine streaming, and thinking partitioning.

```mermaid
sequenceDiagram
participant UI as "UI"
participant AG as "AppGraph"
participant CVM as "ChatViewModel"
participant RA as "RagAugmentor"
participant SP as "SearchProvider"
participant LE as "LlmEngine"
participant LLE as "LlamaLlmEngine"
participant CR as "ChatRepository"
UI->>AG : init()
AG->>CVM : construct with engine, repo, settings, rag
UI->>CVM : send(userText, overrideSearchEnabled?)
CVM->>CVM : build system prompt + history
alt search enabled
CVM->>RA : augment(userText)
RA->>SP : search(query, topK)
SP-->>RA : hits
RA-->>CVM : augmentation(contextBlock, sources, notice)
end
CVM->>LE : streamTurn(history, params)
LE->>LLE : generate(prompt, params)
loop streaming
LLE-->>CVM : GenEvent.Chunk(text)
CVM->>CVM : StreamPartitioner.push(text)
CVM-->>UI : update streaming states
end
LLE-->>CVM : GenEvent.Done/Error
CVM->>CR : save(conversation)
CVM-->>UI : settled state
```

**Diagram sources**
- [AppGraph.kt:56-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L133)
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [SearchProvider.kt:23-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L95)
- [LlmEngine.kt:33-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L46)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [ChatRepository.kt:36-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L43)

## Detailed Component Analysis

### Model Management: Catalog and Download Manager
Purpose:
- Provide a single source of truth for available models, their repositories, file names, sizes, and checksums.
- Support both mainline-compatible stock quantizations and future fork-only packings.
- Offer a robust downloader with resume, progress, retries, and verification.

Key behaviors:
- Catalog maps user-facing model identifiers to Hugging Face repos and files, including stock and fork variants.
- Downloader selects the appropriate file based on a switch for fork quants, probes remote metadata, resumes from partial state, streams with backoff, verifies SHA-256 when available, and atomically promotes the final file.

Configuration:
- `useForkQuants` toggles selection between stock and fork files.
- `ModelConfig` controls context size, GPU layers, flash attention, and KV cache quantization.
- Platform expects determine GPU offload and KV quantization defaults.

Usage patterns:
- Auto-select recommended model on first launch based on device RAM.
- Ensure model is loaded lazily before first turn; unload on memory pressure.

```mermaid
flowchart TD
Start(["Start download"]) --> Probe["HEAD request<br/>resolve URL, ETag, Content-Length"]
Probe --> Exists{"Final file exists?"}
Exists --> |Yes| Done(["Completed"])
Exists --> |No| ResumeCheck{"Partial .part exists?"}
ResumeCheck --> |Yes| ValidateETag{"ETag matches saved?"}
ValidateETag --> |Yes| Continue["Resume from bytesDone"]
ValidateETag --> |No| Restart["Delete .part, restart"]
ResumeCheck --> |No| StartFetch["GET with Range if needed"]
Continue --> Stream["Stream chunks,<br/>update hasher,<br/>emit progress/state"]
Restart --> Stream
Stream --> Verify["Verify SHA-256 (if known)"]
Verify --> Promote["Atomic rename .part -> final<br/>write state.json"]
Promote --> Done
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelCatalog.kt:40-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L161)
- [AppGraph.kt:119-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L119-L133)

Practical example:
- Switching models: select a different `BonsaiModelId`, then call ensure load; the downloader resolves the correct file path and loads it via the engine.
- Resuming interrupted downloads: the downloader persists state and resumes automatically on retry.

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:25-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L366)
- [AppGraph.kt:107-149](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L107-L149)

### Chat Engine: Streaming Token Generation and Conversation Management
Purpose:
- Provide a thread-safe, streaming interface to native inference.
- Manage conversation history, prompt templating, and token streaming.
- Persist conversations and manage UI state during generation.

Key behaviors:
- Exactly one inference dispatcher serializes access to the native context.
- Tokens are streamed as events and conflated for smooth UI frames.
- Turn parameters map from reasoning levels, including sampling knobs and stop tags.
- Conversation repository stores JSON per conversation; view model orchestrates the full turn lifecycle.

Configuration:
- `ModelConfig`: context tokens, GPU layers, flash attention, quantized KV cache.
- `TurnParams`: temperature, topP, topK, minP, penalties, repeat window, max tokens, stop tags.
- Reasoning levels define budgets, wall-clock caps, and whether thinking is enabled.

Usage patterns:
- Lazy model loading before first turn; unload on memory pressure.
- Optional search augmentation injected into the system prompt.
- Partitioned thinking vs answer output persisted separately.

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
-handle : Long
+loadModel(...)
+streamTurn(...)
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
class TurnParams {
+temperature : Float
+topP : Float
+topK : Int
+minP : Float
+presencePenalty : Float
+repeatPenalty : Float
+repeatLastN : Int
+maxTokens : Int
+stopTags : String[]
}
class ModelConfig {
+contextTokens : Int
+gpuLayers : Int
+flashAttention : Boolean
+quantizedKvCache : Boolean
}
LlamaLlmEngine ..|> LlmEngine
GenEvent <|-- Chunk
GenEvent <|-- Done
GenEvent <|-- Error
LlamaLlmEngine --> TurnParams : "uses"
LlamaLlmEngine --> ModelConfig : "uses"
```

**Diagram sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)

Practical example:
- Streaming responses: collect the flow of `GenEvent`s; each chunk updates the UI; errors and completion terminate the stream.
- Stopping generation: cancel the engine and the turn job.

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [ChatRepository.kt:1-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L1-L56)
- [ChatModels.kt:1-50](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L1-L50)

### Web Search Augmentation with RAG
Purpose:
- Enrich answers with recent web information without requiring API keys.
- Rank and inject a bounded context block while preserving graceful degradation.

Key behaviors:
- Pluggable `SearchProvider`; default DuckDuckGo HTML endpoint returns hits with snippets.
- Fetch top pages concurrently, strip HTML, chunk text, rank with BM25, and assemble a bounded context block.
- Failures emit a notice; UI can explain “answering from model knowledge only.”

Configuration:
- Global toggle controlled via settings; provider swapped at runtime.
- Max pages, max context characters, and page fetch timeout tune behavior.

Usage patterns:
- Toggle search in settings; the augmentor is rebuilt and injected into the chat view model.
- During a turn, augmentation is optional and its notice is surfaced to the UI.

```mermaid
flowchart TD
Q(["Query"]) --> Hits["SearchProvider.search(topK)"]
Hits --> Empty{"Hits empty?"}
Empty --> |Yes| Notice1["Notice: search unavailable"]
Empty --> |No| Fetch["Fetch top pages concurrently<br/>with timeout"]
Fetch --> Usable{"Any usable content?"}
Usable --> |No| Snippets["Use snippets only"]
Usable --> |Yes| Chunk["Chunk text"]
Chunk --> Rank["BM25 rank query vs docs"]
Rank --> Build["Build context block up to cap"]
Build --> Inject["Inject into system prompt"]
Snippets --> Notice2["Notice: no readable content"]
Inject --> End(["Augmentation returned"])
Notice1 --> End
Notice2 --> End
```

**Diagram sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [SearchProvider.kt:39-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L39-L95)
- [AppGraph.kt:96-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L96-L105)

Practical example:
- Enable web search in settings; subsequent turns will attempt augmentation and surface any notices. If network fails, the assistant still responds using model knowledge.

**Section sources**
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [AppGraph.kt:96-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L96-L105)

### Thinking Trace System with Chain-of-Thought Processing
Purpose:
- Produce an interpretable reasoning trace alongside the final answer.
- Respect reasoning depth levels with token budgets and wall-clock caps.

Key behaviors:
- Delimiters mark the boundary between thinking and answer; the partitioner splits the raw stream accordingly.
- Fallback prompt mode asks the model to open/close thinking sections; the partitioner strips the open tag and detects close markers.
- Reasoning levels map to sampling parameters, budgets, and timeouts.

Configuration:
- `ReasoningLevel` defines thinking enablement, budgets, wall-clock seconds, and draft N (MTP knobs reserved for future fork).
- `StreamPartitioner` handles incremental splitting and delta emission.

Usage patterns:
- Select reasoning level in settings; the view model uses it to build prompt hints and turn parameters.
- UI shows thinking section collapsed once the answer begins streaming.

```mermaid
flowchart TD
S(["Stream chunk"]) --> Append["Append to buffer"]
Append --> Detect{"Delimiter found?"}
Detect --> |Yes| Split["Set answer start after delimiter"]
Detect --> |No| Hide["Hide partial delimiter tail"]
Split --> Emit["Emit delta(thinking, answer)"]
Hide --> Emit
Emit --> Finish["On done: finish() -> (thinking, answer)"]
```

**Diagram sources**
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)
- [ReasoningLevel.kt:29-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L29-L83)
- [ChatViewModel.kt:155-206](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L155-L206)

Practical example:
- Deep reasoning: higher budgets and longer wall-clock cap; battery guard downgrades to Extended when low power.
- Quick reasoning: direct answer with lower latency.

**Section sources**
- [StreamPartitioner.kt:1-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L138)
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)

## Dependency Analysis
High-level dependencies:
- AppGraph wires settings, downloader, download repository, chat repository, engine, and chat view model; it also manages search provider switching and memory-pressure handling.
- ChatViewModel depends on engine, repository, settings, RAG augmentor, and reasoning level; it orchestrates the turn pipeline.
- RagAugmentor depends on a pluggable SearchProvider and HTTP client utilities.
- LlamaLlmEngine depends on the native bridge and enforces serialized inference.

```mermaid
graph LR
AG["AppGraph"] --> AS["SettingsStore"]
AG --> MD["ModelDownloader"]
AG --> CR["ChatRepository"]
AG --> LE["LlmEngine"]
AG --> CVM["ChatViewModel"]
CVM --> LE
CVM --> CR
CVM --> RA["RagAugmentor"]
CVM --> RL["ReasoningLevel"]
RA --> SP["SearchProvider"]
LLE["LlamaLlmEngine"] --> LE
```

**Diagram sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)

## Performance Considerations
- Native inference serialization: exactly one inference dispatcher prevents concurrent decode and avoids deadlocks; token batches are already coalesced natively and further conflated on the Kotlin side for smooth UI frames.
- Memory management: lazy model loading, automatic unload on memory pressure, and platform-aware GPU layer and KV cache quantization settings reduce peak memory usage.
- Download efficiency: resumable downloads with ETag validation, exponential backoff with jitter, and atomic promotion minimize rework and corruption risk.
- RAG cost control: BM25 reranking is pure Kotlin with zero model cost; context block is hard-capped to preserve prompt budget and KV cache headroom.
- Mobile constraints: quick vs extended vs deep reasoning levels balance latency, token budgets, and wall-clock caps; battery guard downgrades deep reasoning when unplugged and low on charge.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and remedies:
- Model not downloaded: ensure the active model’s file exists; use the downloader to start or resume; verify catalog hashes and URLs.
- Network failures during search: RAG degrades gracefully; check connectivity and consider disabling web search temporarily.
- Generation timeouts: adjust reasoning level or wall-clock cap; ensure sufficient device resources and stable network for search augmentation.
- Partial downloads stuck: the downloader persists state; cancel and retry to restart from the last checkpoint; verify disk space and permissions.

Operational tips:
- Use `activeModelReady()` to gate UI actions until weights exist.
- Observe `searchNotice` to inform users when search is unavailable or degraded.
- Monitor `error` fields in UI state for generation failures and display actionable messages.

**Section sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [AppGraph.kt:107-149](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L107-L149)

## Conclusion
Bonsai Chat’s core features form a cohesive pipeline: a robust model catalog and downloader supply GGUF assets; the chat engine streams tokens safely through a native bridge; optional web search augments prompts with ranked excerpts; and the thinking trace system separates reasoning from answers with configurable depth. Configuration centers around settings and reasoning levels, while performance is tuned for mobile through lazy loading, memory pressure handling, capped context, and serialized inference. Together, these components deliver responsive, extensible, and resilient on-device AI chat experiences.

[No sources needed since this section summarizes without analyzing specific files]