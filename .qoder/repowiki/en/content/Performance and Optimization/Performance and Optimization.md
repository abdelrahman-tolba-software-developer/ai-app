# Performance and Optimization

<cite>
**Referenced Files in This Document**
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [Platform.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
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
This document explains performance optimization strategies in Bonsai Chat with a focus on memory management, streaming architecture, threading model, battery-aware optimizations, profiling techniques, and platform-specific tuning for Android and iOS. It maps the Kotlin engine, native bridge, and platform integrations to concrete implementation details found in the codebase.

## Project Structure
The app is organized into shared Kotlin modules (common, Android, iOS), a narrow C ABI bridge, and platform JNI/cinterop bindings:
- Shared engine layer defines the LLM interface, configuration, and streaming contract.
- Platform-specific files provide GPU offloading settings, memory pressure handling, and device facts.
- Native bridge exposes a stable C ABI over llama.cpp; Android uses JNI, iOS uses cinterop.
- Model catalog and reasoning levels control resource usage and latency targets.

```mermaid
graph TB
subgraph "Kotlin Shared"
A["LlmEngine.kt"]
B["LlamaLlmEngine.kt"]
C["LlamaNative.kt"]
D["Platform.kt"]
E["ChatViewModel.kt"]
F["ReasoningLevel.kt"]
G["ModelCatalog.kt"]
end
subgraph "Android"
H["LlamaNative.android.kt"]
I["Platform.android.kt"]
end
subgraph "iOS"
J["AppGraph.ios.kt"]
end
subgraph "Native"
K["bonsai_bridge.h"]
L["bonsai_bridge.cpp"]
M["llama_jni.cpp"]
end
E --> B
B --> C
C --> H
H --> M
M --> L
L --> K
B --> D
I --> D
J --> D
E --> F
E --> G
```

**Diagram sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

## Core Components
- LlmEngine interface defines load/unload, streaming turn, cancellation, and thread-safety guarantees for callers.
- LlamaLlmEngine implements the single-dispatcher inference pipeline, mutex-guarded loading, and Flow-based token streaming with conflation.
- LlamaNative expect/actual bridges call into bonsai_* C ABI via JNI (Android) or cinterop (iOS).
- Platform primitives expose memory pressure callbacks, battery state, storage info, and GPU layer defaults per platform.
- ReasoningLevel controls token budgets, wall-clock caps, and sampling parameters; Deep level includes battery guard.
- ModelCatalog documents quantized models, RAM requirements, and fork upgrade gates.

Key responsibilities:
- Memory management: context ladder fallback, KV cache quantization, unload on pressure, handle lifecycle.
- Streaming: batched UTF-8 tokens, backpressure via Flow + conflation, cancel propagation.
- Threading: one inference dispatcher, mutex around load/unload, atomic cancel flag.
- Battery awareness: DEEP downgrade when low battery and unplugged.
- Platform tuning: iOS Metal offload and q8_0 KV cache; Android CPU-only default.

**Section sources**
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

## Architecture Overview
The runtime path from UI to native inference and back:
- ViewModel composes history, applies reasoning level, and invokes streamTurn.
- LlamaLlmEngine serializes access to the native context, builds native params, and emits GenEvent chunks.
- LlamaNative delegates to platform binding (JNI on Android, cinterop on iOS).
- Native bridge calls into llama.cpp, batches output, and supports cancel and unload.

```mermaid
sequenceDiagram
participant VM as "ChatViewModel"
participant ENG as "LlamaLlmEngine"
participant NAT as "LlamaNative (expect)"
participant JNI as "llama_jni.cpp"
participant BR as "bonsai_bridge.cpp"
participant LL as "llama.cpp"
VM->>ENG : streamTurn(history, params)
ENG->>NAT : generate(handle, prompt, params, onBatch)
NAT->>JNI : nativeGenerate(...)
JNI->>BR : bonsai_generate(...)
BR->>LL : llama_decode / sampler chain
LL-->>BR : tokens
BR-->>JNI : utf8 batch callback
JNI-->>NAT : onBatch(bytes)
NAT-->>ENG : chunk string
ENG-->>VM : GenEvent.Chunk / Done / Error
```

**Diagram sources**
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [LlamaLlmEngine.kt:61-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

## Detailed Component Analysis

### Memory Management and Resource Cleanup
- Context allocation ladder: if initial n_ctx fails, try n_ctx/2 and n_ctx/4 before failing.
- Quantized KV cache: q8_0 halves KV memory footprint on platforms that support it.
- Unload semantics: explicit unload cancels any running generation and frees session resources.
- Memory pressure: register handlers to unload the model when OS signals low memory.

```mermaid
flowchart TD
Start(["Load model"]) --> TryCtx["Try n_ctx"]
TryCtx --> Ok{"Context created?"}
Ok --> |Yes| Ready(["Session ready"])
Ok --> |No| Half["Try n_ctx/2"]
Half --> Ok2{"Context created?"}
Ok2 --> |Yes| Ready
Ok2 --> |No| Quarter["Try n_ctx/4"]
Quarter --> Ok3{"Context created?"}
Ok3 --> |Yes| Ready
Ok3 --> |No| Fail(["Fail with error"])
```

**Diagram sources**
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

**Section sources**
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:120-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L131)
- [Platform.kt:36-40](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L36-L40)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.android.kt:99-101](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L99-L101)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:172-176](file://native/bridge/bonsai_bridge.cpp#L172-L176)

### Streaming Architecture and Backpressure
- Token batching: native bridge emits complete UTF-8 batches (~8 tokens or ~25 ms).
- Kotlin-side conflation merges rapid updates so UI receives the latest chunk per frame.
- Cancel propagation: closing the Flow triggers native cancel and job cancellation.

```mermaid
flowchart TD
S(["Start stream"]) --> Emit["Emit GenEvent.Chunk"]
Emit --> Conflate["Flow.conflate()"]
Conflate --> UI["UI collects latest chunk"]
UI --> Close{"Flow closed?"}
Close --> |No| Emit
Close --> |Yes| Cancel["Cancel native + job"]
Cancel --> End(["Done"])
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L131)
- [bonsai_bridge.cpp:294-359](file://native/bridge/bonsai_bridge.cpp#L294-L359)

**Section sources**
- [LlamaLlmEngine.kt:61-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L131)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

### Threading Model and Thread Safety
- Single inference dispatcher limits parallelism to 1; llama contexts are not safe for concurrent decode.
- Load/unload guarded by a Mutex to serialize initialization and teardown.
- Atomic cancel flag allows cancellation from any thread; JNI callback attaches/detaches threads safely.

```mermaid
classDiagram
class LlamaLlmEngine {
-inferenceDispatcher
-loadMutex
-handle
+loadModel()
+streamTurn()
+cancel()
+unload()
}
class Session {
-model
-ctx
-vocab
-cancel
-mu
-kv_tokens
}
LlamaLlmEngine --> Session : "uses via handle"
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)

