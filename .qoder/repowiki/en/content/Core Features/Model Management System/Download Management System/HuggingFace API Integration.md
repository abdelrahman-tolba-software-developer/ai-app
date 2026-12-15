# HuggingFace API Integration

<cite>
**Referenced Files in This Document**
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [HttpClientFactory.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt)
- [HttpClientFactory.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt)
- [HttpClientFactory.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt)
- [fetch-sha256sums.sh](file://native/tools/fetch-sha256sums.sh)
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
This document explains how the application integrates with HuggingFace to discover, download, and verify Bonsai model files. It covers:
- Model discovery via HuggingFace repositories defined in the catalog
- The two-stage fork upgrade gate that controls switching from stock Q2_0 to PQ2_0 quantizations
- SHA256 integrity verification during and after downloads
- Practical patterns for querying metadata, handling rate limiting, implementing exponential backoff, and managing authentication tokens
- How ModelCatalog selects between Q2_0 and PQ2_0 based on platform capabilities and the fork upgrade gate status

## Project Structure
The HuggingFace integration spans a small set of focused modules:
- Catalog defines repos, file names, sizes, and expected SHA256 hashes
- Download layer resolves URLs, streams data, resumes partial downloads, verifies checksums, and persists resume state
- Network layer provides a Ktor client configured per platform (OkHttp on Android, Darwin on iOS)
- Native tooling fetches published SHA256SUMS to keep the catalog accurate
- A native pin document enforces the two-stage fork upgrade gate

```mermaid
graph TB
subgraph "App Layer"
Repo["DownloadRepository"]
UI["UI State"]
end
subgraph "Download Layer"
Downloader["ModelDownloader"]
Models["DownloadModels<br/>URL builder + events"]
Catalog["ModelCatalog<br/>repos, files, hashes"]
end
subgraph "Network Layer"
Factory["platformHttpClient()"]
OkHttp["Android: OkHttp"]
Darwin["iOS: Darwin"]
end
subgraph "HuggingFace"
HF["huggingface.co/<repo>/resolve/main/<file>"]
Sum["SHA256SUMS (published by repo)"]
end
Repo --> Downloader
Downloader --> Models
Downloader --> Catalog
Downloader --> Factory
Factory --> OkHttp
Factory --> Darwin
Downloader --> HF
Catalog --> Sum
```

**Diagram sources**
- [ModelCatalog.kt:31-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L31-L161)
- [DownloadModels.kt:52-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L52-L59)
- [ModelDownloader.kt:39-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L39-L65)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

**Section sources**
- [ModelCatalog.kt:31-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L31-L161)
- [DownloadModels.kt:1-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L1-L59)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

## Core Components
- ModelCatalog: Single source of truth mapping user-facing models to HuggingFace repos, filenames, sizes, and expected SHA256 hashes. It also exposes selection helpers used by the app.
- ModelDownloader: Resumable downloader that probes HuggingFace, streams data, handles Range requests, retries with exponential backoff, verifies SHA256, and promotes .part to final atomically.
- DownloadRepository: Orchestrates per-model jobs, reconciles disk state, and exposes UI-friendly status flows.
- DownloadModels: Shared types for events, persisted resume state, URL building, and preflight size checks.
- HttpClientFactory: Platform-specific Ktor clients (OkHttp on Android, Darwin on iOS).
- fetch-sha256sums.sh: Tool to pull published SHA256SUMS from HuggingFace repos to refresh catalog hashes.
- PIN.md: Documents the two-stage fork upgrade gate controlling when PQ2_0 files are enabled.

Key responsibilities:
- Discovery: Repos and filenames come from ModelCatalog; URLs are built at runtime.
- Quantization selection: Controlled by ModelDownloader.useForkQuants and catalog fields.
- Integrity: SHA256 verification against catalog values when present; otherwise size-only checks.
- Robustness: ETag-aware resume, retry with exponential backoff, atomic promotion.

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:25-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L65)
- [DownloadRepository.kt:15-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L43)
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

## Architecture Overview
The download flow is a pipeline: repository orchestrates a job, downloader resolves the URL, streams data with resume support, verifies integrity, and updates persistent state.

