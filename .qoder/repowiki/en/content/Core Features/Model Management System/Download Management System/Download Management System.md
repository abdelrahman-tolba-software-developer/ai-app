# Download Management System

<cite>
**Referenced Files in This Document**
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [HttpClientFactory.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt)
- [HttpClientFactory.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt)
- [PIN.md](file://native/PIN.md)
- [DownloadStateTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt)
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
This document explains the Download Management System responsible for discovering, downloading, verifying, and managing large language model files across Android and iOS. It focuses on:
- Resumable downloads with progress tracking via a flow-based event stream
- A repository abstraction that exposes consistent download operations to UI layers
- State management for pending, downloading, paused, completed, failed, and device-capability states
- Integration with HuggingFace for model discovery and file resolution
- The two-stage fork upgrade gate that enables PQ2_0/MTP files only after stock-path smoke tests pass
- Memory pressure handling during large downloads and background job lifecycle management

## Project Structure
The download subsystem lives under shared/commonMain and is platform-agnostic except for HTTP client construction:
- Common logic: downloader, repository, data models, catalog, URL resolution
- Platform-specific HTTP engines: OkHttp (Android), Darwin (iOS)
- Native dependency pinning and upgrade gates are documented separately

```mermaid
graph TB
subgraph "Common"
DM["ModelDownloader"]
DR["DownloadRepository"]
DMN["DownloadModels"]
MC["ModelCatalog"]
end
subgraph "Android"
AHF["HttpClientFactory.android"]
end
subgraph "iOS"
IHF["HttpClientFactory.ios"]
end
DM --> AHF
DM --> IHF
DR --> DM
DR --> MC
DM --> MC
DM --> DMN
```

**Diagram sources**
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)

**Section sources**
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)

## Core Components
- ModelDownloader: Implements resumable streaming downloads, SHA-256 verification, atomic promotion from .part to final file, persisted resume state, exponential backoff retry, and cooperative pause semantics.
- DownloadRepository: Orchestrates per-model jobs, reconciles disk state at startup, enforces preflight checks (RAM and storage), exposes a stable StateFlow snapshot of ModelState for UI consumption.
- DownloadModels: Defines events, persisted state, status enum, and helpers for required bytes and HuggingFace URL resolution.
- ModelCatalog: Central registry of models, quantization variants, sizes, hashes, and visibility/recommendation rules.
- Platform HTTP clients: Ktor engine selection (OkHttp on Android, Darwin on iOS) enabling streaming Range requests without full buffering.

Key responsibilities:
- Resume validation using ETag and If-Range headers
- Progress emission with bandwidth and ETA estimation
- Atomic rename and state persistence for crash safety
- Preflight checks for free storage and RAM constraints
- Two-stage fork upgrade gating for PQ2_0/MTP files

**Section sources**
- [ModelDownloader.kt:25-346](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L346)
- [DownloadRepository.kt:15-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L139)
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)
- [ModelCatalog.kt:5-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L161)
- [HttpClientFactory.android.kt:7-14](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L7-L14)
- [HttpClientFactory.ios.kt:7-23](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L7-L23)

## Architecture Overview
The system separates concerns into three layers:
- Data layer: ModelCatalog defines models and files; ModelDownloader performs I/O and verification.
- Orchestration layer: DownloadRepository manages jobs, state snapshots, and preflight checks.
- Platform layer: HttpClientFactory provides streaming-capable HTTP clients per OS.

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant Repo as "DownloadRepository"
participant Down as "ModelDownloader"
participant Net as "Platform HttpClient"
participant HF as "HuggingFace API"
participant FS as "Filesystem"
UI->>Repo : start(model)
Repo->>Repo : preflight (RAM + storage)
Repo->>Down : download(model, file)
Down->>HF : HEAD to resolve size/ETag
HF-->>Down : 200 + Content-Length + ETag
alt resume possible
Down->>FS : read .part + state.json
Down->>HF : GET Range + If-Range
else fresh
Down->>HF : GET
end
HF-->>Down : PartialContent or OK
loop stream chunks
Down->>FS : append .part
Down->>Down : update SHA-256
Down-->>Repo : Progress(bytesDone,total,bps,eta)
end
Down->>FS : verify + atomicRename(.part -> final)
Down-->>Repo : Verifying -> Completed
Repo-->>UI : StateFlow updates
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [HttpClientFactory.android.kt:11-14](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L11-L14)
- [HttpClientFactory.ios.kt:13-23](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L13-L23)

