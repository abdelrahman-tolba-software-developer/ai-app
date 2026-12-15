# Platform Quantization Selection

<cite>
**Referenced Files in This Document**
- [PIN.md](file://native/PIN.md)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [Platform.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt)
- [ggml-quants.h](file://native/llama.cpp/ggml/src/ggml-quants.h)
- [ggml-quants.c](file://native/llama.cpp/ggml/src/ggml-quants.c)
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
This document explains the platform-specific quantization selection system that chooses between:
- Q2_0 (stock llama.cpp compatible) — used by the MVP stock build and mainline-compatible GGUF files.
- PQ2_0 / PTQ1_0 (PrismML fork required) — enabled only after a two-stage upgrade gate, enabling smaller models and speculative decoding via MTP.

The decision is driven by a single compile-time/runtime flag plus the native submodule pointer. The public C ABI boundary in bonsai_bridge.h guarantees that swapping from stock to PrismML fork requires no Kotlin changes.

## Project Structure
At a high level, quantization selection spans three layers:
- Catalog layer: declares both stock and fork model files per model size.
- Download layer: selects which file to download based on the fork enablement flag.
- Native bridge layer: stable C ABI over llama.cpp; swapping the underlying library is a rebuild-only operation.

```mermaid
graph TB
subgraph "App Layer"
MC["ModelCatalog<br/>declares stock + fork files"]
MD["ModelDownloader<br/>selects file via useForkQuants"]
ENG["LlamaLlmEngine<br/>loads model path"]
end
subgraph "Native Boundary"
BRIDGE["bonsai_bridge.h<br/>stable C ABI"]
end
subgraph "Backend"
STOCK["Stock llama.cpp<br/>Q2_0"]
FORK["PrismML fork<br/>PQ2_0 / PTQ1_0"]
end
MC --> MD
MD --> ENG
ENG --> BRIDGE
BRIDGE --> STOCK
BRIDGE --> FORK
```

**Diagram sources**
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Core Components
- ModelCatalog: declares stockFile, forkFile, and optional forkMtpFile for each BonsaiModel. It also exposes visibility and recommendation helpers used by UI and engine setup.
- ModelDownloader: holds a single boolean flag useForkQuants that flips quantization selection across all models. Its fileFor() method returns forkMtpFile when available, otherwise forkFile, otherwise stockFile when the flag is true; otherwise always stockFile.
- bonsai_bridge.h: defines the narrow C ABI surface used by both Android JNI and iOS cinterop. Because the PrismML fork exposes the same public llama.cpp C API, enabling the fork is a submodule swap plus rebuild only.
- LlamaLlmEngine: loads a model path provided by the app layer and streams generation through the native bridge. It does not know about quantization types directly.

Key responsibilities:
- Catalog owns model metadata and file manifests.
- Downloader owns runtime selection and download orchestration.
- Bridge owns ABI stability.
- Engine owns lifecycle and threading around inference.

**Section sources**
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)

## Architecture Overview
Quantization selection is gated by a two-stage process:
- Stage 1 (stock): stock-path smoke tests must pass with Q2_0 files.
- Stage 2 (fork): build the PrismML fork and run the same smoke test on both Android and iOS before flipping the catalog to PQ2_0 files.

The switch itself is a single boolean in the downloader plus a rebuild. No Kotlin code changes are needed because the C ABI is stable.

```mermaid
flowchart TD
Start(["Start"]) --> Gate1{"Stage 1: Stock smoke tests green?"}
Gate1 --> |No| Block["Do not enable fork"]
Gate1 --> |Yes| BuildFork["Build PrismML fork<br/>same C ABI"]
BuildFork --> Gate2{"Stage 2: Fork smoke tests<br/>Android + iOS green?"}
Gate2 --> |No| Block
Gate2 --> |Yes| Flip["Flip ModelCatalog.quantFor<br/>to PQ2_0 files"]
Flip --> EnableFlag["Set useForkQuants = true"]
EnableFlag --> End(["PQ2_0/MTP active"])
```

**Diagram sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)

## Detailed Component Analysis

### Quantization Selection Logic
The selection logic is intentionally minimal:
- If useForkQuants is false, always select stockFile (Q2_0).
- If useForkQuants is true, prefer forkMtpFile (PQ2_0 + MTP), then forkFile (PQ2_0), then fall back to stockFile.

This design keeps the MVP safe while allowing a one-flag rollout once the fork is validated.

```mermaid
flowchart TD
A(["Select file for model"]) --> B{"useForkQuants?"}
B --> |No| S["Return stockFile (Q2_0)"]
B --> |Yes| C{"forkMtpFile present?"}
C --> |Yes| F["Return forkMtpFile (PQ2_0 + MTP)"]
C --> |No| D{"forkFile present?"}
D --> |Yes| G["Return forkFile (PQ2_0)"]
D --> |No| H["Return stockFile (fallback)"]
```

**Diagram sources**
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)

**Section sources**
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)

### Platform Capability Detection
Device capability detection is expressed as platform primitives:
- deviceRamGb(): approximate total RAM in GB used to recommend or filter models.
- storageInfo(): free/total bytes for storage checks.
- batteryInfo(): used by higher-level guards (e.g., deep reasoning).

These primitives feed into ModelCatalog.recommendedFor() and visibleFor(), which constrain which models are auto-selected or shown.