```mermaid
sequenceDiagram
participant UI as "UI"
participant Repo as "DownloadRepository"
participant DL as "ModelDownloader"
participant Net as "platformHttpClient()"
participant HF as "HuggingFace"
UI->>Repo : start(model)
Repo->>DL : download(model, fileFor(model))
DL->>HF : HEAD /resolve/main/<file>
HF-->>DL : 200 OK + ETag + Content-Length
DL->>DL : validate resume (.part + ETag)
DL->>HF : GET /resolve/main/<file> (Range if needed)
HF-->>DL : 206 PartialContent or 200
DL->>DL : stream bytes + update SHA256
DL->>DL : verifyAndPromoteWithHasher()
DL-->>Repo : Completed / Failed events
Repo-->>UI : StateFlow updates
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [DownloadModels.kt:52-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L52-L59)

## Detailed Component Analysis

### ModelCatalog: Repository and File Contract
ModelCatalog centralizes:
- HuggingFace repository identifiers
- Stock and fork-only file definitions (Q2_0 vs PQ2_0)
- Expected SHA256 hashes where available
- RAM-based visibility and recommendation logic

Quantization selection:
- Stock build uses Q2_0 files
- Fork build can use PQ2_0/MTP files once the upgrade gate passes
- Selection is controlled by ModelDownloader.useForkQuants and catalog fields

```mermaid
classDiagram
class ModelFile {
+string fileName
+long sizeBytes
+string expectedSha256
}
class BonsaiModel {
+BonsaiModelId id
+string displayName
+string hfRepo
+ModelFile stockFile
+ModelFile forkFile
+ModelFile forkMtpFile
+boolean mtpAvailable
+int minRamGb
+boolean experimental
}
class ModelCatalog {
+BonsaiModel[] ALL
+BonsaiModel default()
+BonsaiModel recommendedFor(deviceRamGb)
+BonsaiModel[] visibleFor(deviceRamGb, showExperimental)
}
ModelCatalog --> BonsaiModel : "contains"
BonsaiModel --> ModelFile : "uses"
```

**Diagram sources**
- [ModelCatalog.kt:5-62](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L62)
- [ModelCatalog.kt:64-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L161)

Practical usage patterns:
- Querying metadata: iterate ModelCatalog.ALL to list repos and files
- Selecting quantization: call ModelDownloader.fileFor(model) which chooses stock vs fork based on useForkQuants
- Visibility: use ModelCatalog.visibleFor(deviceRamGb, showExperimental) to filter models

**Section sources**
- [ModelCatalog.kt:31-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L31-L161)

### ModelDownloader: HuggingFace Download Pipeline
Responsibilities:
- Resolve HuggingFace URLs from catalog
- Probe remote file via HEAD to get ETag and Content-Length
- Resume partial downloads using Range and If-Range headers
- Stream bytes while computing SHA256 incrementally
- Retry failed requests with exponential backoff and jitter
- Verify integrity against expectedSha256 when present
- Promote .part to final atomically and persist resume state

```mermaid
flowchart TD
Start([Start download]) --> Head["HEAD resolve URL"]
Head --> Found{"Found?"}
Found --> |No| FailNotFound["Emit Failed (not found)"]
Found --> |Yes| Probe["Read ETag + Content-Length"]
Probe --> ResumeCheck{"Resume valid?"}
ResumeCheck --> |Yes| Continue["Continue from .part"]
ResumeCheck --> |No| Reset["Delete stale .part"]
Continue --> Get["GET with Range (If-Range)"]
Reset --> Get
Get --> Status{"HTTP status"}
Status --> |206| Stream["Stream bytes + hash"]
Status --> |200| Restart["Restart from 0 if needed"]
Status --> |Other| Backoff["Retry with backoff"]
Stream --> Done{"EOF reached?"}
Done --> |Yes| Verify["Verify SHA256"]
Done --> |No| Stream
Verify --> Promote{"Valid?"}
Promote --> |Yes| Finalize["Atomic rename + write state"]
Promote --> |No| Cleanup["Delete .part + emit Failed"]
Backoff --> Get
Finalize --> Complete([Completed])
Cleanup --> End([End])
Complete --> End
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelDownloader.kt:252-310](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L310)

Key behaviors:
- Exponential backoff: base delay doubles up to a cap, with random jitter
- Resume validation: honors .part only when live ETag matches stored ETag
- Integrity: streaming SHA256 compared to catalog expectedSha256 when provided
- Atomicity: promotes .part to final path safely, then writes resume state

