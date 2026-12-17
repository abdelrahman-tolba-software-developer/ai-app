# Model Download Flow

<cite>
**Referenced Files in This Document**
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
- [Platform.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
- [HttpClientFactory.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt)
- [PhononVoicePack.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt)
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
This document explains the complete model download flow for quantized GGUF models: how models are discovered, selected by platform and settings, downloaded from Hugging Face with resume support, verified via SHA-256, and persisted so the UI can track progress and errors. It also covers error handling, memory management during large transfers, background coordination, and the generic file download pathway used to acquire natural voice checkpoints alongside model files.

## Project Structure
The download subsystem is split into a small set of focused modules:
- Catalog and data models define available models, files, sizes, and expected hashes.
- The downloader implements resumable HTTP downloads, streaming hashing, promotion to final files, and a generic `downloadTo` entry point for arbitrary assets.
- The repository orchestrates jobs, exposes state to the UI, and handles pause/resume semantics.
- Platform primitives provide storage roots, hashing, device facts, and network type.
- AppGraph wires everything together and coordinates first-launch auto-start.
- Voice pack integration reuses the same downloader for natural voice checkpoint files.

```mermaid
graph TB
subgraph "Catalog"
MC["ModelCatalog<br/>BonsaiModel + ModelFile"]
end
subgraph "Download"
MD["ModelDownloader<br/>HTTP + SHA-256 + .part + downloadTo"]
DR["DownloadRepository<br/>jobs + StateFlow"]
DM["DownloadModels<br/>events + state"]
VP["VoicePackStore<br/>Phonon checkpoint"]
end
subgraph "Platform"
PF["Platform expect<br/>Sha256, storageInfo, currentTimeMillis"]
PA["Platform.android"]
PI["Platform.ios"]
end
subgraph "App"
AG["AppGraph<br/>init + reconcile + ensureModelLoaded"]
SS["SettingsStore<br/>settings.json"]
end
HF["HuggingFace API<br/>resolve/main/{file} or resolve/{revision}/{file}"]
FS["File System<br/>.part -> final rename"]
MC --> MD
DM --> DR
DR --> MD
VP --> MD
MD --> PF
PF --> PA
PF --> PI
MD --> HF
MD --> FS
AG --> DR
AG --> SS
```

**Diagram sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:1-438](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L438)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [Platform.ios.kt:1-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L165)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [AppSettings.kt:1-76](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L76)
- [PhononVoicePack.kt:1-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L1-L131)

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:1-438](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L438)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [AppSettings.kt:1-76](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L76)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [Platform.ios.kt:1-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L165)
- [PhononVoicePack.kt:1-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L1-L131)

## Core Components
- ModelCatalog: declares all downloadable models, their Hugging Face repos, file names, sizes, and expected SHA-256 values; provides visibility and recommendation helpers.
- ModelDownloader: performs resumable downloads with Range requests, ETag validation, streamed SHA-256 verification, atomic promotion, persistent state, and a generic `downloadTo(url, dir, file)` method for non-catalog assets.
- DownloadRepository: manages per-model jobs, disk preflight checks, pause/resume, and exposes a stable StateFlow map of ModelState to the UI.
- DownloadModels: defines events (Started, Progress, Verifying, Completed, Failed), persisted state, status enum, and URL resolution helper.
- Platform: abstracts Sha256, storage info, time, and memory pressure across Android/iOS.
- AppGraph: wires components, reconciles on start, and optionally auto-starts the recommended model on unmetered networks.
- SettingsStore: persists app settings including active model selection and the Hugging Face read token.
- VoicePackStore: uses `ModelDownloader.downloadTo` to fetch natural voice checkpoint files sequentially under a shared directory.