```mermaid
classDiagram
class Platform {
+deviceRamGb() Int
+storageInfo() StorageInfo
+batteryInfo() BatteryInfo
}
class ModelCatalog {
+recommendedFor(deviceRamGb) BonsaiModel
+visibleFor(deviceRamGb, showExperimental) BonsaiModel[]
}
Platform --> ModelCatalog : "RAM drives recommendations"
```

**Diagram sources**
- [Platform.kt:20-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L20-L52)
- [ModelCatalog.kt:147-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L147-L160)

**Section sources**
- [Platform.kt:20-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L20-L52)
- [ModelCatalog.kt:147-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L147-L160)

### Upgrade Path: Stock to Fork Builds
The upgrade path is strictly gated:
- Stage 1: ensure stock-path smoke tests pass with Q2_0 files.
- Stage 2: build the PrismML fork and run the same smoke tests on both Android and iOS.
- Only after both stages pass, flip the catalog to PQ2_0 files and set useForkQuants = true.

Because bonsai_bridge.h defines the stable C ABI, enabling the fork is a submodule pointer swap plus rebuild only.

```mermaid
sequenceDiagram
participant Dev as "Developer"
participant CI as "CI Smoke Tests"
participant Build as "Native Build"
participant App as "App Runtime"
Dev->>CI : Run stock smoke tests (Q2_0)
CI-->>Dev : Green
Dev->>Build : Switch submodule to PrismML fork
Build-->>Dev : Rebuild succeeds (same C ABI)
Dev->>CI : Run fork smoke tests (Android + iOS)
CI-->>Dev : Green
Dev->>App : Flip catalog to PQ2_0 + set useForkQuants=true
App-->>Dev : PQ2_0/MTP active
```

**Diagram sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)

### Relationship Between Stock and Fork Builds
- Stock llama.cpp (mainline) supports Q2_0 GGUF files used by the MVP.
- PrismML fork adds PQ2_0 and PTQ1_0 packings plus MTP speculative decoding.
- Both expose the same public llama.cpp C API consumed via bonsai_bridge.h, so the application layer remains unchanged during the swap.

```mermaid
graph LR
APP["App (Kotlin)"] --> ABI["bonsai_bridge.h"]
ABI --> STOCK["Stock llama.cpp<br/>Q2_0"]
ABI --> FORK["PrismML fork<br/>PQ2_0 / PTQ1_0"]
```

**Diagram sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [ggml-quants.h:93-105](file://native/llama.cpp/ggml/src/ggml-quants.h#L93-L105)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [ggml-quants.h:93-105](file://native/llama.cpp/ggml/src/ggml-quants.h#L93-L105)

### Practical Examples

#### Example 1: Selecting a File at Runtime
- When useForkQuants is false, fileFor(model) returns model.stockFile (Q2_0).
- When useForkQuants is true, fileFor(model) returns model.forkMtpFile if present, else model.forkFile, else model.stockFile.

Reference: [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)

#### Example 2: Device RAM Drives Recommendations
- recommendedFor(deviceRamGb) picks 2B for low-RAM devices and defaults to 4B otherwise.
- visibleFor filters experimental models unless explicitly opted in and enforces minRamGb.

Reference: [ModelCatalog.kt:147-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L147-L160)

#### Example 3: Loading a Model Through the Engine
- The engine receives a model path (from downloader) and calls the native load function.
- The engine does not need to know whether the file is Q2_0 or PQ2_0; the native backend handles it.

Reference: [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)

**Section sources**
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)
- [ModelCatalog.kt:147-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L147-L160)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)

## Dependency Analysis
Quantization selection depends on:
- ModelCatalog for manifest data (stock vs fork files).
- ModelDownloader for runtime selection and download.
- Platform primitives for device capability checks.
- bonsai_bridge.h for ABI stability across stock and fork builds.

```mermaid
graph TB
MC["ModelCatalog"] --> MD["ModelDownloader"]
PL["Platform"] --> MC
MD --> ENG["LlamaLlmEngine"]
ENG --> BR["bonsai_bridge.h"]
```

**Diagram sources**
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)
- [Platform.kt:20-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L20-L52)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)
- [Platform.kt:20-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L20-L52)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Performance Considerations
- PQ2_0 reduces model size compared to Q2_0, improving memory footprint and potentially throughput on capable devices.
- PTQ1_0 provides an alternative packing supported by the fork.
- Speculative decoding via MTP (forkMtpFile) can improve latency where supported.
- Stock builds remain CPU-bound on Android for now; iOS Metal offloads more aggressively.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Fork not enabled: verify useForkQuants is set to true and the catalog points to PQ2_0 files.
- Missing forkMtpFile: ensure the model entry includes forkMtpFile when speculative decoding is desired.
- ABI mismatch: confirm the native build uses the PrismML fork and that bonsai_bridge.h remains unchanged.
- Smoke test failures: re-run stock and fork smoke tests on both platforms before attempting another flip.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Conclusion
The platform quantization selection system cleanly separates concerns:
- Catalog declares both stock and fork assets.
- Downloader selects the correct asset via a single flag.
- Bridge ensures ABI stability so swapping stock for fork is a rebuild-only change.
- Two-stage gates protect against regressions by requiring smoke tests to pass before enabling PQ2_0/PTQ1_0 support.

This approach enables safe rollout of PQ2_0 and MTP features while preserving compatibility with the stock llama.cpp build.