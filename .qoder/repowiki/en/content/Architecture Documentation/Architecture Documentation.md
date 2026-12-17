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
- [VoiceSession.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/VoiceSession.kt)
- [SpeechController.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt)
- [NaturalVoice.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt)
- [PhononVoicePack.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt)
- [Phonon.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Phonon.android.kt)
- [Phonon.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/speech/Phonon.ios.kt)
</cite>

## Update Summary
**Changes Made**
- Updated AppGraph section to document complete voice ecosystem integration including VoiceSession, VoicePackStore, and VoiceRouter
- Enhanced memory management section with proper engine eviction logic for model switching mid-turn and memory pressure scenarios
- Added new Voice Ecosystem section documenting hands-free operation components
- Updated dependency injection diagrams to include voice components
- Enhanced threading model documentation with voice session coordination

## Table of Contents
1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Core Components](#core-components)
4. [Architecture Overview](#architecture-overview)
5. [Detailed Component Analysis](#detailed-component-analysis)
6. [Voice Ecosystem Integration](#voice-ecosystem-integration)
7. [Dependency Analysis](#dependency-analysis)
8. [Performance Considerations](#performance-considerations)
9. [Troubleshooting Guide](#troubleshooting-guide)
10. [Conclusion](#conclusion)

## Introduction
This document describes the Bonsai Chat system architecture across UI, business logic, data, and native inference layers. It explains the layered design, component interaction patterns (hand-wired dependency injection via AppGraph, StateFlow-driven reactive UI updates, and strategy-based search providers), and the native integration boundary defined by bonsai_bridge.h that separates Kotlin from C++ implementations. The system now includes a complete voice ecosystem with hands-free operation, natural TTS capabilities, and enhanced memory management for mobile constraints. It also covers data flows, memory management strategies for mobile constraints, threading model for streaming inference, and cross-cutting concerns such as error handling, logging, and resource cleanup.

## Project Structure
The project is organized into platform-specific entry points, a shared Kotlin multiplatform module containing UI, domain, data, and engine abstractions, and a native layer exposing a narrow C ABI over llama.cpp. The voice ecosystem integrates seamlessly with the existing architecture through SpeechController, VoiceSession, and PhononTtsEngine components.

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
S_VOICE["Voice: VoiceSession + SpeechController"]
S_TTS["TTS: VoiceRouter + PhononTtsEngine"]
S_PACK["Storage: VoicePackStore"]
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
S_GRAPH --> S_VOICE
S_VOICE --> S_TTS
S_TTS --> S_PACK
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
- [AppGraph.kt:41-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L41-L311)
- [VoiceSession.kt:27-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/VoiceSession.kt#L27-L147)
- [SpeechController.kt:29-188](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L188)
- [NaturalVoice.kt:143-181](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L143-L181)
- [PhononVoicePack.kt:59-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L59-L131)

**Section sources**
- [MainActivity.kt:10-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L34)
- [iOSApp.swift:1-30](file://iosApp/iosApp/iOSApp.swift#L1-L30)
- [App.kt:31-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L107)
- [AppGraph.kt:41-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L41-L311)

## Core Components
- UI Layer (Jetpack Compose): Root composable orchestrates navigation between Model Picker, Download Progress, Chat, and Settings screens. It observes download states and active model readiness through AppGraph.
- Business Logic Layer: ChatViewModel coordinates turn lifecycle, optional RAG augmentation, streaming partitioning, and persistence. It exposes a single StateFlow consumed by the UI.
- Data Layer: ChatRepository persists conversations to JSON files under a root directory using Okio and kotlinx.serialization.
- Native Inference Layer: LlamaLlmEngine implements LlmEngine and bridges to native code via a stable C ABI (bonsai_bridge.h). The JNI wrapper registers methods and marshals callbacks for streaming batches.
- Voice Ecosystem Layer: VoiceSession manages hands-free operation loop, SpeechController coordinates OS and natural TTS engines, VoiceRouter switches between synthesis backends, and VoicePackStore manages Phonon checkpoint lifecycle.

Key responsibilities:
- AppGraph wires dependencies once per platform entry point and exposes settings, downloads, chat, engine, search provider, and complete voice ecosystem.
- LlamaLlmEngine serializes inference on a single dispatcher, streams token batches, and manages load/unload/cancel lifecycles with enhanced memory pressure handling.
- ChatViewModel drives end-to-end turns with timeout, partitioning, error propagation, and voice session coordination.
- VoiceSession implements the four-state hands-free loop (LISTENING → THINKING → SPEAKING → LISTENING) with barge-in support.
- SearchProvider strategy enables pluggable web search; RagAugmentor builds bounded context blocks.

**Section sources**
- [App.kt:31-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L107)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [ChatRepository.kt:8-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L55)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [SearchProvider.kt:18-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L163)
- [RagAugmentor.kt:13-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L13-L43)
- [AppGraph.kt:41-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L41-L311)
- [VoiceSession.kt:27-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/VoiceSession.kt#L27-L147)
- [SpeechController.kt:29-188](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L188)

## Architecture Overview
The system follows a layered architecture with clear separation of concerns:
- UI Layer: Jetpack Compose screens observe StateFlow from ViewModel.
- Business Layer: ViewModels orchestrate use cases, coordinate repositories and engines, and manage UI state.
- Data Layer: Repositories abstract file storage and serialization.
- Engine Layer: LlmEngine abstraction isolates native inference details.
- Voice Layer: VoiceSession provides hands-free operation, SpeechController coordinates TTS/STT engines, VoiceRouter handles backend switching.
- Native Layer: Stable C ABI (bonsai_bridge.h) decouples Kotlin from C++ implementation, enabling stock vs fork swaps without Kotlin changes.

```mermaid
graph TB
UI["Compose UI<br/>App + Screens"] --> VM["ChatViewModel"]
VM --> REPO["ChatRepository"]
VM --> ENG["LlmEngine (interface)"]
VM --> VOICE["VoiceSession"]
VOICE --> SPEECH["SpeechController"]
SPEECH --> ROUTER["VoiceRouter"]
ROUTER --> NATURAL["PhononTtsEngine"]
ROUTER --> OS["OS TTS"]
NATURAL --> PACK["VoicePackStore"]
ENG --> IMPL["LlamaLlmEngine"]
IMPL --> JNI["JNI Wrapper<br/>llama_jni.cpp"]
JNI --> ABI["bonsai_bridge.h/.cpp"]
ABI --> LLAMA["llama.cpp (vendored)"]
VM --> SEARCH["SearchProvider (strategy)"]
SEARCH --> RAG["RagAugmentor"]
APPGRAPH["AppGraph (DI)"] --> VM
APPGRAPH --> ENG
APPGRAPH --> REPO
APPGRAPH --> VOICE
APPGRAPH --> SEARCH
```

**Diagram sources**
- [App.kt:31-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L107)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [ChatRepository.kt:8-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L8-L55)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [VoiceSession.kt:27-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/VoiceSession.kt#L27-L147)
- [SpeechController.kt:29-188](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L188)
- [NaturalVoice.kt:143-181](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L143-L181)
- [PhononVoicePack.kt:59-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L59-L131)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [AppGraph.kt:41-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L41-L311)

## Detailed Component Analysis

### Dependency Injection via AppGraph
AppGraph is a hand-wired object graph initialized once per platform. It constructs SettingsStore, ModelDownloader, DownloadRepository, ChatRepository, LlamaLlmEngine, ChatViewModel, and the complete voice ecosystem including VoiceSession, SpeechController, VoiceRouter, and VoicePackStore. It also selects the SearchProvider based on settings and provides global utilities like ensureModelLoaded and firstLaunchAutoStart. Platform-specific GPU/KV cache behavior is resolved via expect/actual functions.

**Updated** Enhanced with complete voice ecosystem integration including hands-free operation, natural TTS, and memory pressure handling.

```mermaid
classDiagram
class AppGraph {
+settingsStore
+downloader
+downloadRepo
+chatRepo
+engine
+chat
+speech
+voice
+voicePack
+searchProvider
+init()
+ensureModelLoaded(model)
+firstLaunchAutoStart()
+setSearchEnabled(enabled)
+releaseSpeech()
+updateSettings(next)
}
class ChatViewModel
class LlamaLlmEngine
class ChatRepository
class VoiceSession
class SpeechController
class VoiceRouter
class VoicePackStore
class SearchProvider
class NoopSearchProvider
class DuckDuckGoProvider
AppGraph --> ChatViewModel : "constructs"
AppGraph --> LlamaLlmEngine : "constructs"
AppGraph --> ChatRepository : "constructs"
AppGraph --> VoiceSession : "constructs"
AppGraph --> SpeechController : "constructs"
AppGraph --> VoiceRouter : "constructs"
AppGraph --> VoicePackStore : "constructs"
AppGraph --> SearchProvider : "selects"
SearchProvider <|-- NoopSearchProvider
SearchProvider <|-- DuckDuckGoProvider
```

**Diagram sources**
- [AppGraph.kt:41-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L41-L311)
- [SearchProvider.kt:18-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L163)

**Section sources**
- [AppGraph.kt:41-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L41-L311)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

### Reactive UI Updates with StateFlow
ChatViewModel exposes a single StateFlow<ChatUiState>. The UI collects this flow and renders conversation messages, thinking sections, and streaming text. ViewModel updates are triggered by user actions (send, stop generation) and background events (stream chunks, errors). Voice mode integrates through onAudioInterrupt, onAnswerReady, and onTurnFinished callbacks that coordinate with VoiceSession state.

```mermaid
sequenceDiagram
participant UI as "Compose UI"
participant VM as "ChatViewModel"
participant VOICE as "VoiceSession"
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
VM->>VOICE : onTurnEnded(answer)
VOICE->>VOICE : state = SPEAKING
VOICE->>VOICE : speech.speakNow(answer)
VM-->>UI : final StateFlow update
```

**Diagram sources**
- [ChatViewModel.kt:77-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L251)
- [VoiceSession.kt:100-116](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/VoiceSession.kt#L100-L116)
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
Enhanced memory management now includes proper engine eviction logic for model switching mid-turn and memory pressure scenarios. The system uses a context-size ladder to fall back to smaller contexts if allocation fails. Session objects own model and context resources; destructors free them. Memory pressure triggers unload of the warm model; it reloads lazily on next turn. Natural voice goes first for cheaper reload. A turn already in flight is left alone to avoid "no model loaded" errors.

**Updated** Enhanced with proper engine eviction logic and pending eviction handling for mid-turn model switching.

```mermaid
stateDiagram-v2
[*] --> Unloaded
Unloaded --> Loaded : "loadModel()"
Loaded --> Unloaded : "unload()"
Loaded --> PendingEviction : "memory pressure during turn"
PendingEviction --> Unloaded : "turn ends + engineIdle()"
Loaded --> Unloaded : "model switch mid-turn"
Unloaded --> Loaded : "ensureModelLoaded()"
```

**Diagram sources**
- [AppGraph.kt:152-190](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L152-L190)
- [MainActivity.kt:26-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L26-L34)
- [iOSApp.swift:6-15](file://iosApp/iosApp/iOSApp.swift#L6-L15)
- [bonsai_bridge.cpp:159-176](file://native/bridge/bonsai_bridge.cpp#L159-L176)

**Section sources**
- [AppGraph.kt:152-190](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L152-L190)
- [MainActivity.kt:26-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L26-L34)
- [iOSApp.swift:6-15](file://iosApp/iosApp/iOSApp.swift#L6-L15)
- [bonsai_bridge.cpp:159-176](file://native/bridge/bonsai_bridge.cpp#L159-L176)

### Threading Model for Streaming Inference
Enhanced threading model now coordinates voice sessions with inference operations. Exactly one inference dispatcher serializes all decode operations; llama contexts are not thread-safe for concurrent decoding. Generation runs on the inference dispatcher; cancel() flips an atomic flag and is safe from any thread. Token batches arrive coalesced natively (~8 tokens / 25 ms) and are conflated once more on the Kotlin side for smooth UI frames. Voice sessions coordinate with inference through engineIdle() checks to prevent conflicts.

**Updated** Enhanced with voice session coordination and engine idle detection.

```mermaid
flowchart TD
Start(["streamTurn()"]) --> CheckHandle{"handle != 0?"}
CheckHandle --> |No| Error["Send GenEvent.Error('no model loaded')"]
CheckHandle --> |Yes| Dispatch["withContext(inferenceDispatcher)"]
Dispatch --> CheckIdle{"engineIdle()?"}
CheckIdle --> |No| Wait["Wait for turn completion"]
CheckIdle --> |Yes| ApplyTemplate["applyTemplate(history)"]
ApplyTemplate --> Generate["generate(prompt, params, callback)"]
Generate --> Batches["batch_cb(utf8) -> GenEvent.Chunk"]
Generate --> Result{"result >= 0?"}
Result --> |Yes| Done["Send GenEvent.Done"]
Result --> |No| Err["Send GenEvent.Error(lastError)"]
Batches --> Conflate["conflate() for UI frame smoothing"]
Conflate --> Collect["UI collects Flow"]
Wait --> TurnEnd["onTurnSettled()"]
TurnEnd --> EvictCheck{"pendingEviction?"}
EvictCheck --> |Yes| Evict["evictEngine()"]
EvictCheck --> |No| Continue["Continue"]
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L134)
- [AppGraph.kt:172-190](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L172-L190)

**Section sources**
- [LlamaLlmEngine.kt:26-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L134)
- [AppGraph.kt:172-190](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L172-L190)

## Voice Ecosystem Integration

### Hands-Free Voice Loop
VoiceSession implements a four-state hands-free loop: LISTENING → THINKING → SPEAKING → LISTENING. It supports barge-in behavior where tapping interrupts current operations and opens the mic. The loop only continues on success, preventing noisy rooms from keeping the mic cycling. One turn at a time ensures answers don't overlap with new requests.

```mermaid
stateDiagram-v2
[*] --> IDLE
IDLE --> LISTENING : "open()"
LISTENING --> THINKING : "final transcript"
THINKING --> SPEAKING : "answer ready"
SPEAKING --> LISTENING : "played out completely"
LISTENING --> PAUSED : "silence/failure/pause"
THINKING --> PAUSED : "stop/interrupted"
SPEAKING --> PAUSED : "barge-in"
PAUSED --> LISTENING : "tap to retry"
PAUSED --> IDLE : "close()"
SPEAKING --> IDLE : "close()"
THINKING --> IDLE : "close()"
LISTENING --> IDLE : "close()"
```

**Diagram sources**
- [VoiceSession.kt:7-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/VoiceSession.kt#L7-L147)

### Speech Controller Coordination
SpeechController owns both OS voice engines and implements the rules for using them together. It supports barge-in in both directions (listening cancels playback and vice versa), one reply at a time, prevents leaving the mic open with timeout protection, and treats empty transcripts as notices rather than text.

```mermaid
flowchart TD
Speak(["speakNow(text)"]) --> Chunks{"speechChunks(text)"}
Chunks --> |Empty| Notice["postNotice('Nothing to read')"]
Chunks --> |Valid| StopListen["stopListening()"]
StopListen --> CancelSpeech["cancelSpeech()"]
CancelSpeech --> LaunchJob["launch speak job"]
LaunchJob --> SpeakChunks["speak each chunk"]
SpeakChunks --> Complete{"completed?"}
Complete --> |Yes| ClearState["clear speaking state"]
Complete --> |No| HandleError["handle SpeechUnavailableException"]
```

**Diagram sources**
- [SpeechController.kt:72-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L72-L103)

### Natural TTS with Phonon
PhononTtsEngine provides lazy loading of the ~65 MB Phonon checkpoint, idle unloading after 30 seconds of silence, and immediate trimming on memory pressure. VoiceRouter switches between OS and natural TTS based on user preference and availability, falling back gracefully when natural voice fails.

```mermaid
flowchart TD
Request(["speak(text)"]) --> CheckNatural{"useNatural()?"}
CheckNatural --> |No| UseOS["Use OS TTS"]
CheckNatural --> |Yes| LoadPhonon{"phonon loaded?"}
LoadPhonon --> |No| LoadModel["load checkpoint"]
LoadModel --> SpeakNatural["speak with Phonon"]
LoadPhonon --> |Yes| SpeakNatural
SpeakNatural --> Success{"success?"}
Success --> |Yes| Complete["complete"]
Success --> |No| Fallback["fallback to OS voice"]
Fallback --> Complete
UseOS --> Complete
```

**Diagram sources**
- [NaturalVoice.kt:67-181](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L67-L181)

### Voice Pack Management
VoicePackStore manages the Phonon checkpoint lifecycle through the same resumable, SHA-256-verified ModelDownloader used for GGUF models. It tracks download progress, handles failures gracefully, and provides state transitions from NotDownloaded to Ready or Failed.

```mermaid
flowchart TD
Init(["refresh()"]) --> CheckRuntime{"runtime available?"}
CheckRuntime --> |No| Unsupported["VoicePackState.Unsupported"]
CheckRuntime --> |Yes| CheckFiles{"all files present?"}
CheckFiles --> |Yes| Ready["VoicePackState.Ready"]
CheckFiles --> |No| NotDownloaded["VoicePackState.NotDownloaded"]
NotDownloaded --> Download["download()"]
Download --> Sequential["download files sequentially"]
Sequential --> Verify["verify checksums"]
Verify --> Success{"all verified?"}
Success --> |Yes| Ready
Success --> |No| Failed["VoicePackState.Failed"]
```

**Diagram sources**
- [PhononVoicePack.kt:59-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L59-L131)

**Section sources**
- [VoiceSession.kt:27-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/VoiceSession.kt#L27-L147)
- [SpeechController.kt:29-188](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L188)
- [NaturalVoice.kt:67-181](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L67-L181)
- [PhononVoicePack.kt:59-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L59-L131)
- [Phonon.android.kt:42-61](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Phonon.android.kt#L42-L61)
- [Phonon.ios.kt:11-19](file://shared/src/iosMain/kotlin/com/bonsai/chat/speech/Phonon.ios.kt#L11-L19)

## Dependency Analysis
Components depend on well-defined interfaces and contracts:
- UI depends on AppGraph and ViewModel StateFlow.
- ViewModel depends on LlmEngine, ChatRepository, SettingsStore, RagAugmentor, and VoiceSession.
- VoiceSession depends on SpeechController which coordinates TTS/STT engines.
- LlamaLlmEngine depends on LlamaNative (generated bindings) which maps to JNI and C ABI.
- SearchProvider is a strategy injected via AppGraph; RagAugmentor wraps it.
- VoicePackStore depends on ModelDownloader for checkpoint management.

**Updated** Enhanced with voice ecosystem dependencies.

```mermaid
graph LR
UI["UI"] --> VM["ChatViewModel"]
VM --> ENG["LlmEngine"]
VM --> REPO["ChatRepository"]
VM --> RAG["RagAugmentor"]
VM --> VOICE["VoiceSession"]
VOICE --> SPEECH["SpeechController"]
SPEECH --> ROUTER["VoiceRouter"]
ROUTER --> NATURAL["PhononTtsEngine"]
ROUTER --> OS["OS TTS"]
NATURAL --> PACK["VoicePackStore"]
PACK --> DOWNLOADER["ModelDownloader"]
RAG --> SP["SearchProvider"]
ENG --> JNI["JNI"]
JNI --> ABI["bonsai_bridge"]
APP["AppGraph"] --> VM
APP --> ENG
APP --> REPO
APP --> VOICE
APP --> SP
```

**Diagram sources**
- [AppGraph.kt:41-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L41-L311)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [SearchProvider.kt:18-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L163)
- [VoiceSession.kt:27-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/VoiceSession.kt#L27-L147)
- [SpeechController.kt:29-188](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L188)
- [NaturalVoice.kt:143-181](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L143-L181)
- [PhononVoicePack.kt:59-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L59-L131)

**Section sources**
- [AppGraph.kt:41-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L41-L311)
- [ChatViewModel.kt:22-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L22-L251)
- [LlamaLlmEngine.kt:16-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L134)
- [SearchProvider.kt:18-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L163)
- [VoiceSession.kt:27-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/VoiceSession.kt#L27-L147)
- [SpeechController.kt:29-188](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L188)

## Performance Considerations
Enhanced performance considerations now include voice ecosystem optimizations:
- Context size ladder reduces allocation failures by trying n_ctx, n_ctx/2, n_ctx/4.
- Quantized KV cache halves memory footprint on Metal; Android CPU path keeps f16 KV until fork upgrade.
- Batched token emission (~8 tokens / 25 ms) plus Kotlin-side conflation yields smooth UI updates.
- Single inference dispatcher prevents concurrent decode contention.
- Platform-specific GPU offloading: iOS Metal offloads every layer; Android stock build runs CPU.
- **New**: PhononTtsEngine lazy loading costs nothing until a reply is actually read.
- **New**: Idle unloading after 30 seconds hands back ~95 MB to llama.cpp between replies.
- **New**: Natural voice trimmed immediately on memory pressure for cheaper reload.
- **New**: Engine eviction coordinated with voice sessions to prevent conflicts.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and mitigations:
- Model load failures: LlamaLlmEngine throws LlmException with last error from native bridge; UI surfaces error state.
- Prompt too long: Native bridge sets error when prompt exceeds context window; ViewModel catches and reports.
- Timeout during generation: ViewModel wraps collection with wall-clock cap; on timeout, sets error state.
- Search unavailability: RagAugmentor returns a notice; UI can explain degraded behavior.
- Memory pressure: AppGraph unloads model; ensureModelLoaded reloads lazily on next turn.
- **New**: Voice session conflicts: VoiceSession coordinates with inference through engineIdle() checks.
- **New**: Natural voice failures: VoiceRouter falls back to OS voice and posts notice explaining the issue.
- **New**: Phonon checkpoint issues: VoicePackStore provides detailed failure reasons and supports resume.
- **New**: Mid-turn model switching: Pending eviction ensures clean transitions without "no model loaded" errors.

**Section sources**
- [LlamaLlmEngine.kt:39-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L134)
- [ChatViewModel.kt:119-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L251)
- [RagAugmentor.kt:13-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L13-L43)
- [AppGraph.kt:152-190](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L152-L190)
- [VoiceSession.kt:75-87](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/VoiceSession.kt#L75-L87)
- [NaturalVoice.kt:155-173](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L155-L173)
- [PhononVoicePack.kt:86-112](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L86-L112)

## Conclusion
Bonsai Chat employs a clean layered architecture with explicit boundaries: UI observes reactive state, business logic orchestrates workflows, data layer persists conversations, and native inference is isolated behind a stable C ABI. The enhanced voice ecosystem provides hands-free operation through VoiceSession, flexible TTS routing through VoiceRouter, and efficient memory management through PhononTtsEngine's lazy loading and idle unloading. Hand-wired DI via AppGraph simplifies initialization and platform configuration. Strategy-based search providers enable flexible augmentation, while careful memory and threading management ensures robust performance on mobile devices. The two-stage native upgrade gate ensures safe transitions between stock and fork builds without Kotlin changes. Enhanced memory management with proper engine eviction logic handles model switching mid-turn and memory pressure scenarios gracefully.