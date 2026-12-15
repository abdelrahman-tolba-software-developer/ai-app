# Model Catalog Architecture

<cite>
**Referenced Files in This Document**
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [fetch-sha256sums.sh](file://native/tools/fetch-sha256sums.sh)
- [PIN.md](file://native/PIN.md)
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

## Introduction
This document explains the Model Catalog architecture that drives model discovery, selection, and download in Bonsai Chat. It covers the data structures describing models and files, the singleton catalog as the single source of truth, automatic recommendation logic based on device RAM, experimental gating, and how the catalog integrates with the download manager. It also documents the relationship between stock llama.cpp builds (Q2_0 quantization) and the PrismML fork builds (PQ2_0/PTQ1_0), and how the shared C API contract enables seamless engine swapping through bonsai_bridge.h.

## Project Structure
The relevant code for this document lives under:
- shared/src/commonMain/kotlin/com/bonsai/chat/models — model definitions and catalog
- shared/src/commonMain/kotlin/com/bonsai/chat/download — download orchestration and state
- native/tools — helper to fetch SHA256SUMS from Hugging Face repos
- native/bridge — narrow C ABI used by both Android JNI and iOS cinterop
- native — dependency pin notes for stock vs fork

```mermaid
graph TB
subgraph "Shared Kotlin"
MC["ModelCatalog.kt"]
DM["DownloadModels.kt"]
MDL["ModelDownloader.kt"]
DR["DownloadRepository.kt"]
end
subgraph "Native"
BR["bonsai_bridge.h"]
PIN["PIN.md"]
SH["fetch-sha256sums.sh"]
end
DR --> MDL
MDL --> DM
MDL --> MC
DR --> MC
SH --> MC
PIN --> BR
BR --> MC
```

**Diagram sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Core Components
- BonsaiModelId: Enumerates supported models (2B, 4B, 9B, 2.5-27B).
- ModelFile: Describes a downloadable GGUF file with name, size, and optional SHA256.
- BonsaiModel: Binds a user-facing model to its HuggingFace repo, stock file, optional fork files, MTP availability, minimum RAM, and experimental gate.
- ModelCatalog: Singleton providing ALL models, lookup by id, default, recommended-for-RAM selection, and visibility filtering.

Key responsibilities:
- Centralize all model metadata and file specifications.
- Provide safe defaults and auto-selection.
- Gate experimental models behind explicit opt-in and RAM thresholds.

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

## Architecture Overview
The catalog is the single source of truth for model definitions. The download layer consumes it to resolve URLs, compute required disk space, select quantization, and verify integrity. The native bridge defines the stable C ABI that both stock and fork engines implement, enabling an engine swap without Kotlin changes.

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant Repo as "DownloadRepository"
participant DL as "ModelDownloader"
participant Cat as "ModelCatalog"
participant HF as "HuggingFace"
participant FS as "Filesystem"
UI->>Repo : start(model)
Repo->>DL : fileFor(model)
DL->>Cat : read model definition
Repo->>Repo : preflight requiredBytesFor(file)
Repo->>DL : download(model, file)
DL->>HF : HEAD + GET (Range/If-Range)
DL->>FS : write .part, persist state
DL->>DL : stream SHA-256 verification
DL-->>Repo : Completed / Failed events
Repo-->>UI : StateFlow updates
```

**Diagram sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)

## Detailed Component Analysis

### Data Models: ModelFile and BonsaiModel
- ModelFile
  - fileName: exact GGUF filename stored on disk.
  - sizeBytes: expected file size; zero means unknown (size-only verification via HEAD).
  - expectedSha256: blob hash from HF SHA256SUMS/LFS OID; empty when not published.
- BonsaiModel
  - id, displayName, hfRepo: identity and repository location.
  - stockFile: mainline-compatible Q2_0 used by stock build.
  - forkFile: PQ2_0 ternary quant for PrismML fork.
  - forkMtpFile: PQ2_0 with built-in MTP head for speculative decoding.
  - mtpAvailable: indicates MTP-capable variant exists.
  - minRamGb: minimum device RAM to show/use.
  - experimental: gates 27B behind explicit opt-in even on capable devices.

```mermaid
classDiagram
class ModelFile {
+String fileName
+Long sizeBytes
+String expectedSha256
}
class BonsaiModel {
+BonsaiModelId id
+String displayName
+String hfRepo
+ModelFile stockFile
+ModelFile forkFile
+ModelFile forkMtpFile
+Boolean mtpAvailable
+Int minRamGb
+Boolean experimental
+String folderName()
}
class ModelCatalog {
+BonsaiModel[] ALL
+BonsaiModel byId(id)
+BonsaiModel default()
+BonsaiModel recommendedFor(deviceRamGb)
+BonsaiModel[] visibleFor(deviceRamGb, showExperimental)
}
BonsaiModel --> ModelFile : "uses"
ModelCatalog --> BonsaiModel : "manages"
```

**Diagram sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

### ModelCatalog Singleton: Selection, Gating, and Visibility
- ALL: complete list of supported models with their files and constraints.
- byId: resolves a model by enum id; throws on unknown ids.
- default: returns the plan default (4B).
- recommendedFor: auto-selects 2B on low-RAM devices (4–5 GB); otherwise default.
- visibleFor: filters out experimental unless showExperimental is true, and enforces minRamGb.

Practical usage patterns:
- Auto-selection on first launch: call recommendedFor(deviceRamGb).
- Picker population: call visibleFor(deviceRamGb, showExperimental).
- Switching models: pick any entry from visibleFor and pass it to the download layer.

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

### Download Integration: URL Resolution, Preflight, and Verification
- URL resolution: hfResolveUrl builds the HuggingFace resolve URL from model.hfRepo and file.fileName.
- Disk preflight: requiredBytesFor computes weights plus ~0.6x headroom for KV/mmap buffers; skips if size is unknown.
- Quant selection: ModelDownloader.fileFor chooses stockFile for stock builds or forkMtpFile/forkFile for fork builds based on useForkQuants.
- Integrity: streaming SHA-256 verification against expectedSha256; falls back to size-only when hash is empty.

```mermaid
flowchart TD
Start(["Start Download"]) --> Resolve["Resolve URL<br/>hfResolveUrl(model, file)"]
Resolve --> Preflight{"Size known?"}
Preflight --> |Yes| CheckFree["Check free bytes >= requiredBytesFor(file)"]
Preflight --> |No| SkipPreflight["Skip preflight (HEAD authority)"]
CheckFree --> Enough{"Enough space?"}
Enough --> |No| Block["Block and explain"]
Enough --> |Yes| Fetch["GET with Range/If-Range"]
SkipPreflight --> Fetch
Fetch --> Stream["Stream to .part + update SHA-256"]
Stream --> Verify{"expectedSha256 set?"}
Verify --> |Yes| Match{"Hash matches?"}
Verify --> |No| Promote["Promote .part -> final"]
Match --> |Yes| Promote
Match --> |No| Fail["Fail with retryable error"]
Promote --> Done(["Completed"])
Fail --> End(["End"])
Block --> End
```

**Diagram sources**
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)

**Section sources**
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)

### Engine Swap Contract: Stock vs PrismML Fork
- Stock build uses mainline-compatible Q2_0 files (Ternary-Bonsai-2-*-Q2_0.gguf).
- PrismML fork supports PQ2_0 and PTQ1_0 packings plus MTP speculative decoding.
- bonsai_bridge.h defines a narrow C ABI over llama.cpp used by both Android JNI and iOS cinterop. Because the fork exposes the same public C API, enabling the fork is a submodule pointer swap plus rebuild only — no Kotlin changes.
- Upgrade gate: stock-path smoke test must be green, then fork build plus the same smoke test on both platforms before flipping the catalog to PQ2_0 files.

```mermaid
graph LR
Stock["Stock llama.cpp (master)<br/>Q2_0"] --> ABI["bonsai_bridge.h<br/>C ABI"]
Fork["PrismML fork (prism)<br/>PQ2_0 / PTQ1_0"] --> ABI
ABI --> KTS["Kotlin/Native bindings"]
KTS --> App["Bonsai Chat"]
```

**Diagram sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

### Practical Examples

- Adding a new model to the catalog
  - Add a new entry to ModelCatalog.ALL with id, displayName, hfRepo, stockFile, optional forkFile/forkMtpFile, mtpAvailable, minRamGb, and experimental flags.
  - If the repo publishes SHA256SUMS, run native/tools/fetch-sha256sums.sh and paste the generated snippets into the corresponding ModelFile.expectedSha256 fields.
  - Ensure the file names match what the download layer expects (folderName = id.lowercase()).

- Selecting and switching models at runtime
  - Use ModelCatalog.recommendedFor(deviceRamGb) for auto-selection.
  - Populate the picker with ModelCatalog.visibleFor(deviceRamGb, showExperimental).
  - Pass the chosen BonsaiModel to DownloadRepository.start(model) to begin or resume downloads.

- Integrating with the download manager
  - Call DownloadRepository.reconcile(deviceRamGb) at app start to sync on-disk state.
  - For each model, obtain the correct file via ModelDownloader.fileFor(model) (respects useForkQuants).
  - Start downloads with DownloadRepository.start(model, onPreflightBlocked).
  - Observe ModelState via DownloadRepository.states StateFlow for progress, verification, completion, and failure states.

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)

## Dependency Analysis
- ModelCatalog depends on no runtime services; it is pure metadata.
- Download layer depends on ModelCatalog for model definitions and on platform abstractions for HTTP and filesystem.
- Native bridge is independent of Kotlin but constrains the ABI surface that both stock and fork must satisfy.

```mermaid
graph TB
MC["ModelCatalog.kt"]
DM["DownloadModels.kt"]
MDL["ModelDownloader.kt"]
DR["DownloadRepository.kt"]
BR["bonsai_bridge.h"]
PIN["PIN.md"]
SH["fetch-sha256sums.sh"]
DR --> MDL
MDL --> DM
MDL --> MC
DR --> MC
SH --> MC
PIN --> BR
```

**Diagram sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Performance Considerations
- Disk preflight adds ~0.6x headroom beyond weight size to accommodate KV and compute buffers; skip when size is unknown to avoid blocking on missing metadata.
- Streaming SHA-256 avoids re-hashing after resume; partial hashes are carried across retries.
- Exponential backoff with jitter limits network pressure during transient failures.
- Progress emission is throttled to reduce UI churn while preserving responsiveness.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Hash mismatch after resume: the downloader re-verifies the whole file and fails with a retryable error; delete the partial state to force a full restart.
- File not found on repo: the HEAD probe returns a non-retryable failure; check catalog entries and HF repo contents.
- Preflight blocked: insufficient free space; the UI receives a message explaining required vs available MB.
- Unknown size: preflight is skipped; verification relies on HEAD Content-Length and eventual SHA-256 if provided.

**Section sources**
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)

## Conclusion
The Model Catalog centralizes model metadata and serves as the authoritative source for model selection, visibility, and file specification. Combined with the download manager’s robust resumption, verification, and preflight checks, it provides a reliable path to acquire and switch models. The narrow C ABI in bonsai_bridge.h ensures that swapping between stock llama.cpp (Q2_0) and the PrismML fork (PQ2_0/PTQ1_0) remains a rebuild-time change, keeping Kotlin stable and simplifying upgrades under the defined two-stage gate.