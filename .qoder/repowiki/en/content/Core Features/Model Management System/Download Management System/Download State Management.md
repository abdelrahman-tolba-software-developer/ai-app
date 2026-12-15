# Download State Management

<cite>
**Referenced Files in This Document**
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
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
This document explains the download state management system used to download, verify, and persist model files. It focuses on:
- The persisted state data class and its fields
- The event-driven state machine that governs transitions between states
- Progress tracking and percentage calculation
- Observing state changes via StateFlow
- Persistence across app restarts
- UI synchronization patterns
- Testing strategies for state transitions and edge cases

The system is implemented as a small set of Kotlin modules under the shared source set, with a clear separation between low-level downloading (ModelDownloader), high-level orchestration and UI state (DownloadRepository), and shared data models (DownloadModels).

## Project Structure
The download subsystem lives under shared/src/commonMain/kotlin/com/bonsai/chat/download and uses shared models from com.bonsai.chat.models. Tests live under commonTest.

```mermaid
graph TB
subgraph "Shared Models"
DM["DownloadModels.kt"]
MC["ModelCatalog.kt"]
end
subgraph "Download Engine"
MD["ModelDownloader.kt"]
DR["DownloadRepository.kt"]
end
subgraph "Tests"
DST["DownloadStateTest.kt"]
end
DR --> MD
MD --> DM
DR --> DM
DR --> MC
MD --> MC
DST --> DM
DST --> MD
```

**Diagram sources**
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [DownloadStateTest.kt:1-76](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt#L1-L76)

**Section sources**
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

## Core Components
- DownloadEvent: A sealed interface describing events emitted by the downloader to the UI layer, including Started, Progress, Verifying, Completed, and Failed.
- DownloadState: A serializable data class representing persisted resume state for one file, including url, etag, doneBytes, totalBytes, sha256, and completedAtMs.
- ModelStatus: An enum representing the lifecycle status of a model file (NOT_DOWNLOADED, DOWNLOADING, PAUSED, READY, CORRUPT, TOO_LARGE_FOR_DEVICE).
- ModelState: A data class pairing a BonsaiModel with its current ModelStatus and an optional DownloadEvent.
- ModelDownloader: Resumable, retrying, hash-verifying downloader that emits DownloadEvent and persists DownloadState.
- DownloadRepository: Orchestrates per-model jobs, reconciles disk state at startup, exposes a stable StateFlow<Map<BonsaiModelId, ModelState>> to the UI, and handles pause/cancel/discard/delete operations.

Key responsibilities:
- ModelDownloader handles network I/O, range requests, streaming SHA-256 verification, atomic promotion, and persistence of DownloadState.
- DownloadRepository manages job lifecycle, preflight checks, UI state updates, and cooperative pause semantics.

**Section sources**
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)
- [ModelDownloader.kt:25-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L366)
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)

## Architecture Overview
The download flow is event-driven and resumable. The repository coordinates jobs and exposes a reactive snapshot to the UI. The downloader performs HTTP probing, resumes partial downloads when safe, streams progress, verifies integrity, and promotes partial files atomically.

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant Repo as "DownloadRepository"
participant Down as "ModelDownloader"
participant Net as "HTTP Client"
participant FS as "File System"
UI->>Repo : start(model)
Repo->>Repo : reconcile() / preflight
Repo->>Down : download(model, file)
Down->>Net : HEAD(url)
Net-->>Down : ETag, Content-Length
Down->>FS : read/write .part + download.state.json
loop Streaming
Down->>Net : GET(url) Range bytes=done-
Net-->>Down : PartialContent/OK
Down->>FS : appendSink(.part)
Down-->>Repo : DownloadEvent.Started/Progress
Repo-->>UI : StateFlow update
end
Down->>Down : verifyAndPromote(...)
Down-->>Repo : DownloadEvent.Verifying/Completed or Failed
Repo-->>UI : StateFlow update
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)

## Detailed Component Analysis

### Data Model: DownloadState and Events
- DownloadState captures:
  - url: target URL being downloaded
  - etag: server-side version tag used to validate resume safety
  - doneBytes: number of bytes already written to the partial file
  - totalBytes: expected total size
  - sha256: expected checksum when available
  - completedAtMs: timestamp when completion was recorded
- DownloadEvent variants:
  - Started(totalBytes): signals beginning of a new or resumed download
  - Progress(bytesDone, totalBytes, bytesPerSec, etaSeconds): periodic progress updates
  - Verifying: entering post-download verification
  - Completed: successful completion
  - Failed(reason, retryable): failure with guidance on whether retry is appropriate

These types are defined together to keep the contract between downloader and repository explicit.

**Section sources**
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)

### State Machine Logic and Valid Transitions
The effective state machine is driven by DownloadEvent emissions and mapped into ModelStatus by DownloadRepository.

