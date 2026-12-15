# ModelDownloader Core Implementation

<cite>
**Referenced Files in This Document**
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [HttpClientFactory.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt)
- [HttpClientFactory.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt)
- [HttpClientFactory.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt)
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
This document explains the core implementation of the model downloader responsible for resumable, streaming downloads of quantized model files. It focuses on:
- Resumable download architecture using Ktor’s streaming API and HTTP Range requests
- StateFlow-based progress tracking through a repository abstraction
- Error handling with automatic retry and exponential backoff
- Practical usage patterns for starting downloads, monitoring progress, implementing custom retry policies, and handling cancellation
- Integration with platform-specific networking via dependency injection

The design keeps platform differences isolated behind a common interface so that Android and iOS share identical download semantics while using their native HTTP engines.

## Project Structure
The download subsystem lives under `shared/src/commonMain/kotlin/com/bonsai/chat/download` and is complemented by platform-specific HTTP client factories under `shared/src/*/kotlin/com/bonsai/chat/net`.

```mermaid
graph TB
subgraph "Common"
MD["ModelDownloader"]
DR["DownloadRepository"]
DM["DownloadModels"]
end
subgraph "Android"
AHF["HttpClientFactory.android"]
end
subgraph "iOS"
IHF["HttpClientFactory.ios"]
end
MD --> DM
DR --> MD
MD --> AHF
MD --> IHF
```

**Diagram sources**
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)

**Section sources**
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)

## Core Components
- ModelDownloader: Implements resumable streaming downloads, ETag-aware resume validation, SHA-256 verification, atomic promotion from `.part` to final file, and persisted state for resume across app restarts.
- DownloadRepository: Orchestrates per-model jobs, exposes a `StateFlow` map of `ModelState`, handles preflight checks (RAM and storage), pause/resume semantics, and maps downloader events into UI-friendly status transitions.
- DownloadModels: Defines the event stream (`DownloadEvent`), persisted resume state (`DownloadState`), model status enum (`ModelStatus`), and helpers such as URL resolution and required disk space calculation.

Key responsibilities:
- Network layer: Ktor client configured per platform; supports streaming responses and Range headers.
- Storage layer: Okio filesystem operations for `.part` files, final files, and JSON state persistence.
- Progress tracking: Emits `Started`, `Progress`, `Verifying`, `Completed`, and `Failed` events at bounded intervals.
- Retry policy: Exponential backoff with jitter inside the flow; non-retryable failures short-circuit immediately.

**Section sources**
- [ModelDownloader.kt:25-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L366)
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)

## Architecture Overview
The system separates concerns between orchestration (repository), execution (downloader), and data contracts (models). Platform-specific HTTP engines are injected via an expect/actual factory.

```mermaid
classDiagram
class ModelDownloader {
+useForkQuants : Boolean
+dirFor(model) : Path
+fileFor(model) : ModelFile
+isDownloaded(model,file) : Boolean
+hasPartial(model,file) : Boolean
+downloadedPath(model,file) : String
+download(model,file) : Flow~DownloadEvent~
+discard(model,file) : void
+deleteDownloaded(model,file) : void
-verifyAndPromoteWithHasher(...)
-verifyAndPromote(...)
-hashFilePrefix(...)
-readState(dir) : DownloadState?
-writeState(dir,state) : void
}
class DownloadRepository {
+states : StateFlow~Map~BonsaiModelId, ModelState~~
+reconcile(deviceRamGb) : void
+start(model,onPreflightBlocked) : Boolean
+pause(modelId) : void
+discard(model) : void
+deleteDownloaded(model) : void
-setStatus(id,status,event) : void
}
class DownloadEvent {
<<sealed>>
}
class Started
class Progress
class Verifying
class Completed
class Failed
class DownloadState
class ModelStatus
class ModelState
ModelDownloader --> DownloadEvent : emits
DownloadRepository --> ModelDownloader : uses
DownloadRepository --> DownloadEvent : maps
DownloadRepository --> ModelState : maintains
DownloadState <.. ModelDownloader : persists
DownloadEvent <.. DownloadRepository : surfaces
```

**Diagram sources**
- [ModelDownloader.kt:39-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L347)
- [DownloadRepository.kt:20-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L20-L139)
- [DownloadModels.kt:7-50](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L50)

## Detailed Component Analysis

