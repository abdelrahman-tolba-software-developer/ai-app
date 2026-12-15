# Model Management System

<cite>
**Referenced Files in This Document**
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [ModelCatalogTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt)
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [SettingsScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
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
This document explains the Model Management System used by Bonsai Chat to discover, download, verify, and run model weights. It covers:
- The catalog that maps user-facing model names to Hugging Face repositories and files.
- The `BonsaiModel` and `ModelFile` data structures, including SHA256 verification rules.
- Platform-specific quantization selection between stock `Q2_0` and fork-only `PQ2_0`.
- The `ModelCatalog` singleton as the single source of truth for metadata, repository mappings, and automatic recommendation based on device RAM.
- The resumable download manager with progress tracking and integrity verification.
- Practical workflows: switching models, first-launch auto-selection, and experimental gating.
- The two-stage fork upgrade gate documented in `native/PIN.md`.
- How stock llama.cpp and PrismML fork builds share the same C API contract through `bonsai_bridge.h`, enabling seamless engine swapping.

## Project Structure
The model management logic lives primarily under `shared/src/commonMain/kotlin/com/bonsai/chat`:
- `models/ModelCatalog.kt` defines the catalog, model identifiers, and file specifications.
- `download/` contains the download state types, repository orchestration, and downloader implementation.
- `ui/settings/SettingsScreen.kt` exposes model switching in the UI.
- `native/bridge/bonsai_bridge.h` is the stable C ABI boundary between Kotlin and native engines.
- `native/PIN.md` documents pinned native dependencies and the fork upgrade gate.

```mermaid
graph TB
subgraph "Shared Kotlin"
MC["ModelCatalog<br/>BonsaiModel + ModelFile"]
DM["DownloadModels<br/>Events + State"]
DR["DownloadRepository<br/>Orchestration"]
MD["ModelDownloader<br/>Resumable Download"]
SS["SettingsScreen<br/>UI Switching"]
end
subgraph "Native"
BR["bonsai_bridge.h<br/>C ABI"]
PIN["PIN.md<br/>Fork Gate"]
end
SS --> DR
DR --> MD
DR --> MC
MD --> MC
BR --> MC
PIN --> MC
```

**Diagram sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [SettingsScreen.kt:111-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L111-L134)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [SettingsScreen.kt:111-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L111-L134)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

## Core Components
- `BonsaiModelId`: Enumerates supported models (2B, 4B, 9B, 2.5-27B).
- `ModelFile`: Describes a downloadable GGUF file with name, size, and optional SHA256.
- `BonsaiModel`: Groups display name, Hugging Face repo, stock file, optional fork files, MTP availability, minimum RAM, and experimental flag.
- `ModelCatalog`: Singleton providing `ALL`, lookup by id, default model, recommended model for device RAM, and visibility filtering.
- `DownloadEvent`, `DownloadState`, `ModelStatus`, `ModelState`: Types describing download lifecycle and per-model status.
- `DownloadRepository`: Orchestrates start/pause/discard/delete, reconciles disk state, and exposes a `StateFlow` map of model states.
- `ModelDownloader`: Resumable downloader with ETag validation, streaming SHA256 verification, atomic promotion, retry/backoff, and cooperative pause.
- `bonsai_bridge.h`: Stable C ABI boundary shared by stock and fork builds.
- `PIN.md`: Documents pinned repos and the two-stage fork upgrade gate.

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

## Architecture Overview
The system separates concerns into three layers:
- Catalog layer: declares models, repositories, and files; selects quantization based on build configuration.
- Download layer: resolves URLs, resumes partial downloads, verifies integrity, and updates persistent state.
- Native bridge layer: loads GGUF files via a stable C ABI; stock and fork builds are interchangeable at rebuild time.

```mermaid
sequenceDiagram
participant UI as "SettingsScreen"
participant Repo as "DownloadRepository"
participant Down as "ModelDownloader"
participant Cat as "ModelCatalog"
participant HF as "HuggingFace"
participant FS as "FileSystem"
UI->>Repo : start(model)
Repo->>Cat : fileFor(model)
Cat-->>Repo : ModelFile
Repo->>Down : download(model, file)
Down->>HF : HEAD(url)
HF-->>Down : ETag + Content-Length
alt Resume possible
Down->>FS : read .part + state.json
Down->>HF : GET Range bytes=N-
else Fresh
Down->>HF : GET url
end
HF-->>Down : stream
Down->>FS : append .part + update hash
Down-->>Repo : Progress events
Down->>Down : verifyAndPromote()
Down->>FS : atomic rename .part -> final
Down-->>Repo : Completed
Repo-->>UI : READY state
```

**Diagram sources**
- [SettingsScreen.kt:111-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L111-L134)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelCatalog.kt:64-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L161)