**Section sources**
- [LlamaLlmEngine.kt:26-38](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L38)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:113-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L113-L131)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)

### Battery-Aware Optimizations
- Deep reasoning level is downgraded to Extended when battery < 20% and not charging.
- Wall-clock caps per level bound generation time; ViewModel enforces timeout around collection.
- Sampling parameters vary by level; Quick uses lower temperature for faster responses.

```mermaid
flowchart TD
Start(["send(text)"]) --> CheckDeep{"Level == DEEP?"}
CheckDeep --> |No| Proceed["Proceed with selected level"]
CheckDeep --> |Yes| Battery{"Battery < 20% AND not charging?"}
Battery --> |Yes| Downgrade["Downgrade to EXTENDED<br/>show toast"]
Battery --> |No| Proceed
Proceed --> Stream["Stream with wall-clock cap"]
Stream --> Timeout{"Timed out?"}
Timeout --> |Yes| Error["Set error"]
Timeout --> |No| Finish["Persist and settle UI"]
```

**Diagram sources**
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)
- [ReasoningLevel.kt:35-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L83)
- [Platform.android.kt:105-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L111)

**Section sources**
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)
- [ReasoningLevel.kt:35-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L83)
- [Platform.android.kt:105-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L111)

### Platform-Specific Optimizations
- iOS: Metal offloads all layers; q8_0 KV cache enabled by default.
- Android: Default CPU-only; GPU layers can be configured via ModelConfig.
- Storage and memory pressure handled through platform APIs; downloads gated by network type.