Valid transitions:
- NOT_DOWNLOADED -> DOWNLOADING: when start() is called and preflight passes
- DOWNLOADING -> DOWNLOADING: on Started/Progress/Verifying events (UI updates only)
- DOWNLOADING -> READY: on Completed
- DOWNLOADING -> NOT_DOWNLOADED: on Failed (with event attached)
- DOWNLOADING -> PAUSED: on cooperative cancel (CancellationException)
- READY -> NOT_DOWNLOADED: on deleteDownloaded()
- PAUSED -> DOWNLOADING: on resume (start() re-runs the same flow)
- Any -> NOT_DOWNLOADED: on discard()

Invalid operations prevented:
- Starting an already active job returns early without launching a duplicate job
- Preflight rejects starts when free space is insufficient
- Resume is honored only if the live ETag matches; otherwise the partial is discarded and restarted
- If the server ignores Range and returns OK, the partial is deleted and the download restarts from zero
- RequestedRangeNotSatisfiable triggers deletion of the partial and retry from scratch

```mermaid
stateDiagram-v2
[*] --> NOT_DOWNLOADED
NOT_DOWNLOADED --> DOWNLOADING : "start()"
DOWNLOADING --> DOWNLOADING : "Started/Progress/Verifying"
DOWNLOADING --> READY : "Completed"
DOWNLOADING --> NOT_DOWNLOADED : "Failed"
DOWNLOADING --> PAUSED : "cancel()"
PAUSED --> DOWNLOADING : "resume()"
READY --> NOT_DOWNLOADED : "deleteDownloaded()"
NOT_DOWNLOADED --> NOT_DOWNLOADED : "discard()"
```

**Diagram sources**
- [DownloadRepository.kt:49-112](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L112)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)

**Section sources**
- [DownloadRepository.kt:49-112](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L112)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)

### Progress Tracking and Percentage Calculation
- Progress events are emitted periodically based on a fixed interval.
- Each event carries:
  - bytesDone: cumulative bytes written so far
  - totalBytes: expected total size
  - bytesPerSec: throughput computed over a rolling window
  - etaSeconds: estimated time remaining derived from throughput and remaining bytes
- Percentage calculation for UI:
  - percent = (bytesDone / totalBytes) * 100
  - When totalBytes is unknown or zero, percentage should be treated as indeterminate.

The downloader computes bytesPerSec using a moving window and derives ETA from remaining bytes divided by throughput.

**Section sources**
- [ModelDownloader.kt:190-214](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L190-L214)
- [DownloadModels.kt:7-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L20)

### Persistence and Resume Semantics
- Per-file state is stored in a JSON file next to the .part file.
- On resume:
  - The downloader reads saved state and compares the live ETag with the stored one.
  - If they match, it honors the partial file and continues from doneBytes.
  - If not, it deletes the partial and restarts from zero.
- On cancellation (cooperative pause), the current DownloadState is persisted so the user can resume later.
- On success, the partial file is atomically promoted to the final file name and the state is updated with completion metadata.

```mermaid
flowchart TD
Start(["Start download"]) --> Probe["HEAD(url) to get ETag and size"]
Probe --> HasPartial{"Has .part?"}
HasPartial --> |No| EmitStarted["Emit Started(total)"]
HasPartial --> |Yes| CheckETag{"Live ETag == Saved ETag?"}
CheckETag --> |Yes| Resume["Resume from doneBytes"]
CheckETag --> |No| Restart["Delete .part and restart"]
Resume --> Stream["Stream GET with Range"]
Restart --> Stream
Stream --> Progress["Emit Progress(bytesDone,total,bps,eta)"]
Progress --> Persist["Persist DownloadState"]
Persist --> Verify{"Verify SHA-256"}
Verify --> |Pass| Promote["Atomic rename .part -> final"]
Verify --> |Fail| Fail["Emit Failed(retryable=true)"]
Promote --> Complete["Emit Completed"]
Fail --> End(["End"])
Complete --> End
```

**Diagram sources**
- [ModelDownloader.kt:93-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L93-L127)
- [ModelDownloader.kt:149-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L149-L250)
- [ModelDownloader.kt:312-329](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L312-L329)

**Section sources**
- [ModelDownloader.kt:93-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L93-L127)
- [ModelDownloader.kt:149-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L149-L250)
- [ModelDownloader.kt:312-329](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L312-L329)

### Observing State Changes via StateFlow
- DownloadRepository exposes states: StateFlow<Map<BonsaiModelId, ModelState>>.
- UI observes this flow and renders each model’s status and latest event.
- Updates occur on:
  - Started/Progress/Verifying: attach event to existing ModelState
  - Completed: set status to READY and attach Completed event
  - Failed: set status back to NOT_DOWNLOADED and attach Failed event
  - Pause: set status to PAUSED
  - Discard/Delete: reset to NOT_DOWNLOADED

Example usage pattern:
- Collect states in the UI coroutine scope
- Map ModelState.status to UI labels/icons
- Use event to show transient messages (e.g., “Verifying…”, error reasons)

**Section sources**
- [DownloadRepository.kt:24-25](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L24-L25)
- [DownloadRepository.kt:64-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L64-L90)

