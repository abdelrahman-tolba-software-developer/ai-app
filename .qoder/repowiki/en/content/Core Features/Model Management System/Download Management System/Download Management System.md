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
- [ForceDownloadTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/ForceDownloadTest.kt)
- [RestoredProgressTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/RestoredProgressTest.kt)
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
- [ModelDownloader.kt:1-430](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L430)
- [DownloadRepository.kt:1-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L160)
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [HttpClientFactory.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt)
- [HttpClientFactory.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt)

## Core Components
- ModelDownloader: Implements resumable streaming downloads, SHA-256 verification, atomic promotion from .part to final file, persisted resume state, exponential backoff retry, cooperative pause semantics, gated repository checks, and improved progress throttling.
- DownloadRepository: Orchestrates per-model jobs, reconciles disk state at startup, enforces preflight checks (RAM and storage), exposes a stable StateFlow snapshot of ModelState for UI consumption, and replays restored progress for paused downloads.
- DownloadModels: Defines events, persisted state, status enum, and helpers for required bytes and HuggingFace URL resolution.
- ModelCatalog: Central registry of models, quantization variants, sizes, hashes, and visibility/recommendation rules.
- Platform HTTP clients: Ktor engine selection (OkHttp on Android, Darwin on iOS) enabling streaming Range requests without full buffering.

Key responsibilities:
- Resume validation using ETag and If-Range headers
- Progress emission with bandwidth and ETA estimation
- Atomic rename and state persistence for crash safety
- Preflight checks for free storage and RAM constraints
- Two-stage fork upgrade gating for PQ2_0/MTP files
- Force-download allowlist integration so acknowledged oversized models reconcile to their real on-disk state instead of reverting to TOO_LARGE_FOR_DEVICE

**Section sources**
- [ModelDownloader.kt:26-403](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L26-L403)
- [DownloadRepository.kt:15-159](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L159)
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [HttpClientFactory.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt)
- [HttpClientFactory.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt)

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
- [ModelDownloader.kt:101-306](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L101-L306)
- [DownloadRepository.kt:69-110](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L69-L110)
- [HttpClientFactory.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt)
- [HttpClientFactory.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt)

## Detailed Component Analysis

### ModelDownloader
Implements a robust, resumable downloader with:
- ETag-aware resume validation and If-Range usage
- Streaming body reads with SHA-256 accumulation
- Exponential backoff with jitter for retryable failures
- Cooperative pause by preserving .part and state.json
- Atomic promotion from .part to final file and state persistence
- Gated repository checks that fail fast when tokens are missing or revoked
- Improved progress throttling and zero-rate feedback during retries

```mermaid
flowchart TD
Start(["download(model,file)"]) --> Probe["HEAD url<br/>get Content-Length + ETag"]
Probe --> NotFound{"404?"}
NotFound --> |Yes| FailNF["Emit Failed(not found)<br/>return"]
NotFound --> |No| CheckGated["Check gated repo<br/>and token"]
CheckGated --> AlreadyComplete{"total > 0 && done >= total?"}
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
- [ModelDownloader.kt:101-306](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L101-L306)
- [ModelDownloader.kt:308-349](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L308-L349)

Key behaviors:
- Resume policy: Only resumes when live ETag matches saved ETag; otherwise restarts.
- Retry policy: Internal retries for transient errors with capped attempts and backoff; UI “Retry” restarts the flow from persisted state.
- Verification: Streams SHA-256 while downloading; re-hashes from disk when resuming a complete partial.
- Promotion: Uses atomic rename with fallback copy+delete for filesystem compatibility.
- Gated repositories: Emits non-retryable failures when access requires a token that is missing or revoked.
- Progress reporting: Throttled to a fixed interval, flushes state on each tick, and emits zero-rate progress during backoff so the UI does not show stale speed.

**Section sources**
- [ModelDownloader.kt:26-403](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L26-L403)

### DownloadRepository
Orchestrates per-model jobs and exposes a stable StateFlow snapshot:
- Reconciles on-disk state at startup based on RAM constraints and presence of final/partial files
- Preflight checks ensure sufficient free storage (with headroom) before starting
- Manages job lifecycle: start, pause (cooperative cancel), discard, delete downloaded
- Maps downloader events to ModelState updates
- Supports force-allowed model IDs so acknowledged oversized models reconcile to their real on-disk state rather than always showing TOO_LARGE_FOR_DEVICE
- Replays persisted progress for paused downloads so the UI shows the correct percentage instead of 0%

```mermaid
classDiagram
class DownloadRepository {
-MutableStateFlow~Map~BonsaiModelId,ModelState~~ _states
-Map~BonsaiModelId,Job~ jobs
+reconcile(deviceRamGb, forceAllowed)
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
- [DownloadRepository.kt:15-159](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L159)
- [ModelDownloader.kt:39-403](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L403)
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)