## Detailed Component Analysis

### ModelDownloader
Implements a robust, resumable downloader with:
- ETag-aware resume validation and If-Range usage
- Streaming body reads with SHA-256 accumulation
- Exponential backoff with jitter for retryable failures
- Cooperative pause by preserving .part and state.json
- Atomic promotion from .part to final file and state persistence

```mermaid
flowchart TD
Start(["download(model,file)"]) --> Probe["HEAD url<br/>get Content-Length + ETag"]
Probe --> NotFound{"404?"}
NotFound --> |Yes| FailNF["Emit Failed(not found)<br/>return"]
NotFound --> |No| CheckResume["Check .part + state.json<br/>validate ETag"]
CheckResume --> AlreadyComplete{"total > 0 && done >= total?"}
AlreadyComplete --> |Yes| VerifyFull["Re-hash .part<br/>verify + promote"]
AlreadyComplete --> |No| EmitStarted["Emit Started(total)"]
EmitStarted --> Loop["GET with Range/If-Range"]
Loop --> Status{"HTTP status"}
Status --> |PartialContent| Stream["Stream chunks<br/>append .part + hash"]
Status --> |OK but Range ignored| Reset["Reset bytesDone=0<br/>delete .part if needed"]
Status --> |RequestedRangeNotSatisfiable| RetryNext["Delete .part<br/>retry from 0"]
Status --> |Server error| Backoff["Backoff + jitter<br/>retry up to MAX_ATTEMPTS"]
Stream --> Done{"EOF reached?"}
Done --> |Yes| Verify["Verify SHA-256<br/>atomicRename + write state"]
Verify --> Success{"Hash match?"}
Success --> |Yes| Complete["Emit Completed"]
Success --> |No| FailHash["Emit Failed(checksum)<br/>delete .part"]
Backoff --> Loop
Reset --> Loop
RetryNext --> Loop
FailNF --> End(["Exit"])
Complete --> End
FailHash --> End
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelDownloader.kt:252-310](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L310)

Key behaviors:
- Resume policy: Only resumes when live ETag matches saved ETag; otherwise restarts.
- Retry policy: Internal retries for transient errors with capped attempts and backoff; UI “Retry” restarts the flow from persisted state.
- Verification: Streams SHA-256 while downloading; re-hashes from disk when resuming a complete partial.
- Promotion: Uses atomic rename with fallback copy+delete for filesystem compatibility.

**Section sources**
- [ModelDownloader.kt:25-346](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L346)

### DownloadRepository
Orchestrates per-model jobs and exposes a stable StateFlow snapshot:
- Reconciles on-disk state at startup based on RAM constraints and presence of final/partial files
- Preflight checks ensure sufficient free storage (with headroom) before starting
- Manages job lifecycle: start, pause (cooperative cancel), discard, delete downloaded
- Maps downloader events to ModelState updates

```mermaid
classDiagram
class DownloadRepository {
-MutableStateFlow~Map~BonsaiModelId,ModelState~~ _states
-Map~BonsaiModelId,Job~ jobs
+reconcile(deviceRamGb)
+start(model, onPreflightBlocked) Boolean
+pause(modelId)
+discard(model)
+deleteDownloaded(model)
}
class ModelDownloader {
+dirFor(model) Path
+fileFor(model) ModelFile
+isDownloaded(model,file) Boolean
+hasPartial(model,file) Boolean
+download(model,file) Flow~DownloadEvent~
+readState(dir) DownloadState?
+discard(model,file)
+deleteDownloaded(model,file)
}
class DownloadModels {
<<sealed>> DownloadEvent
<<data>> DownloadState
<<enum>> ModelStatus
<<data>> ModelState
+requiredBytesFor(file) Long
+hfResolveUrl(model,file) String
}
class ModelCatalog {
+ALL : BonsaiModel[]
+byId(id) BonsaiModel
+default() BonsaiModel
+recommendedFor(deviceRamGb) BonsaiModel
+visibleFor(deviceRamGb, showExperimental) BonsaiModel[]
}
DownloadRepository --> ModelDownloader : "uses"
DownloadRepository --> DownloadModels : "maps events/status"
DownloadRepository --> ModelCatalog : "reads models"
ModelDownloader --> ModelCatalog : "selects file"
ModelDownloader --> DownloadModels : "emits events"
```

**Diagram sources**
- [DownloadRepository.kt:15-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L139)
- [ModelDownloader.kt:39-346](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L346)
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)
- [ModelCatalog.kt:64-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L161)

Lifecycle and state transitions:
- NOT_DOWNLOADED → DOWNLOADING → VERIFYING → READY
- Any intermediate failure → NOT_DOWNLOADED (with last event)
- PAUSED is set on cooperative cancellation; resume re-runs the same flow

**Section sources**
- [DownloadRepository.kt:15-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L139)

### Download Models and State
- DownloadEvent: Started, Progress, Verifying, Completed, Failed
- DownloadState: Persisted resume metadata including URL, ETag, bytes, total, optional SHA-256, and completion timestamp
- ModelStatus: NOT_DOWNLOADED, DOWNLOADING, PAUSED, READY, CORRUPT, TOO_LARGE_FOR_DEVICE
- Helpers: requiredBytesFor adds ~0.6x headroom; hfResolveUrl builds HuggingFace URLs

```mermaid
stateDiagram-v2
[*] --> NOT_DOWNLOADED
NOT_DOWNLOADED --> DOWNLOADING : "start()"
DOWNLOADING --> VERIFYING : "Verifying"
VERIFYING --> READY : "Completed"
VERIFYING --> NOT_DOWNLOADED : "Failed(checksum)"
DOWNLOADING --> PAUSED : "pause()/cancel()"
PAUSED --> DOWNLOADING : "resume()"
DOWNLOADING --> NOT_DOWNLOADED : "Failed(network)"
READY --> NOT_DOWNLOADED : "deleteDownloaded()"
NOT_DOWNLOADED --> NOT_DOWNLOADED : "TOO_LARGE_FOR_DEVICE (preflight)"
```

**Diagram sources**
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)
- [DownloadRepository.kt:29-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L29-L139)

**Section sources**
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)

### Model Catalog and Fork Upgrade Gate
- ModelCatalog defines all models, their stock Q2_0 files, optional fork-only PQ2_0 files, and MTP-enabled variants.
- ModelDownloader.fileFor selects stock vs fork/MTP based on useForkQuants flag.
- native/PIN.md documents the two-stage gate: stock-path smoke test must be green, then fork build plus the same smoke test on both platforms before flipping the catalog to PQ2_0 files.

```mermaid
flowchart TD
A["Stock path smoke test"] --> B{"Pass?"}
B --> |No| Block["Do not enable PQ2_0"]
B --> |Yes| C["Build PrismML fork<br/>run same smoke test on Android + iOS"]
C --> D{"Both pass?"}
D --> |No| Block
D --> |Yes| Flip["Flip catalog to PQ2_0 files<br/>rebuild only"]
```

**Diagram sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [ModelCatalog.kt:40-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L161)
- [ModelDownloader.kt:53-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L53-L65)

**Section sources**
- [ModelCatalog.kt:40-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L161)
- [ModelDownloader.kt:53-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L53-L65)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

### Platform HTTP Clients
- Android: OkHttp engine selected for streaming response bodies suitable for byte-level progress and resumable .part appends.
- iOS: Darwin engine configured for incremental streaming, redirects, cellular access, and timeout tuning; HTTP/2 supports Range natively.

```mermaid
graph LR
DM["ModelDownloader"] --> AHF["platformHttpClient()<br/>Android: OkHttp"]
DM --> IHF["platformHttpClient()<br/>iOS: Darwin"]
```

**Diagram sources**
- [HttpClientFactory.android.kt:7-14](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L7-L14)
- [HttpClientFactory.ios.kt:7-23](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L7-L23)

**Section sources**
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)

## Dependency Analysis
- DownloadRepository depends on ModelDownloader for I/O and on ModelCatalog for model definitions.
- ModelDownloader depends on platformHttpClient for networking and uses ModelCatalog for file selection and URL resolution.
- Tests validate serialization round-trip and forward-compatibility of DownloadState.

```mermaid
graph TB
DR["DownloadRepository"] --> DM["ModelDownloader"]
DM --> HC["platformHttpClient()"]
DM --> MC["ModelCatalog"]
DR --> MC
T["DownloadStateTest"] --> DMN["DownloadModels.DownloadState"]
```

**Diagram sources**
- [DownloadRepository.kt:15-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L139)
- [ModelDownloader.kt:39-346](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L346)
- [ModelCatalog.kt:64-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L161)
- [DownloadStateTest.kt:10-36](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt#L10-L36)

**Section sources**
- [DownloadRepository.kt:15-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L139)
- [ModelDownloader.kt:39-346](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L346)
- [ModelCatalog.kt:64-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L161)
- [DownloadStateTest.kt:10-36](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt#L10-L36)

## Performance Considerations
- Streaming downloads avoid full in-memory buffering by reading fixed-size buffers and writing directly to .part.
- Progress emission is throttled to a fixed interval to reduce UI churn while still providing responsive feedback.
- Exponential backoff with jitter prevents thundering herds on transient network issues.
- Preflight storage check includes ~0.6x headroom to accommodate KV/compute buffers beyond the weights file size.
- Platform HTTP engines are tuned for streaming: OkHttp on Android and Darwin on iOS with appropriate timeouts and redirect handling.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common scenarios and how the system handles them:
- Network probe fails: Emits Failed with retryable=true; UI can retry later.
- File not found on remote: Emits Failed with retryable=false; indicates catalog mismatch.
- Server ignores Range: Resets to zero bytes and restarts from scratch.
- RequestedRangeNotSatisfiable: Deletes stale .part and retries from beginning.
- Server errors (5xx): Retries with backoff; marks as retryable.
- Checksum mismatch: Emits Failed; deletes .part so next attempt starts fresh.
- Cooperative pause: Cancelling the collecting coroutine preserves .part and state.json; resume picks up where it left off.
- Disk preflight blocked: Repository returns false and invokes onPreflightBlocked with a human-readable message.

Validation and forward compatibility:
- DownloadState serializes and deserializes correctly, tolerating unknown keys for forward compatibility.

**Section sources**
- [ModelDownloader.kt:94-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L94-L250)
- [ModelDownloader.kt:252-310](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L310)
- [DownloadRepository.kt:49-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L139)
- [DownloadStateTest.kt:10-36](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt#L10-L36)

## Conclusion
The Download Management System provides a resilient, cross-platform solution for downloading large model files with resume support, integrity verification, and clear state management. Its layered design isolates orchestration, I/O, and platform specifics, while the catalog and fork upgrade gate ensure safe rollout of new quantizations. With streaming I/O, backoff retries, and cooperative pause semantics, it balances reliability and performance for large downloads on constrained devices.