### Handling State Persistence Across App Restarts
- At app start, call reconcile(deviceRamGb) to rebuild the in-memory map from disk:
  - For each model, determine status:
    - TOO_LARGE_FOR_DEVICE if device RAM < minRamGb
    - READY if final file exists
    - PAUSED if .part exists
    - NOT_DOWNLOADED otherwise
- This ensures UI reflects actual disk state even after process death.

**Section sources**
- [DownloadRepository.kt:29-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L29-L43)

### Implementing UI State Synchronization
- Keep a single subscription to DownloadRepository.states.
- For each model:
  - Render status icon/text based on ModelStatus
  - Show progress bar using DownloadEvent.Progress values
  - Show verification indicator on Verifying
  - Show error message on Failed.reason and offer Retry
- Retry behavior:
  - Call start(model) again; the downloader will pick up persisted DownloadState and resume safely if ETag matches.

**Section sources**
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)

### Testing Strategies in DownloadStateTest
The test suite validates:
- Serialization round-trip of DownloadState through JSON
- Forward compatibility by ignoring unknown keys during decoding
- Preflight headroom calculation (sizeBytes * 1.6)
- Unknown-size handling (preflight skipped when sizeBytes == 0)
- Hugging Face URL resolution shape
- Folder naming convention (lowercase id)

These tests ensure:
- Persistence format stability
- Correct preflight math
- Deterministic URL generation
- Predictable directory layout

**Section sources**
- [DownloadStateTest.kt:10-76](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt#L10-L76)
- [DownloadModels.kt:52-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L52-L59)
- [ModelCatalog.kt:12-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L12-L16)

## Dependency Analysis
The components have clear boundaries:
- DownloadRepository depends on ModelDownloader and shared models (BonsaiModel, ModelFile).
- ModelDownloader depends on platform abstractions (HttpClient, Sha256, FileSystem) and shared models.
- Tests depend on serialization utilities and catalog helpers.

```mermaid
classDiagram
class DownloadRepository {
+states : StateFlow<Map<BonsaiModelId, ModelState>>
+reconcile(deviceRamGb)
+start(model, onPreflightBlocked)
+pause(modelId)
+discard(model)
+deleteDownloaded(model)
}
class ModelDownloader {
+download(model, file) : Flow<DownloadEvent>
+isDownloaded(model, file) : Boolean
+hasPartial(model, file) : Boolean
+readState(dir) : DownloadState?
+discard(model, file)
+deleteDownloaded(model, file)
}
class DownloadModels {
<<sealed>> DownloadEvent
data DownloadState
enum ModelStatus
data ModelState
}
class ModelCatalog {
<<object>> ALL : List<BonsaiModel>
+byId(id) : BonsaiModel
+default() : BonsaiModel
}
DownloadRepository --> ModelDownloader : "uses"
DownloadRepository --> DownloadModels : "uses"
DownloadRepository --> ModelCatalog : "uses"
ModelDownloader --> DownloadModels : "emits/reads"
ModelDownloader --> ModelCatalog : "resolves files"
```

**Diagram sources**
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)
- [ModelDownloader.kt:25-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L366)
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

**Section sources**
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)
- [ModelDownloader.kt:25-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L366)
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

## Performance Considerations
- Progress emission is throttled to a fixed interval to avoid excessive UI updates.
- Throughput and ETA are computed over a rolling window to smooth out bursts.
- Atomic promotion avoids inconsistent final files; fallback copy+delete is used where atomic move is unsupported.
- Retries use exponential backoff with jitter to reduce server pressure.
- Preflight checks prevent starting downloads that cannot fit on the device.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Network probe failures:
  - The downloader emits Failed with retryable=true; retry later or check connectivity.
- File not found on remote:
  - Emitted as non-retryable; verify catalog configuration.
- Server ignores Range:
  - The downloader detects OK instead of PartialContent, deletes the partial, and restarts from zero.
- RequestedRangeNotSatisfiable:
  - The partial is removed and the download retries from scratch.
- Checksum mismatch:
  - Verification fails; the partial is removed and a retryable failure is emitted.
- Cooperative pause:
  - Cancelling the collecting coroutine preserves .part and DownloadState; resume later.

Operational tips:
- Use discard() to remove partials and reset to NOT_DOWNLOADED.
- Use deleteDownloaded() to remove final files and state.
- Always call reconcile() at startup to reflect disk state.

**Section sources**
- [ModelDownloader.kt:93-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L93-L127)
- [ModelDownloader.kt:149-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L149-L250)
- [ModelDownloader.kt:331-341](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L331-L341)
- [DownloadRepository.kt:29-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L29-L43)

## Conclusion
The download state management system provides a robust, resumable, and verifiable download pipeline with clear state transitions, persistent resume support, and reactive UI integration. By combining event-driven flows, careful ETag-based resume validation, streaming SHA-256 verification, and atomic file promotion, it ensures correctness and resilience against interruptions and concurrent access. The provided tests cover serialization, forward compatibility, preflight logic, and URL/path conventions, giving confidence in persistence and configuration behavior.

[No sources needed since this section summarizes without analyzing specific files]