**Section sources**
- [ModelDownloader.kt:25-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L65)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelDownloader.kt:252-310](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L310)

### DownloadRepository: Orchestration and State
Responsibilities:
- Reconcile on-disk files with in-memory status at startup
- Start/resume downloads with disk preflight checks
- Pause/cancel cooperatively (preserves .part)
- Delete partial or downloaded files and reset status
- Surface stable StateFlow of per-model states to UI

```mermaid
sequenceDiagram
participant App as "App"
participant Repo as "DownloadRepository"
participant DL as "ModelDownloader"
participant FS as "FileSystem"
App->>Repo : reconcile(deviceRamGb)
Repo->>DL : fileFor(model)
Repo->>FS : exists(final/part)
Repo-->>App : StateFlow snapshot
App->>Repo : start(model)
Repo->>DL : download(model, file)
DL-->>Repo : Progress/Verifying/Completed/Failed
Repo-->>App : StateFlow updates
```

**Diagram sources**
- [DownloadRepository.kt:29-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L29-L90)

**Section sources**
- [DownloadRepository.kt:15-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L140)

### Network Layer: Platform-Specific Clients
- Android: OkHttp engine enables streaming responses required for resumable downloads with byte-level progress
- iOS: Darwin engine configured for incremental streaming and HTTP/2 Range support

```mermaid
classDiagram
class HttpClientFactory {
<<expect>>
+platformHttpClient(configure) HttpClient
}
class AndroidFactory {
<<actual>>
+platformHttpClient(configure) HttpClient
}
class IOSFactory {
<<actual>>
+platformHttpClient(configure) HttpClient
}
HttpClientFactory <|.. AndroidFactory
HttpClientFactory <|.. IOSFactory
```

**Diagram sources**
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)

**Section sources**
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)

### Two-Stage Fork Upgrade Gate
The fork upgrade gate ensures safe transition from stock Q2_0 to PQ2_0/MTP quantizations:
- Stage 1: Stock-path smoke test must pass
- Stage 2: Fork build plus same smoke tests on both Android and iOS must pass
- Only then flip the catalog to PQ2_0 files via ModelCatalog.quantFor (controlled by ModelDownloader.useForkQuants)

```mermaid
stateDiagram-v2
[*] --> StockSmokeTest
StockSmokeTest --> PassStock : "stock smoke test green"
StockSmokeTest --> Fail : "stock smoke test fails"
PassStock --> ForkBuildSmokeTest : "build fork + run smoke tests"
ForkBuildSmokeTest --> EnablePQ2_0 : "both platforms pass"
ForkBuildSmokeTest --> Fail : "any platform fails"
EnablePQ2_0 --> [*]
Fail --> [*]
```

**Diagram sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)

### SHA256 Verification Process
Integrity is enforced through:
- Catalog-provided expectedSha256 for most files
- Streaming hash computation during download
- Post-download rehash when resuming full files
- Size-only verification when no SHA256SUMS are published

```mermaid
flowchart TD
Start([Start]) --> HasHash{"expectedSha256 present?"}
HasHash --> |Yes| StreamHash["Compute streaming SHA256"]
HasHash --> |No| SkipHash["Skip hash check"]
StreamHash --> Compare{"Match?"}
Compare --> |Yes| Promote["Promote .part -> final"]
Compare --> |No| Fail["Fail + delete .part"]
SkipHash --> Promote
Promote --> WriteState["Write download.state.json"]
WriteState --> End([Done])
Fail --> End
```

**Diagram sources**
- [ModelDownloader.kt:252-310](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L310)
- [ModelCatalog.kt:5-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L16)

**Section sources**
- [ModelDownloader.kt:252-310](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L310)
- [ModelCatalog.kt:5-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L16)

### Model Discovery and Metadata Queries
Discovery approach:
- Repositories and filenames are declared in ModelCatalog
- URLs are constructed at runtime using hfResolveUrl
- HEAD requests probe availability, ETag, and Content-Length
- SHA256SUMS files are fetched offline by tooling to refresh catalog hashes

Practical examples:
- List all models: iterate ModelCatalog.ALL
- Build download URL: hfResolveUrl(model, file)
- Probe remote metadata: HEAD request to resolve URL to read ETag and Content-Length
- Refresh hashes: run fetch-sha256sums.sh to generate Kotlin snippets for ModelCatalog