## Detailed Component Analysis

### Model Catalog and Data Structures
- `BonsaiModelId` enumerates supported models and provides safe parsing from strings.
- `ModelFile` captures filename, size, and optional SHA256. Empty hash means verification is skipped (used where the repo publishes no checksums).
- `BonsaiModel` groups:
  - `hfRepo`: Hugging Face repository path.
  - `stockFile`: Mainline-compatible quant used by the MVP stock build.
  - `forkFile` and `forkMtpFile`: Fork-only ternary and PQ2_0/MTP packings.
  - `mtpAvailable`: Indicates speculative decoding support.
  - `minRamGb`: Minimum device RAM required.
  - `experimental`: Gates large models behind explicit opt-in.
- `ModelCatalog` provides:
  - `ALL`: Complete list of models.
  - `byId(id)`: Lookup with error on unknown id.
  - `default()`: Default model (4B).
  - `recommendedFor(deviceRamGb)`: Auto-selects 2B for low-RAM devices; otherwise defaults to 4B.
  - `visibleFor(deviceRamGb, showExperimental)`: Filters out experimental unless explicitly shown and meets RAM requirements.

```mermaid
classDiagram
class BonsaiModelId {
+BONSAI_2B
+BONSAI_4B
+BONSAI_9B
+BONSAI_25_27B
+of(value)
}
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
+String folderName
}
class ModelCatalog {
+BonsaiModel[] ALL
+byId(id) BonsaiModel
+default() BonsaiModel
+recommendedFor(deviceRamGb) BonsaiModel
+visibleFor(deviceRamGb, showExperimental) BonsaiModel[]
}
BonsaiModel --> BonsaiModelId : "uses"
BonsaiModel --> ModelFile : "contains"
ModelCatalog --> BonsaiModel : "manages"
```

**Diagram sources**
- [ModelCatalog.kt:11-62](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L11-L62)
- [ModelCatalog.kt:64-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L161)

**Section sources**
- [ModelCatalog.kt:11-62](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L11-L62)
- [ModelCatalog.kt:64-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L161)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)

### Quantization Selection: Q2_0 vs PQ2_0
- Stock builds use `stockFile` (`Q2_0`) which is mainline-compatible.
- Fork builds can use `forkFile` (`PQ2_0`) or `forkMtpFile` (`PQ2_0` with MTP head).
- `ModelDownloader.useForkQuants` toggles selection:
  - If true: prefer `forkMtpFile`, then `forkFile`, fallback to `stockFile`.
  - If false: always use `stockFile`.
- This single flag plus a rebuild enables switching between stock and fork without Kotlin changes.

```mermaid
flowchart TD
Start(["Select File"]) --> CheckFork{"useForkQuants?"}
CheckFork --> |Yes| TryMtp{"forkMtpFile exists?"}
TryMtp --> |Yes| UseMtp["Use forkMtpFile"]
TryMtp --> |No| TryFork{"forkFile exists?"}
TryFork --> |Yes| UseFork["Use forkFile"]
TryFork --> |No| UseStock["Use stockFile"]
CheckFork --> |No| UseStock
```

**Diagram sources**
- [ModelDownloader.kt:53-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L53-L65)

**Section sources**
- [ModelDownloader.kt:53-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L53-L65)
- [ModelCatalog.kt:41-62](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L41-L62)

### Download Manager Implementation
- `DownloadRepository` orchestrates per-model jobs and exposes `states: StateFlow<Map<BonsaiModelId, ModelState>>`.
- `reconcile(deviceRamGb)` computes initial statuses:
  - `TOO_LARGE_FOR_DEVICE` if device RAM < model `minRamGb`.
  - `READY` if final file exists.
  - `PAUSED` if `.part` exists.
  - `NOT_DOWNLOADED` otherwise.