Key responsibilities:
- Discovery: ModelCatalog.ALL and visibleFor/recommendedFor.
- Selection: ModelDownloader.fileFor uses useForkQuants to pick stock Q2_0 or fork PQ2_0/MTP.
- Download: ModelDownloader.download() streams bytes, updates SHA-256, emits progress, and promotes .part to final.
- Generic asset download: ModelDownloader.downloadTo accepts any URL and target directory, sharing resume state and verification logic with model downloads.
- Verification: SHA-256 compared against catalog when present; size-only when not published.
- Persistence: download.state.json tracks url, etag, doneBytes, totalBytes, sha256, completedAtMs.
- UI state: DownloadRepository maps events to ModelState and ModelStatus.
- Voice checkpoint lifecycle: VoicePackStore coordinates sequential downloads, aggregates progress, and exposes Ready/Downloading/Failed states.

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:1-438](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L438)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [AppSettings.kt:1-76](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L76)
- [PhononVoicePack.kt:1-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L1-L131)

## Architecture Overview
End-to-end flow from catalog to loaded model, plus the generic asset download path used by natural voice checkpoints:

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant Repo as "DownloadRepository"
participant VP as "VoicePackStore"
participant Down as "ModelDownloader"
participant Net as "Ktor HttpClient"
participant HF as "HuggingFace API"
participant FS as "File System"
participant Plat as "Platform.Sha256"
UI->>Repo : start(model)
Repo->>Down : download(model, file)
Down->>HF : HEAD /resolve/main/{file}
HF-->>Down : Content-Length, ETag
alt Resume possible
Down->>FS : read .part size
Down->>HF : GET Range=bytes=N- If-Range=ETag
else Fresh
Down->>HF : GET
end
HF-->>Down : PartialContent/OK stream
loop Stream chunks
Down->>Plat : update(bytes)
Down->>FS : append .part
Down-->>Repo : Progress(bytesDone,total,bps,eta)
Down->>FS : writeState(download.state.json)
end
Down->>Plat : digestHex()
Down->>FS : atomicRename(.part -> final)
Down-->>Repo : Completed
UI->>VP : download()
loop For each voice file
VP->>Down : downloadTo(url, dir, file)
Down->>HF : HEAD resolve/{revision}/{file}
HF-->>Down : Content-Length, ETag
Down->>FS : append .part + hash + emit Progress
Down->>FS : verifyAndPromoteWithHasher
Down-->>VP : Completed
end
VP-->>UI : Ready or Failed
```

**Diagram sources**
- [ModelDownloader.kt:101-314](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L101-L314)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [DownloadModels.kt:7-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L20)
- [Platform.kt:27-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L27-L34)
- [PhononVoicePack.kt:86-112](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L86-L112)

## Detailed Component Analysis

### ModelCatalog: discovery and quantization selection
- ALL lists every supported model with hfRepo, stockFile (Q2_0), optional forkFile (PQ2_0), optional forkMtpFile (PQ2_0 + MTP), minRamGb, and experimental flag.
- visibleFor filters out experimental unless showExperimental is true and enforces minRamGb.
- recommendedFor selects 2B on low-RAM devices, otherwise 4B default; 27B never auto-selected.
- Quant selection at runtime is delegated to ModelDownloader.fileFor using useForkQuants.

```mermaid
flowchart TD
A["User picks model"] --> B["visibleFor(deviceRamGb, showExperimental)"]
B --> C{"experimental?"}
C --> |Yes & showExperimental| D["Include if deviceRamGb >= minRamGb"]
C --> |No| E["Exclude"]
D --> F["Return list"]
E --> F
```

**Diagram sources**
- [ModelCatalog.kt:147-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L147-L160)

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

### ModelDownloader: resumable download, SHA-256 verification, promotion, and generic asset transfer
- URL resolution: hfResolveUrl builds https://huggingface.co/{hfRepo}/resolve/main/{fileName}.
- Probe: HEAD request obtains Content-Length and ETag; NotFound yields non-retryable failure.
- Resume logic:
  - Reads existing .part size.
  - Honours resume only if live ETag matches saved etag; otherwise deletes stale .part and restarts.
  - If part already equals total, skips to verify-and-promote path.
- Streaming download:
  - Sends Range header; If-Range used when ETag known.
  - Handles PartialContent, OK (server ignored Range), RequestedRangeNotSatisfiable, and other statuses with exponential backoff + jitter.
  - Streams into .part while updating SHA-256 and emitting Progress every PROGRESS_INTERVAL_MS.
  - Persists download.state.json with url, etag, doneBytes, totalBytes.
- Verification and promotion:
  - When expectedSha256 is present, compares digestHex(); mismatch triggers retryable failure and deletion of .part.
  - On success, atomically renames .part to final and writes completed state with sha256 and timestamp.
- Cooperative pause: cancelling the collecting coroutine preserves .part and state; resume re-runs the flow.
- Generic download: downloadTo(url, dir, file) applies the same probe, resume, streaming, hashing, and promotion pipeline to any URL and target directory. It is used by VoicePackStore to download natural voice checkpoint files that share a directory and its resume state.

```mermaid
flowchart TD
S(["download(model,file)"]) --> U["hfResolveUrl + create dir"]
U --> F{"final exists?"}
F --> |Yes| Cmp["Emit Completed"] --> End
F --> |No| H["HEAD url"]
H --> HN{"NotFound?"}
HN --> |Yes| NF["Emit Failed(notFound)"] --> End
HN --> |No| P["Read ETag, Content-Length"]
P --> R["ResumeFrom = .part size"]
R --> E{"ETag match saved?"}
E --> |No| RS["Delete stale .part, resumeFrom=0"]
E --> |Yes| T["If resumeFrom==total -> verify+promote"]
RS --> T
T --> |Skip| ST["Emit Started(total)"]
ST --> L["Loop GET with Range/If-Range"]
L --> CH{"Status"}
CH --> |PartialContent| W["Append .part + hash + emit Progress + writeState"]
CH --> |OK & bytesDone>0| X["Reset bytesDone=0, delete .part, continue"]
CH --> |RequestedRangeNotSatisfiable| RD["Delete .part, reset, continue"]
CH --> |Other| RB["Backoff + retry"]
W --> EOF{"EOF?"}
EOF --> |No| W
EOF --> |Yes| V["verifyAndPromoteWithHasher"]
V --> VH{"SHA-256 ok?"}
VH --> |No| VF["Delete .part, Emit Failed(checksum)"] --> End
VH --> |Yes| PR["atomicRename(.part->final), writeState(completed)"]
PR --> CM["Emit Completed"] --> End
G(["downloadTo(url,dir,file)"]) --> G1["Create dir, resolve part/final"]
G1 --> G2{"final exists?"}
G2 --> |Yes| GC["Emit Completed"] --> GE
G2 --> |No| GH["HEAD url"]
GH --> GN{"NotFound?"}
GN --> |Yes| GF["Emit Failed(notFound)"] --> GE
GN --> |No| GP["Probe ETag, total, resumeFrom"]
GP --> GE["Same streaming + verify + promote pipeline"]
```

**Diagram sources**
- [ModelDownloader.kt:101-314](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L101-L314)
- [ModelDownloader.kt:316-357](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L316-L357)
- [DownloadModels.kt:57-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L57-L59)

**Section sources**
- [ModelDownloader.kt:1-438](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L438)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)

### VoicePackStore: natural voice checkpoint download through downloadTo
- PhononVoicePack defines repo, pinned revision, folder, language, and the four CPU checkpoint files with sizes and SHA-256 values.
- VoicePackStore creates a shared directory under rootDir, checks readiness, and downloads missing files one at a time.
- Each file is fetched with `downloader.downloadTo(PhononVoicePack.url(file), dir, file)`, which shares resume state keyed by URL within the directory.
- Progress is aggregated across files: doneBefore accumulates completed file sizes, and the current file’s bytesDone are added to produce a combined Downloading state.
- Failure stops the sequence and reports the last error; completion verifies all files exist before marking Ready.

```mermaid
flowchart TD
VS["VoicePackStore.download()"] --> VJ["Launch job if idle"]
VJ --> VF["Iterate PhononVoicePack.FILES"]
VF --> FE{"file exists?"}
FE --> |Yes| FB["doneBefore += size"] --> VN["Next file"]
FE --> |No| VD["downloader.downloadTo(url, dir, file)"]
VD --> VE["Collect Started/Progress/Verifying/Completed/Failed"]
VE --> VC{"failed?"}
VC --> |Yes| VSF["_state = Failed(reason)"] --> VE
VC --> |No| VNB["doneBefore += file.sizeBytes"] --> VN
VN --> VR{"All files done?"}
VR --> |Yes| VRR["isReady() ? Ready : Failed"] --> VE
VR --> |No| VF
```

**Diagram sources**
- [PhononVoicePack.kt:26-42](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L26-L42)
- [PhononVoicePack.kt:59-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L59-L131)
- [ModelDownloader.kt:110-314](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L110-L314)

**Section sources**
- [PhononVoicePack.kt:1-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L1-L131)
- [ModelDownloader.kt:1-438](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L438)

### DownloadRepository: job orchestration, pause/resume, UI state
- reconcile(deviceRamGb): scans ModelCatalog.ALL, sets TOO_LARGE_FOR_DEVICE, READY, PAUSED, or NOT_DOWNLOADED based on on-disk state.
- start(model): runs disk preflight (requiredBytesFor(file) vs freeBytes); launches a coroutine that collects ModelDownloader.download() events and updates StateFlow.
- Pause: cancels the job; cooperative cancellation keeps .part and state; status becomes PAUSED.
- Discard/delete: removes partial/final files and resets status.

```mermaid
classDiagram
class DownloadRepository {
+reconcile(deviceRamGb)
+start(model, onPreflightBlocked) Boolean
+pause(modelId)
+discard(model)
+deleteDownloaded(model)
-setStatus(id, status, event)
}
class ModelDownloader {
+download(model, file) Flow~DownloadEvent~
+downloadTo(url, dir, file) Flow~DownloadEvent~
+isDownloaded(model, file) Boolean
+hasPartial(model, file) Boolean
+fileFor(model) ModelFile
}
class DownloadEvent {
<<sealed>>
}
class ModelState {
+model BonsaiModel
+status ModelStatus
+event DownloadEvent?
}
DownloadRepository --> ModelDownloader : "uses"
DownloadRepository --> DownloadEvent : "emits"
DownloadRepository --> ModelState : "exposes"
```

**Diagram sources**
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ModelDownloader.kt:1-438](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L438)
- [DownloadModels.kt:7-50](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L50)

**Section sources**
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)

### Platform integration: hashing, storage, and network
- Sha256: streaming implementation per platform (Android MessageDigest, iOS CoreCrypto).
- Storage: modelRootDir returns app-private directory; storageInfo reports free/total bytes for preflight.
- Network: isNetworkUnmetered gates first-launch auto-start.
- Time: currentTimeMillis drives progress rate sampling.

```mermaid
graph LR
MD["ModelDownloader"] --> SH["Platform.Sha256"]
MD --> SI["storageInfo()"]
MD --> TM["currentTimeMillis()"]
SH --> SA["Platform.android.Sha256"]
SH --> SI2["Platform.ios.Sha256"]
```

**Diagram sources**
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [Platform.android.kt:88-103](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L88-L103)
- [Platform.ios.kt:103-131](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L103-L131)

**Section sources**
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [Platform.ios.kt:1-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L165)

### AppGraph: wiring, reconciliation, and first-launch auto-start
- Initializes SettingsStore, ModelDownloader, DownloadRepository, and others.
- Calls downloadRepo.reconcile(deviceRamGb) to populate initial UI state.
- firstLaunchAutoStart starts the recommended model on unmetered networks and marks firstLaunchDone.
- ensureModelLoaded validates the final file exists before loading into the engine.
- SettingsStore persists hfToken, which ModelDownloader attaches as Authorization when downloading gated repositories.

```mermaid
sequenceDiagram
participant App as "AppGraph"
participant SS as "SettingsStore"
participant DR as "DownloadRepository"
participant MC as "ModelCatalog"
App->>SS : load()
App->>DR : reconcile(deviceRamGb)
App->>MC : recommendedFor(deviceRamGb)
App->>DR : start(recommended)
DR-->>App : StateFlow updates
```

**Diagram sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [AppGraph.kt:135-148](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L135-L148)
- [AppSettings.kt:23-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L23-L43)

**Section sources**
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [AppSettings.kt:1-76](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L76)

## Dependency Analysis
- ModelCatalog depends on no runtime services; it is pure metadata.
- ModelDownloader depends on:
  - Platform.sha256, currentTimeMillis
  - Ktor HttpClient (platformHttpClient)
  - Okio FileSystem for .part, final, and state.json
- DownloadRepository depends on ModelDownloader, ModelCatalog, and platform storageInfo.
- AppGraph depends on SettingsStore, ModelDownloader, DownloadRepository, and platform device facts.
- VoicePackStore depends on ModelDownloader and PhononVoicePack metadata.

```mermaid
graph TB
MC["ModelCatalog"]
MD["ModelDownloader"]
DR["DownloadRepository"]
VP["VoicePackStore"]
AG["AppGraph"]
SS["SettingsStore"]
PF["Platform"]
HF["HuggingFace"]
FS["File System"]
MC --> MD
MD --> PF
MD --> HF
MD --> FS
DR --> MD
DR --> MC
DR --> PF
VP --> MD
VP --> MC
AG --> DR
AG --> SS
AG --> PF
```

**Diagram sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:1-438](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L438)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [PhononVoicePack.kt:1-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L1-L131)

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:1-438](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L438)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [PhononVoicePack.kt:1-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L1-L131)

## Performance Considerations
- Streaming I/O: 64 KB buffers minimize allocations; progress emitted every ~250 ms to avoid UI churn.
- Backoff: exponential backoff capped at 30 seconds with jitter reduces server pressure on transient failures.
- Disk preflight: requiredBytesFor adds ~0.6x headroom for KV/compute buffers to prevent mid-download OOM/disk-full.
- Atomic promotion: minimizes risk of corrupt final files; fallback copy+delete ensures compatibility across filesystems.
- Memory pressure: platform callbacks unload the engine to free RAM; downloads themselves do not hold large buffers beyond streaming.
- Shared resume state: multiple files in the same directory share download.state.json; sequential processing avoids concurrent resume collisions.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Network probe failed: HEAD request failed; retryable. Check connectivity and proxy settings.
- File not found on repo: Non-retryable; catalog may be stale — refresh ModelCatalog entries.
- Unexpected HTTP status: Retryable for server errors; client retries with backoff.
- Checksum mismatch after resume or verification: .part deleted; restart download to recompute hash.
- Disk space insufficient: Preflight blocks start; free space or reduce model size.
- Corrupted partial: discard clears .part and state; resume will restart cleanly.
- Gated repository access: Ensure SettingsStore.hfToken is configured; ModelDownloader attaches Authorization when present.
- Natural voice checkpoint incomplete: VoicePackStore reports Failed when any file fails; delete and retry to clear partial state.

Operational tips:
- Use pause to keep .part for later resume; resume re-collects the same flow.
- Inspect download.state.json next to .part for url, etag, doneBytes, totalBytes, sha256, completedAtMs.
- For repositories without SHA256SUMS, verification falls back to size-only; integrity relies on exact size match.
- For voice packs, ensure all four files exist under voices/phonon-31m-en; VoicePackStore.isReady validates presence before marking Ready.

**Section sources**
- [ModelDownloader.kt:121-160](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L121-L160)
- [ModelDownloader.kt:182-314](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L182-L314)
- [ModelDownloader.kt:316-357](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L316-L357)
- [DownloadRepository.kt:49-112](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L112)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [PhononVoicePack.kt:78-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/PhononVoicePack.kt#L78-L131)
- [AppSettings.kt:25-31](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L25-L31)

## Conclusion
The download flow integrates catalog-driven discovery, platform-aware quantization selection, resilient resumable HTTP transfers, streaming SHA-256 verification, and robust state persistence. The new generic `downloadTo` method extends this pipeline to arbitrary assets, enabling natural voice checkpoint acquisition through the same resume, hashing, and promotion logic. DownloadRepository exposes clear UI state and supports pause/resume semantics, while AppGraph coordinates initialization and first-launch behavior. Together these components ensure safe, efficient, and user-friendly model and asset acquisition across platforms.

[No sources needed since this section summarizes without analyzing specific files]