**Section sources**
- [ModelCatalog.kt:31-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L31-L161)
- [DownloadModels.kt:52-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L52-L59)
- [ModelDownloader.kt:94-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L94-L127)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

### Rate Limiting, Backoff, and Authentication
- Exponential backoff: implemented inside the download loop with doubling delays capped at a maximum and randomized jitter
- Retryable failures: network errors and server-side 5xx responses trigger retries; non-retryable cases (e.g., 404) fail fast
- Authentication tokens: not currently wired into the downloader; add token injection via platformHttpClient configuration if private repos require it

```mermaid
flowchart TD
Attempt([Attempt]) --> Request["Send GET/HEAD"]
Request --> Success{"Success?"}
Success --> |Yes| Proceed["Proceed"]
Success --> |No| Classify{"Retryable?"}
Classify --> |Yes| Wait["Wait backoffMs + jitter"]
Wait --> Attempt
Classify --> |No| Fail["Emit Failed (non-retryable)"]
```

**Diagram sources**
- [ModelDownloader.kt:143-235](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L143-L235)

**Section sources**
- [ModelDownloader.kt:143-235](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L143-L235)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)

### Quantization Selection with ModelCatalog
Selection rules:
- Stock build always uses Q2_0 files
- Fork build can use PQ2_0/MTP files when useForkQuants is true
- Visibility and recommendation depend on device RAM and experimental flags

```mermaid
flowchart TD
Start([Select file]) --> CheckGate{"useForkQuants?"}
CheckGate --> |No| UseStock["Use stockFile (Q2_0)"]
CheckGate --> |Yes| PreferMtp{"forkMtpFile available?"}
PreferMtp --> |Yes| UseMtp["Use forkMtpFile (PQ2_0 + MTP)"]
PreferMtp --> |No| UseFork["Use forkFile (PQ2_0)"]
UseStock --> End([Return ModelFile])
UseMtp --> End
UseFork --> End
```

**Diagram sources**
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)
- [ModelCatalog.kt:40-62](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L62)

**Section sources**
- [ModelDownloader.kt:52-65](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L52-L65)
- [ModelCatalog.kt:40-62](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L62)

## Dependency Analysis
High-level dependencies:
- DownloadRepository depends on ModelDownloader and ModelCatalog
- ModelDownloader depends on DownloadModels (URL builder), ModelCatalog (files/hashes), and platformHttpClient
- PlatformHttpClient implementations differ per platform but expose a common interface

```mermaid
graph LR
Repo["DownloadRepository"] --> DL["ModelDownloader"]
DL --> Models["DownloadModels"]
DL --> Catalog["ModelCatalog"]
DL --> Factory["platformHttpClient()"]
Factory --> OkHttp["Android OkHttp"]
Factory --> Darwin["iOS Darwin"]
```

**Diagram sources**
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)

**Section sources**
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)

## Performance Considerations
- Streaming downloads avoid buffering entire files in memory
- Progress emission throttled to reduce UI churn
- Resume reduces bandwidth and time on interruptions
- Atomic promotion minimizes risk of corrupt final files
- Exponential backoff prevents hammering servers under load

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- File not found on HuggingFace: indicates catalog mismatch; verify hfRepo and filename in ModelCatalog
- Checksum mismatch: triggers failure and deletes .part; re-run download to restart from scratch
- Stale ETag: resume is rejected; download restarts automatically
- Rate limiting or transient errors: handled by retry with exponential backoff; adjust backoff caps if needed
- Disk space insufficient: preflight blocks start; free space or choose smaller model

Operational tips:
- Use HEAD probing to confirm remote availability before starting large downloads
- Monitor DownloadEvent.Verifying to ensure integrity checks complete
- Inspect download.state.json for resume details when diagnosing partial downloads

**Section sources**
- [ModelDownloader.kt:94-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L94-L127)
- [ModelDownloader.kt:242-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L242-L250)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)

## Conclusion
The HuggingFace integration is centered around a robust, resumable downloader that validates integrity via SHA256, manages retries with exponential backoff, and respects platform-specific networking constraints. ModelCatalog serves as the authoritative source for repositories, files, and hashes, while the two-stage fork upgrade gate ensures safe transitions to PQ2_0 quantizations. Together, these components provide a reliable foundation for discovering, downloading, and verifying Bonsai models across Android and iOS.

[No sources needed since this section summarizes without analyzing specific files]