- `start(model, onPreflightBlocked)`:
  - Checks free disk space using `requiredBytesFor(file)` (size * 1.6).
  - Launches coroutine that collects `DownloadEvent`s and updates state.
  - Handles `Completed`, `Failed`, `Verifying`, `Progress`, `Started`.
- `pause(modelId)` cancels job; `.part` survives for resume.
- `discard(model)` removes `.part` and state; resets to `NOT_DOWNLOADED`.
- `deleteDownloaded(model)` removes final file and state.

`ModelDownloader.download(model, file)`:
- Probes URL via HEAD; handles NotFound and missing headers.
- Validates resume against live ETag; deletes stale `.part` if mismatch.
- Streams data with exponential backoff and jitter; emits `Progress` every ~250ms.
- Persists `DownloadState` alongside `.part`.
- Verifies SHA256 when known; promotes `.part` to final atomically.
- On failure, marks event as retryable/non-retryable and may restart.

```mermaid
flowchart TD
Entry(["download(model, file)"]) --> Probe["HEAD(url)"]
Probe --> Found{"Found?"}
Found --> |No| FailNotFound["Emit Failed(not found)"]
Found --> |Yes| ResumeCheck{"Resume valid?"}
ResumeCheck --> |Yes| Stream["GET Range bytes=N-"]
ResumeCheck --> |No| Fresh["GET url"]
Stream --> WritePart["Append .part + update hash"]
Fresh --> WritePart
WritePart --> EmitProgress["Emit Progress"]
EmitProgress --> Complete{"EOF?"}
Complete --> |No| WritePart
Complete --> |Yes| Verify["verifyAndPromote()"]
Verify --> Promote{"Hash OK?"}
Promote --> |Yes| Finalize["Atomic rename + write state"]
Promote --> |No| FailVerify["Emit Failed(checksum)"]
Finalize --> Done(["Emit Completed"])
FailVerify --> Cleanup["Delete .part"]
Cleanup --> End(["Exit"])
FailNotFound --> End
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)

**Section sources**
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)
- [ModelDownloader.kt:25-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L366)
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)

### Practical Examples

#### Model Switching
- The settings screen lists all models with their status and size.
- For each ready model not currently active, a "Use" button updates `settings.activeModelId`.
- The active model is marked with "(active)" next to its display name.

```mermaid
sequenceDiagram
participant User as "User"
participant UI as "SettingsScreen"
participant Settings as "SettingsStore"
participant Repo as "DownloadRepository"
User->>UI : Tap "Use" on model X
UI->>Settings : update(activeModelId = X.id.name)
Settings-->>UI : activeModelId updated
UI->>Repo : reconcile(deviceRamGb)
Repo-->>UI : Updated states
```

**Diagram sources**
- [SettingsScreen.kt:111-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L111-L134)
- [DownloadRepository.kt:29-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L29-L43)

**Section sources**
- [SettingsScreen.kt:111-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L111-L134)

#### First-Launch Auto-Selection
- `ModelCatalog.recommendedFor(deviceRamGb)` returns:
  - `BONSAI_2B` for 4–5 GB RAM.
  - `BONSAI_4B` otherwise (default).
- The 27B model is never auto-selected due to `experimental = true`.

```mermaid
flowchart TD
Start(["First Launch"]) --> ReadRAM["Read deviceRamGb"]
ReadRAM --> LowRAM{"RAM in 4..5?"}
LowRAM --> |Yes| Select2B["Select BONSAI_2B"]
LowRAM --> |No| Select4B["Select BONSAI_4B"]
Select2B --> End(["Done"])
Select4B --> End
```

**Diagram sources**
- [ModelCatalog.kt:147-154](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L147-L154)

**Section sources**
- [ModelCatalog.kt:147-154](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L147-L154)

#### Experimental Model Gating
- `ModelCatalog.visibleFor(deviceRamGb, showExperimental)` filters:
  - Removes experimental models unless `showExperimental = true`.
  - Ensures non-experimental models meet `minRamGb`.
- Tests assert that 27B is hidden by default and visible only when opted in.

**Section sources**
- [ModelCatalog.kt:156-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L156-L160)
- [ModelCatalogTest.kt:73-79](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L73-L79)

### Two-Stage Fork Upgrade Gate
From `native/PIN.md`:
- Stage 1: Ensure stock-path smoke tests pass.
- Stage 2: Build the fork and run the same smoke test on both Android and iOS before flipping the catalog to PQ2_0 files.
- This gate ensures stability before enabling fork-only quantizations.

```mermaid
stateDiagram-v2
[*] --> StockSmokeGreen
StockSmokeGreen --> ForkBuildReady : "Stock smoke green"
ForkBuildReady --> BothPlatformsPass : "Run smoke on Android + iOS"
BothPlatformsPass --> CatalogFlipped : "Both platforms pass"
CatalogFlipped --> [*]
```

**Diagram sources**
- [PIN.md:8-11](file://native/PIN.md#L8-L11)

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

### Stock vs Fork Engine Swapping
- `bonsai_bridge.h` defines a narrow C ABI over llama.cpp used by both Android JNI and iOS cinterop.
- The PrismML fork exposes the same public C API, so upgrading from stock to fork is a submodule pointer swap plus rebuild — no Kotlin changes.
- `ModelDownloader.useForkQuants` controls which quantization files are selected; the native bridge remains unchanged.

```mermaid
graph LR
Stock["Stock llama.cpp"] --> Bridge["bonsai_bridge.h"]
Fork["PrismML fork"] --> Bridge
Bridge --> Kotlin["Kotlin/Native + JNI"]
```

**Diagram sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [ModelDownloader.kt:53-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L53-L65)

## Dependency Analysis
- `DownloadRepository` depends on `ModelDownloader` and `ModelCatalog`.
- `ModelDownloader` depends on `ModelCatalog` for file resolution and platform utilities for hashing and HTTP.
- `SettingsScreen` depends on `DownloadRepository` for state and `ModelCatalog` for listing.
- `bonsai_bridge.h` is independent but consumed by native layers that load GGUF files selected by the catalog/downloader.

```mermaid
graph TB
SS["SettingsScreen"] --> DR["DownloadRepository"]
DR --> MD["ModelDownloader"]
DR --> MC["ModelCatalog"]
MD --> MC
BR["bonsai_bridge.h"] -.-> MD
```

**Diagram sources**
- [SettingsScreen.kt:111-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L111-L134)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

## Performance Considerations
- Disk preflight uses `requiredBytesFor(file)` with 1.6x headroom to account for KV/compute buffers.
- Progress events are emitted every ~250ms to balance UI responsiveness and overhead.
- Streaming SHA256 avoids re-reading downloaded content after completion.
- Atomic rename minimizes risk of corrupt final files during promotion.
- Retry with exponential backoff and jitter improves resilience against transient network issues.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- **Checksum mismatch**: Occurs if downloaded content does not match `expectedSha256`; the downloader emits a failed event and deletes `.part` for full restart.
- **ETag mismatch**: Stale `.part` is deleted when live ETag differs from stored ETag.
- **Not enough disk space**: Preflight blocks download and returns a message indicating required vs available MB.
- **Network probe failed**: Emits a retryable failure; downloader retries with backoff.
- **File not found on repo**: Emits a non-retryable failure; suggests checking catalog.
- **Corrupt partial**: After verification failure, `.part` is removed to force fresh download.

**Section sources**
- [ModelDownloader.kt:94-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L94-L127)
- [ModelDownloader.kt:242-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L242-L250)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)

## Conclusion
The Model Management System provides a robust, verifiable, and extensible approach to managing Bonsai Chat models:
- The catalog centralizes metadata and repository mappings.
- Downloads are resumable, progress-tracked, and integrity-verified.
- Quantization selection supports both stock and fork builds through a single toggle.
- The two-stage fork upgrade gate ensures stability before enabling advanced quantizations.
- The stable C ABI enables seamless engine swapping without Kotlin changes.

[No sources needed since this section summarizes without analyzing specific files]