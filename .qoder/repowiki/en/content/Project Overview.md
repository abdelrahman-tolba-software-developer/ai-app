# Project Overview

<cite>
**Referenced Files in This Document**
- [MainActivity.kt](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt)
- [App.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [CMakeLists.txt](file://native/CMakeLists.txt)
- [PIN.md](file://native/PIN.md)
- [build.gradle.kts](file://shared/build.gradle.kts)
- [libs.versions.toml](file://gradle/libs.versions.toml)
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

Bonsai Chat is a cross-platform mobile application that runs large language models entirely on the device. It targets Android and iOS through Kotlin Multiplatform, sharing business logic, model management, chat state, and streaming inference orchestration while delegating native execution to a vendored `llama.cpp` build. The result is an app where model weights are downloaded, cached, and loaded locally; prompts are rendered into the model’s chat template; and token streams are delivered to a Compose UI without requiring cloud inference for normal use.

The project is aimed at:

- Mobile developers who want a reference implementation of on-device LLM integration with Kotlin Multiplatform, Jetpack Compose, and native bridges.
- AI enthusiasts who want to run Bonsai GGUF models privately on their own hardware.
- Engineers evaluating how to keep a stable C ABI boundary between Kotlin and multiple native backends.

Key capabilities include:

- On-device inference through a narrow C bridge over `llama.cpp`.
- Model download, verification, and lifecycle management.
- Streaming chat interface backed by Kotlin coroutines and Compose.
- Optional web search augmentation via a pluggable search provider.
- Platform-specific GPU and memory tuning through Kotlin Multiplatform `expect`/`actual` declarations.

The MVP loads `Ternary-Bonsai-2-*-Q2_0.gguf` files from mainline-compatible Hugging Face repositories. These files work with the stock `ggml-org/llama.cpp` build pinned in the repository. A PrismML fork is documented as a future upgrade path for PQ2_0/PTQ1_0 quantization packings and MTP speculative decoding, but it is not enabled in the current build.

**Section sources**
- [MainActivity.kt:10-23](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L23)
- [App.kt:31-99](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L99)
- [ModelCatalog.kt:31-62](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L31-L62)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

## Project Structure

The repository follows a multi-module Kotlin Multiplatform layout:

| Module | Responsibility |
|---|---|
| `androidApp` | Thin Android entry point using `ComponentActivity` and Compose. |
| `shared` | Shared Kotlin Multiplatform code: UI, engine, model catalog, downloads, settings, search, and platform abstractions. |
| `native` | Native bridge, JNI wrapper, CMake build configuration, and vendored `llama.cpp` dependency metadata. |
| Gradle configuration | Version catalog, plugin aliases, and per-module build scripts. |

```mermaid
graph TB
Android["Android App<br/>MainActivity"] --> Shared["Shared KMP Module<br/>UI + Business Logic"]
iOS["iOS App<br/>Swift Entry Point"] --> Shared
Shared --> Engine["LlamaLlmEngine"]
Shared --> Catalog["ModelCatalog"]
Shared --> Graph["AppGraph"]
Engine --> Bridge["bonsai_bridge.h"]
Bridge --> Native["Vendored llama.cpp"]
Shared --> Settings["SettingsStore"]
Shared --> Download["ModelDownloader"]
Shared --> Search["SearchProvider"]
```

**Diagram sources**
- [MainActivity.kt:10-23](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L23)
- [App.kt:31-99](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L99)
- [AppGraph.kt:28-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L90)
- [LlamaLlmEngine.kt:16-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L59)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

The Android module is intentionally thin. Its activity initializes platform bootstrap, wires the shared `App`, and forwards Android memory-pressure signals to the shared layer. The shared module owns navigation, model selection, download coordination, settings, and the LLM engine. The native layer exposes a small C API that both Android JNI and iOS cinterop consume.

**Section sources**
- [MainActivity.kt:10-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L34)
- [App.kt:31-99](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L99)
- [build.gradle.kts:38-64](file://shared/build.gradle.kts#L38-L64)
- [build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

## Core Components

### Application Graph

`AppGraph` is the hand-wired object graph for the application. It creates the settings store, downloader, download repository, chat repository, LLM engine, search provider, and chat view model. It also manages first-launch behavior, active model resolution, lazy model loading, and memory-pressure cleanup.

Important responsibilities include:

- Creating a single coroutine scope used by background tasks.
- Resolving the active model from persisted settings.
- Ensuring the selected model is downloaded before inference.
- Loading the model lazily before the first turn.
- Disabling or enabling web search augmentation.
- Unloading the model under memory pressure.

**Section sources**
- [AppGraph.kt:28-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L90)
- [AppGraph.kt:96-148](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L96-L148)

### Model Catalog

`ModelCatalog` is the single source of truth for available Bonsai models. Each model records its identifier, display name, Hugging Face repository, stock file, optional fork-only files, minimum RAM requirements, and experimental flags. The MVP uses the `stockFile` field, which points to `Ternary-Bonsai-2-*-Q2_0.gguf` files compatible with stock `llama.cpp`.

The catalog also provides:

- Default model selection.
- Recommended model selection based on device RAM.
- Visibility filtering for low-RAM devices and experimental opt-in.
- SHA256 verification data for most published files.

**Section sources**
- [ModelCatalog.kt:5-62](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L62)
- [ModelCatalog.kt:64-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L160)

### LLM Engine

`LlamaLlmEngine` implements the shared inference contract. It serializes access to the native context, loads a GGUF model, applies the model’s chat template, generates tokens as a Kotlin `Flow`, supports cancellation, and unloads the model safely.

Design notes visible in the implementation:

- Exactly one inference dispatcher is used because `llama.cpp` contexts are not thread-safe for concurrent decoding.
- Generation batches arrive already coalesced natively and are conflated once more for smooth UI frames.
- Errors from native load and generate flows are surfaced as typed events.
- Cancellation flips the native abort flag and can be called from any thread.

**Section sources**
- [LlamaLlmEngine.kt:16-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L59)
- [LlamaLlmEngine.kt:61-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L131)

### Native Bridge Contract

`bonsai_bridge.h` defines the narrow C ABI between Kotlin and the native backend. It declares generation parameters, batch callbacks, model load/unload, chat template rendering, synchronous generation, cancellation, and last-error reporting.

This header is the stability boundary. Because both the stock `ggml-org/llama.cpp` public C API and the PrismML fork expose the same surface, upgrading from stock to fork requires only a submodule pointer change and rebuild — no Kotlin changes.

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

### Build and Dependency Configuration

The shared module configures Kotlin Multiplatform targets, Compose dependencies, Ktor client implementations per platform, and native linking. For iOS, it links the prebuilt static bridge library and declares the cinterop definition for the native header. For Android, it delegates to CMake and builds the JNI wrapper alongside the bridge.

The version catalog centralizes Kotlin, Compose Multiplatform, AGP, Coroutines, Serialization, Ktor, Okio, and other versions.

**Section sources**
- [build.gradle.kts:3-9](file://shared/build.gradle.kts#L3-L9)
- [build.gradle.kts:11-36](file://shared/build.gradle.kts#L11-L36)
- [build.gradle.kts:38-64](file://shared/build.gradle.kts#L38-L64)
- [build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)

## Architecture Overview

At a high level, the app separates three layers:

1. **Platform shells**: Android `MainActivity` and the iOS Swift entry point.
2. **Shared business logic and UI**: Kotlin Multiplatform code handling navigation, model management, settings, downloads, search augmentation, and streaming chat.
3. **Native inference**: A vendored `llama.cpp` build linked through a narrow C bridge.

```mermaid
graph TB
subgraph "Android"
AndroidActivity["MainActivity"]
AndroidBootstrap["AndroidBootstrap"]
end
subgraph "iOS"
IosEntry["iOS App Entry"]
end
subgraph "Shared Kotlin Multiplatform"
AppRoot["App Root"]
Navigation["Screen State"]
Graph["AppGraph"]
ChatViewModel["ChatViewModel"]
Engine["LlamaLlmEngine"]
Catalog["ModelCatalog"]
Downloads["DownloadRepository"]
Settings["SettingsStore"]
Search["SearchProvider"]
end
subgraph "Native"
Bridge["bonsai_bridge.h"]
Llamacpp["Vendored llama.cpp"]
end
AndroidActivity --> AndroidBootstrap
AndroidBootstrap --> AppRoot
IosEntry --> AppRoot
AppRoot --> Navigation
Navigation --> Graph
Graph --> ChatViewModel
Graph --> Engine
Graph --> Catalog
Graph --> Downloads
Graph --> Settings
Graph --> Search
Engine --> Bridge
Bridge --> Llamacpp
```

**Diagram sources**
- [MainActivity.kt:10-23](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L23)
- [App.kt:31-99](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L99)
- [AppGraph.kt:28-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L90)
- [LlamaLlmEngine.kt:16-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L59)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

## Detailed Component Analysis

### Android Entry Point

`MainActivity` is a thin shell. It enables edge-to-edge rendering, initializes Android bootstrap, sets the shared Compose content, and forwards significant memory-pressure signals to the shared platform abstraction.

This keeps Android-specific concerns minimal while allowing shared code to react to system resource constraints.

**Section sources**
- [MainActivity.kt:10-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L34)

### Shared UI Root

`App` is the root Composable shared by both platforms. It initializes `AppGraph`, observes download states, resolves the active model, and navigates between four screens:

- Model picker
- Download progress
- Chat
- Settings

It also triggers first-launch auto-download when the network is unmetered and transitions to the chat screen after the active model finishes downloading.

**Section sources**
- [App.kt:31-99](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L99)

### Object Graph Initialization

`AppGraph.init()` constructs all major services once per platform entry point. It creates persistent settings, model downloaders, repositories, the LLM engine, and the chat view model. It also installs a memory-pressure handler that cancels and unloads the model.

```mermaid
flowchart TD
Start(["AppGraph.init"]) --> CreateSettings["Create SettingsStore"]
CreateSettings --> CreateDownloader["Create ModelDownloader"]
CreateDownloader --> CreateDownloadRepo["Create DownloadRepository"]
CreateDownloadRepo --> CreateChatRepo["Create ChatRepository"]
CreateChatRepo --> CreateEngine["Create LlamaLlmEngine"]
CreateEngine --> ChooseSearch["Choose SearchProvider"]
ChooseSearch --> CreateRag["Create RagAugmentor"]
CreateRag --> CreateChat["Create ChatViewModel"]
CreateChat --> Reconcile["Reconcile downloads"]
Reconcile --> Pressure["Install memory-pressure handler"]
Pressure --> End(["Ready"])
```

**Diagram sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)

**Section sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)

### Model Selection and Loading Flow

Before the first chat turn, the app ensures the active model exists on disk and is loaded into the native context. Context size depends on device RAM, while GPU offload and KV cache quantization depend on platform-specific `expect`/`actual` values.

```mermaid
sequenceDiagram
participant UI as "Compose UI"
participant Graph as "AppGraph"
participant Catalog as "ModelCatalog"
participant Downloader as "ModelDownloader"
participant Engine as "LlamaLlmEngine"
participant Native as "bonsai_bridge.h"
UI->>Graph : ensureModelLoaded()
Graph->>Catalog : activeModel()
Catalog-->>Graph : BonsaiModel
Graph->>Downloader : fileFor(model)
Downloader-->>Graph : modelName
Graph->>Downloader : downloadedPath(model, file)
Downloader-->>Graph : path
Graph->>Engine : loadModel(path, config)
Engine->>Native : bonsai_load(...)
Native-->>Engine : handle
Engine-->>Graph : loaded
Graph-->>UI : ready for chat
```

**Diagram sources**
- [AppGraph.kt:115-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L115-L133)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [bonsai_bridge.h:30-35](file://native/bridge/bonsai_bridge.h#L30-L35)

**Section sources**
- [AppGraph.kt:115-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L115-L133)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

### Streaming Inference Flow

Streaming turns follow a strict serialization contract. The engine uses a single-permit dispatcher so that only one decode runs at a time. Prompts are rendered through the native chat template, generation parameters are mapped to the native struct, and token batches are emitted as a Kotlin `Flow`.

```mermaid
sequenceDiagram
participant ViewModel as "ChatViewModel"
participant Engine as "LlamaLlmEngine"
participant Native as "LlamaNative"
participant Bridge as "bonsai_bridge.h"
participant UI as "Compose UI"
ViewModel->>Engine : streamTurn(history, params)
Engine->>Native : applyTemplate(handle, roles, contents)
Native->>Bridge : bonsai_apply_template(...)
Bridge-->>Native : prompt string
Native-->>Engine : prompt
Engine->>Native : generate(handle, prompt, params)
Native->>Bridge : bonsai_generate(...)
Bridge-->>Native : batch callback
Native-->>Engine : GenEvent.Chunk
Engine-->>ViewModel : Flow<GenEvent>
ViewModel-->>UI : render token chunk
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [bonsai_bridge.h:37-53](file://native/bridge/bonsai_bridge.h#L37-L53)

**Section sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [bonsai_bridge.h:37-53](file://native/bridge/bonsai_bridge.h#L37-L53)

### Web Search Augmentation

Web search is optional and controlled by settings. When enabled, `AppGraph` switches the search provider to a DuckDuckGo implementation and updates the RAG augmentor used by the chat view model. When disabled, it falls back to a no-op provider. This avoids starting an idle HTTP engine until the user explicitly enables the feature.

**Section sources**
- [AppGraph.kt:65-71](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L65-L71)
- [AppGraph.kt:96-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L96-L105)

### Platform-Specific Inference Tuning

Kotlin Multiplatform `expect`/`actual` declarations separate platform behavior from shared logic:

| Platform | GPU Layers | Quantized KV Cache | Reason |
|---|---|---|---|
| Android | 0 | false | Stock Android build runs CPU inference. |
| iOS | 99 | true | Metal offloads every layer and benefits from q8_0 KV cache. |

These values flow into `ModelConfig` during model loading.

**Section sources**
- [AppGraph.kt:151-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L151-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

### Technology Stack Overview

| Layer | Technology | Role |
|---|---|---|
| Language | Kotlin Multiplatform | Shared business logic, UI, and platform abstractions. |
| Android UI | Jetpack Compose | Android Compose entry point and shared composables. |
| iOS UI | Compose Multiplatform | iOS Compose target built from the shared module. |
| Networking | Ktor Client | Platform-specific HTTP clients for downloads and search. |
| Storage | Okio FileSystem | Cross-platform file operations for models and settings. |
| Native Backend | Vendored `llama.cpp` | On-device GGUF inference. |
| Native Boundary | `bonsai_bridge.h` | Stable C ABI between Kotlin and native code. |
| Build System | Gradle + CMake | Kotlin Multiplatform build, Android JNI build, and iOS framework linkage. |

**Section sources**
- [libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [build.gradle.kts:3-9](file://shared/build.gradle.kts#L3-L9)
- [build.gradle.kts:38-64](file://shared/build.gradle.kts#L38-L64)
- [build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

## Dependency Analysis

The dependency direction is intentionally layered:

- Platform shells depend on shared code.
- Shared code depends on the native bridge through generated Kotlin bindings.
- The native bridge depends on `llama.cpp`.
- Build configuration ties everything together through Gradle and CMake.

```mermaid
graph LR
MainActivity["MainActivity"] --> AppRoot["App Root"]
AppRoot --> AppGraph["AppGraph"]
AppGraph --> LlamaLlmEngine["LlamaLlmEngine"]
LlamaLlmEngine --> BridgeHeader["bonsai_bridge.h"]
BridgeHeader --> Llamacpp["Vendored llama.cpp"]
AppGraph --> ModelCatalog["ModelCatalog"]
AppGraph --> Settings["SettingsStore"]
AppGraph --> Downloads["DownloadRepository"]
AppGraph --> Search["SearchProvider"]
```

**Diagram sources**
- [MainActivity.kt:10-23](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L23)
- [App.kt:31-99](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L99)
- [AppGraph.kt:28-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L90)
- [LlamaLlmEngine.kt:16-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L59)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

There is no circular dependency between the Kotlin layers and the native layer. The only coupling across boundaries is the C ABI declared in `bonsai_bridge.h`.

**Section sources**
- [AppGraph.kt:28-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L90)
- [LlamaLlmEngine.kt:16-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L59)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Performance Considerations

Several design choices directly affect performance:

- **Single inference dispatcher.** Concurrent decoding is unsafe, so the engine limits parallelism to one inference task.
- **Native batch coalescing.** Batches arrive already grouped, reducing Kotlin-side overhead.
- **UI frame conflation.** The latest token chunk wins per collector tick, keeping the UI responsive during fast generation.
- **Platform GPU tuning.** iOS offloads layers to Metal; Android currently runs CPU inference.
- **KV cache quantization.** iOS uses q8_0 KV cache to reduce memory usage for long contexts; Android keeps f16 until the fork upgrade lands.
- **Lazy model loading.** Models are loaded only before the first turn, keeping the app usable if backgrounded mid-generation.
- **Memory-pressure cleanup.** Significant memory pressure cancels and unloads the model so the OS can reclaim resources.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

Common issues and their likely causes:

| Symptom | Likely Cause | Where to Look |
|---|---|---|
| Model load fails | Invalid path, missing file, or native load error | `ensureModelLoaded` throws when the file is not downloaded; engine wraps native errors |
| No tokens appear | Model not loaded or stream closed early | `streamTurn` emits an error event when no handle exists |
| Generation hangs | Native context busy or cancellation not propagated | `cancel` flips the native abort flag; dispatcher must remain serialized |
| High memory usage | Model still loaded after backgrounding | Memory-pressure handler calls unload |
| First launch does not download automatically | Metered network detected | `firstLaunchAutoStart` skips download on metered networks |
| Fork build fails | Submodule missing or wrong pin | `CMakeLists.txt` checks for `llama.cpp`; `PIN.md` documents the pin |

Recommended steps:

1. Verify the active model is downloaded before calling `ensureModelLoaded`.
2. Check `activeModelReady()` before entering the chat screen.
3. Inspect engine error events rather than relying on silent failures.
4. Confirm the native submodule exists before building.
5. Follow the two-stage fork upgrade gate described in `PIN.md` before switching to PQ2_0 files.

**Section sources**
- [AppGraph.kt:115-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L115-L133)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [CMakeLists.txt:11-17](file://native/CMakeLists.txt#L11-L17)
- [PIN.md:8-11](file://native/PIN.md#L8-L11)

## Conclusion

Bonsai Chat demonstrates a clean separation between shared Kotlin Multiplatform logic and platform-native inference. The MVP loads mainline-compatible `Ternary-Bonsai-2-*-Q2_0.gguf` files through a stable C bridge over vendored `llama.cpp`. The architecture supports on-device model management, streaming chat, optional web search augmentation, and platform-specific performance tuning.

For beginners, the key takeaway is that the app keeps heavy native work behind a small, well-defined C ABI while exposing a simple Kotlin engine interface. For experienced developers, the important details are the inference serialization contract, the expect/actual platform tuning, the fork upgrade gate, and the fact that enabling the PrismML fork requires only a submodule swap and rebuild because the public C API remains unchanged.

[No sources needed since this section summarizes without analyzing specific files]