```mermaid
graph LR
IOS["iOS AppGraph.ios.kt"] --> GPU["GPU Layers = 99"]
IOS --> KV["KV Cache = q8_0"]
AND["Android Platform.android.kt"] --> PRESS["onTrimMemory -> unload model"]
AND --> NET["isNetworkUnmetered()"]
```

**Diagram sources**
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.android.kt:80-86](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L80-L86)

**Section sources**
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.android.kt:80-86](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L80-L86)

### Fork Upgrade Gate and Model Selection
- Stock llama.cpp is pinned; PrismML fork is not yet enabled.
- Upgrade requires stock smoke test green, then fork build + same smoke test on both platforms before flipping catalog to PQ2_0 files.
- ModelCatalog documents min RAM, experimental flags, and available quantizations.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

## Dependency Analysis
High-level dependencies across layers:
- ViewModel depends on Engine, Repository, Settings, and Thinking utilities.
- Engine depends on Bridge expect/actual; Android actual depends on JNI; iOS uses cinterop.
- Native bridge depends on llama.cpp public API; stability boundary is bonsai_bridge.h.

```mermaid
graph TB
VM["ChatViewModel.kt"] --> ENG["LlamaLlmEngine.kt"]
ENG --> BRIDGE["LlamaNative.kt"]
BRIDGE --> AND["LlamaNative.android.kt"]
AND --> JNI["llama_jni.cpp"]
JNI --> BR["bonsai_bridge.cpp"]
BR --> HEAD["bonsai_bridge.h"]
```

**Diagram sources**
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Performance Considerations
- Memory efficiency:
  - Use q8_0 KV cache where supported (iOS default).
  - Rely on context ladder fallback to avoid allocation failures.
  - Unload model on memory pressure; ensure handles are zeroed after unload.
- Streaming throughput:
  - Native batching (~8 tokens or ~25 ms) reduces callback overhead.
  - Kotlin conflation ensures smooth UI frames without dropping content.
- Threading:
  - Serialize decode on a single dispatcher; never run concurrent decodes on the same handle.
  - Use atomic cancel flag for responsive stop behavior.
- Battery and UX:
  - Enforce wall-clock caps per reasoning level.
  - Downgrade Deep on low battery/unplugged to protect UX and power.
- Platform tuning:
  - iOS: enable full GPU offload and quantized KV cache.
  - Android: keep CPU-only for MVP; configure gpuLayers via ModelConfig if needed.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and remedies:
- Model load failure: check lastError from native bridge; verify file path and available RAM; rely on context ladder fallback.
- Generation errors: inspect error events emitted by the engine; ensure prompt length fits within context window.
- Stuck generation: call cancel from UI; ensure Flow is closed to trigger native cancel and job cancellation.
- Memory pressure: register onMemoryPressure handler to unload model; confirm Android onTrimMemory fires.
- Network-related download warnings: use isNetworkUnmetered to warn users on restricted networks.

**Section sources**
- [LlamaLlmEngine.kt:53-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L53-L55)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)
- [LlamaLlmEngine.kt:106-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L106-L111)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.android.kt:80-86](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L80-L86)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

## Conclusion
Bonsai Chat’s performance strategy centers on strict serialization of inference, efficient streaming with native batching and Kotlin conflation, robust memory management with context ladder fallback and pressure-driven unload, and battery-aware reasoning controls. Platform-specific settings maximize throughput on iOS while keeping Android conservative for the MVP. The narrow C ABI ensures a stable boundary for future upgrades to specialized forks without Kotlin changes.

[No sources needed since this section summarizes without analyzing specific files]