### Resumable Streaming Download Flow
ModelDownloader performs a HEAD probe to validate availability and obtain ETag and total size, then streams bytes with Range support. It writes to a `.part` file, updates persisted state, and promotes atomically after verification.

```mermaid
sequenceDiagram
participant UI as "UI / Repository"
participant Repo as "DownloadRepository"
participant Down as "ModelDownloader"
participant Net as "Ktor Client"
participant FS as "Okio FileSystem"
UI->>Repo : start(model)
Repo->>Down : download(model, file)
Down->>Net : HEAD(url)
Net-->>Down : ETag, Content-Length
Down->>FS : readState()
alt Final exists
Down-->>Repo : Completed
else Resume possible
Down->>Net : GET(url) with Range + If-Range
Net-->>Down : PartialContent or OK
loop Stream chunks
Down->>FS : append .part
Down->>Down : update hasher + bytesDone
Down-->>Repo : Progress(bytesDone,total,bps,eta)
Down->>FS : writeState()
end
Down->>Down : verifyAndPromoteWithHasher()
Down-->>Repo : Verifying -> Completed or Failed
else No resume
Down->>Net : GET(url) without Range
Down->>FS : write .part
Down-->>Repo : Progress ...
Down->>Down : verifyAndPromoteWithHasher()
Down-->>Repo : Completed or Failed
end
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)

**Section sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)

### StateFlow-Based Progress Tracking
DownloadRepository wraps each model’s job and exposes a `StateFlow<Map<BonsaiModelId, ModelState>>`. Each event from the downloader updates the corresponding entry, including progress snapshots. Cancellation sets the model to PAUSED while preserving partial data.

```mermaid
flowchart TD
Start([Start Download]) --> Preflight["Check RAM and free storage"]
Preflight --> |OK| LaunchJob["Launch coroutine for downloader.download()"]
Preflight --> |Blocked| ReportBlock["onPreflightBlocked(message)"]
LaunchJob --> Collect["Collect DownloadEvent"]
Collect --> Event{"Event type"}
Event --> |Started/Progress| UpdateProgress["Update ModelState.event"]
Event --> |Verifying| UpdateVerifying["Update ModelState.event"]
Event --> |Completed| SetReady["Set status READY"]
Event --> |Failed| SetNotDownloaded["Set status NOT_DOWNLOADED with reason"]
Collect --> Cancelled{"Cancelled?"}
Cancelled --> |Yes| SetPaused["Set status PAUSED"]
Cancelled --> |No| Collect
```

**Diagram sources**
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [DownloadModels.kt:37-50](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L37-L50)

**Section sources**
- [DownloadRepository.kt:20-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L20-L140)
- [DownloadModels.kt:37-50](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L37-L50)

### Retry Policy and Backoff
ModelDownloader implements exponential backoff with jitter for retryable errors within the download flow. Non-retryable failures (e.g., 404) terminate immediately. On transient errors, it retries up to a maximum number of attempts, reusing the `.part` file and updating persisted state before each attempt.

```mermaid
flowchart TD
A([Begin Attempt]) --> B["GET(url) with Range if bytesDone > 0"]
B --> C{"HTTP Status"}
C --> |206 PartialContent| D["Stream body to .part"]
C --> |200 OK| E["Server ignored Range<br/>Restart from 0"]
C --> |416 Not Satisfiable| F["Delete .part, reset bytesDone"]
C --> |Other| G["Mark lastError, set retryable based on status"]
D --> H["Emit Progress periodically"]
H --> I["Write DownloadState"]
I --> J{EOF reached}
J --> |Yes| K["Verify checksum"]
J --> |No| H
E --> L["Reset hasher, delete .part"] --> M["Continue stream"]
F --> N["Retry loop"]
G --> O["Backoff + jitter"] --> P{"Attempts left?"}
P --> |Yes| A
P --> |No| Q["Emit Failed(lastError, lastRetryable)"]
K --> R{"Checksum OK?"}
R --> |Yes| S["Atomic promote .part -> final"]
R --> |No| T["Delete .part, Emit Failed"]
```

**Diagram sources**
- [ModelDownloader.kt:143-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L143-L250)

**Section sources**
- [ModelDownloader.kt:143-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L143-L250)

### Error Handling Strategies
- Network probe failure: Emits a retryable `Failed` event and exits early.
- File not found (404): Emits a non-retryable `Failed` event.
- Unexpected HTTP status: Classifies retryability based on server error codes (5xx considered retryable).
- Range not satisfiable: Resets local state and retries from zero.
- Checksum mismatch: Deletes `.part` and emits a retryable failure.
- Cancellation: Preserves `.part` and persisted state; repository marks status as PAUSED.

**Section sources**
- [ModelDownloader.kt:94-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L94-L127)
- [ModelDownloader.kt:159-184](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L159-L184)
- [ModelDownloader.kt:220-249](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L220-L249)

### Data Models and Persistence
- DownloadEvent: Sealed interface representing lifecycle events including progress metrics and failure reasons.
- DownloadState: Serializable JSON object storing URL, ETag, byte offsets, SHA-256, and completion timestamp.
- ModelStatus: Enum describing model states such as NOT_DOWNLOADED, DOWNLOADING, PAUSED, READY, CORRUPT, TOO_LARGE_FOR_DEVICE.
- ModelState: Snapshot combining model reference, status, and latest event.

Persistence is best-effort; if writing state fails, resume falls back to `.part` size without ETag validation.

**Section sources**
- [DownloadModels.kt:7-50](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L50)
- [ModelDownloader.kt:312-329](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L312-L329)

### Platform-Specific Networking Integration
A common expect function returns a Ktor HttpClient configured per platform:
- Android: Uses OkHttp engine for streaming and byte-level control.
- iOS: Uses Darwin engine with redirects enabled, cellular access allowed, and a timeout interval suitable for large downloads.

Callers can pass configuration closures to adjust timeouts and negotiation without leaking engine types upward.

**Section sources**
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)

## Dependency Analysis
The downloader depends on:
- Ktor client for network I/O and streaming
- Okio filesystem for atomic file operations and buffering
- kotlinx.serialization for JSON state persistence
- Coroutines for asynchronous flows and structured concurrency

```mermaid
graph LR
MD["ModelDownloader"] --> K["Ktor Client"]
MD --> O["Okio FileSystem"]
MD --> S["kotlinx.serialization"]
MD --> C["Coroutines Flow"]
DR["DownloadRepository"] --> MD
DR --> SF["StateFlow"]
```

**Diagram sources**
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)

**Section sources**
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)

## Performance Considerations
- Streaming reads: The downloader reads in fixed-size buffers and streams directly to disk, avoiding full in-memory buffering.
- Progress emission cadence: Events are emitted at a bounded interval to reduce overhead while keeping UI responsive.
- Backoff cap: Exponential backoff is capped to prevent excessive delays during transient outages.
- Atomic promotion: Renaming `.part` to the final file ensures consistency even on crashes.
- Platform tuning: iOS configures a reasonable timeout interval and enables redirects; Android leverages OkHttp’s efficient streaming.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Network probe failed: Indicates connectivity or DNS issues; retryable — ensure network availability and retry.
- File not found on repo: Non-retryable; check catalog correctness and repo permissions.
- Checksum mismatch: Delete partial data and retry; verify catalog hash and network integrity.
- Too much memory pressure: Ensure device has sufficient RAM; repository preflight rejects insufficient devices.
- Insufficient storage: Pre-flight blocks start; free disk space or choose smaller quantization.
- Paused downloads: Canceling preserves `.part`; resume will continue from persisted state.

Practical examples:
- Initiating a download: Call repository.start(model) and handle preflight messages.
- Monitoring progress: Collect from repository.states and render DownloadEvent.Progress values.
- Custom retry policy: Wrap downloader.download() in your own retry logic using DownloadEvent.Failed.retryable to decide whether to retry.
- Cancellation: Dispose of the collection scope or call repository.pause(modelId) to preserve partial data.

**Section sources**
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [ModelDownloader.kt:94-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L94-L127)
- [ModelDownloader.kt:220-249](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L220-L249)

## Conclusion
ModelDownloader provides a robust, resumable, and verifiable download pipeline for large model files. It integrates cleanly with platform-specific HTTP engines, exposes rich progress information through StateFlow, and offers resilient error handling with automatic retry. DownloadRepository abstracts orchestration and state management, enabling straightforward integration into UI layers and future extensions such as custom retry policies and advanced cancellation strategies.

[No sources needed since this section summarizes without analyzing specific files]