Lifecycle and state transitions:
- NOT_DOWNLOADED → DOWNLOADING → VERIFYING → READY
- Any intermediate failure → NOT_DOWNLOADED (with last event)
- PAUSED is set on cooperative cancellation; resume re-runs the same flow
- Force-allowed oversized models reconcile to their actual on-disk state instead of staying stuck at TOO_LARGE_FOR_DEVICE

**Section sources**
- [DownloadRepository.kt:15-159](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L159)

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
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [DownloadRepository.kt:29-159](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L29-L159)

**Section sources**
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)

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
- [PIN.md](file://native/PIN.md)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [ModelDownloader.kt:53-79](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L53-L79)

**Section sources**
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [ModelDownloader.kt:53-79](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L53-L79)
- [PIN.md](file://native/PIN.md)

### Platform HTTP Clients
- Android: OkHttp engine selected for streaming response bodies suitable for byte-level progress and resumable .part appends.
- iOS: Darwin engine configured for incremental streaming, redirects, cellular access, and timeout tuning; HTTP/2 supports Range natively.

```mermaid
graph LR
DM["ModelDownloader"] --> AHF["platformHttpClient()<br/>Android: OkHttp"]
DM --> IHF["platformHttpClient()<br/>iOS: Darwin"]
```

**Diagram sources**
- [HttpClientFactory.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt)
- [HttpClientFactory.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt)

**Section sources**
- [HttpClientFactory.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt)
- [HttpClientFactory.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt)

## Dependency Analysis
- DownloadRepository depends on ModelDownloader for I/O and on ModelCatalog for model definitions.
- ModelDownloader depends on platformHttpClient for networking and uses ModelCatalog for file selection and URL resolution.
- Tests validate serialization round-trip, forward-compatibility of DownloadState, force-download allowlist behavior, and restored progress replay.

```mermaid
graph TB
DR["DownloadRepository"] --> DM["ModelDownloader"]
DM --> HC["platformHttpClient()"]
DM --> MC["ModelCatalog"]
DR --> MC
T1["DownloadStateTest"] --> DMN["DownloadModels.DownloadState"]
T2["ForceDownloadTest"] --> DR
T3["RestoredProgressTest"] --> DR
```

**Diagram sources**
- [DownloadRepository.kt:15-159](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L159)
- [ModelDownloader.kt:39-403](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L403)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [DownloadStateTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt)
- [ForceDownloadTest.kt:1-104](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/ForceDownloadTest.kt#L1-L104)
- [RestoredProgressTest.kt:1-104](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/RestoredProgressTest.kt#L1-L104)

**Section sources**
- [DownloadRepository.kt:15-159](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L159)
- [ModelDownloader.kt:39-403](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L403)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [DownloadStateTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt)
- [ForceDownloadTest.kt:1-104](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/ForceDownloadTest.kt#L1-L104)
- [RestoredProgressTest.kt:1-104](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/RestoredProgressTest.kt#L1-L104)

## Performance Considerations
- Streaming downloads avoid full in-memory buffering by reading fixed-size buffers and writing directly to .part.
- Progress emission is throttled to a fixed interval to reduce UI churn while still providing responsive feedback.
- Exponential backoff with jitter prevents thundering herds on transient network issues.
- Preflight storage check includes ~0.6x headroom to accommodate KV/compute buffers beyond the weights file size.
- Platform HTTP engines are tuned for streaming: OkHttp on Android and Darwin on iOS with appropriate timeouts and redirect handling.
- Zero-rate progress ticks are emitted during backoff so the UI reflects no active transfer instead of stale speed.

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
- Gated repository: Emits non-retryable failure when a token is required but missing or revoked.
- Force-allowed oversized models: Reconcile to their real on-disk state instead of remaining stuck at TOO_LARGE_FOR_DEVICE.
- Restored progress: Paused downloads display the persisted percentage instead of 0% after relaunch.

Validation and forward compatibility:
- DownloadState serializes and deserializes correctly, tolerating unknown keys for forward compatibility.
- Force-download allowlist settings round-trip through JSON and preserve legacy fields.
- Restored progress tests confirm folder layout and percentage calculations remain aligned with the downloader contract.

**Section sources**
- [ModelDownloader.kt:101-306](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L101-L306)
- [ModelDownloader.kt:308-349](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L308-L349)
- [DownloadRepository.kt:37-159](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L37-L159)
- [DownloadStateTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt)
- [ForceDownloadTest.kt:1-104](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/ForceDownloadTest.kt#L1-L104)
- [RestoredProgressTest.kt:1-104](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/RestoredProgressTest.kt#L1-L104)

## Conclusion
The Download Management System provides a resilient, cross-platform solution for downloading large model files with resume support, integrity verification, and clear state management. Its layered design isolates orchestration, I/O, and platform specifics, while the catalog and fork upgrade gate ensure safe rollout of new quantizations. With streaming I/O, backoff retries, cooperative pause semantics, improved progress reporting, force-download allowlist support, and restored progress replay, it balances reliability and performance for large downloads on constrained devices.