# SHA256 Verification Process

<cite>
**Referenced Files in This Document**
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [Platform.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
- [fetch-sha256sums.sh](file://native/tools/fetch-sha256sums.sh)
- [PIN.md](file://native/PIN.md)
- [ModelCatalogTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt)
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
10. [Appendices](#appendices)

## Introduction
This document explains how model integrity is enforced using SHA256 verification during model downloads. It covers:
- Where expected hashes are declared (ModelFile specifications in ModelCatalog).
- How hashes are computed and compared during download completion.
- Failure handling when checksums do not match, including automatic re-download behavior.
- Security implications of verifying model files before loading them.
- The relationship between verification and the two-stage fork upgrade gate process.

The goal is to ensure that only byte-exact, unmodified model files are loaded by the app, protecting users from corrupted or tampered artifacts.

## Project Structure
SHA256 verification spans three layers:
- Catalog layer: declares file names, sizes, and expected SHA256 hashes.
- Download layer: streams data, computes SHA256 incrementally, compares against catalog, and promotes partial files atomically.
- Platform layer: provides a streaming SHA256 implementation for Android and iOS.

```mermaid
graph TB
subgraph "Catalog"
MC["ModelCatalog.kt<br/>ModelFile.expectedSha256"]
end
subgraph "Download Pipeline"
MD["ModelDownloader.kt<br/>download() + verifyAndPromote*()"]
DR["DownloadRepository.kt<br/>start() + event mapping"]
DM["DownloadModels.kt<br/>DownloadEvent + requiredBytesFor()"]
end
subgraph "Platform"
PK["Platform.kt<br/>expect Sha256"]
PA["Platform.android.kt<br/>actual Sha256"]
PI["Platform.ios.kt<br/>actual Sha256"]
end
subgraph "Tooling"
FS["fetch-sha256sums.sh<br/>generate hash snippets"]
end
MC --> MD
FS --> MC
MD --> PK
PK --> PA
PK --> PI
DR --> MD
DR --> DM
```

**Diagram sources**
- [ModelCatalog.kt:5-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L16)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [DownloadModels.kt:7-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L20)
- [Platform.kt:26-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L26-L34)
- [Platform.android.kt:88-97](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L88-L97)
- [Platform.ios.kt:104-131](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L104-L131)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

**Section sources**
- [ModelCatalog.kt:5-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L16)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [DownloadModels.kt:7-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L20)
- [Platform.kt:26-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L26-L34)
- [Platform.android.kt:88-97](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L88-L97)
- [Platform.ios.kt:104-131](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L104-L131)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

## Core Components
- ModelFile: Declares fileName, sizeBytes, and expectedSha256. An empty expectedSha256 means “hash check skipped” (used where repos publish no checksums).
- ModelCatalog: Central registry of models with their stock/fork/MTP files and their expected hashes.
- ModelDownloader: Streams downloads, computes SHA256 incrementally, verifies against catalog, promotes .part to final, and persists state.
- DownloadRepository: Orchestrates jobs, maps events to UI states, and handles preflight checks.
- Platform.Sha256: Streaming SHA256 abstraction implemented per platform.
- fetch-sha256sums.sh: Tool to generate Kotlin snippets for expectedSha256 values from HF repositories.

Key behaviors:
- Hash computation occurs while streaming bytes into the output file.
- After download completes, the computed digest is compared case-insensitively to expectedSha256.
- On mismatch, the partial file is deleted and a retryable failure is emitted; subsequent retries restart from scratch.
- On success, the partial file is atomically promoted to the final path and state is persisted.

**Section sources**
- [ModelCatalog.kt:5-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L16)
- [ModelCatalog.kt:64-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L139)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelDownloader.kt:252-293](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L293)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [Platform.kt:26-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L26-L34)
- [Platform.android.kt:88-97](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L88-L97)
- [Platform.ios.kt:104-131](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L104-L131)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

## Architecture Overview
The verification pipeline integrates catalog metadata, streaming download, and platform hashing:

```mermaid
sequenceDiagram
participant UI as "UI / Repository"
participant DL as "ModelDownloader"
participant NET as "HTTP Client"
participant FS as "Filesystem"
participant HASH as "Platform.Sha256"
participant CAT as "ModelCatalog"
UI->>DL : start(model, file)
DL->>CAT : resolve url + expectedSha256
DL->>NET : HEAD(url) to probe ETag/size
NET-->>DL : status, etag, content-length
DL->>FS : open/create .part
loop stream chunks
DL->>HASH : update(chunk)
DL->>FS : write(chunk)
DL-->>UI : Progress(bytesDone,total,bps,eta)
end
DL->>HASH : digestHex()
DL->>CAT : compare with expectedSha256
alt match
DL->>FS : atomicRename(.part -> final)
DL-->>UI : Completed
else mismatch
DL->>FS : delete(.part)
DL-->>UI : Failed("checksum verification failed", retryable=true)
end
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelCatalog.kt:64-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L139)
- [Platform.kt:26-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L26-L34)

## Detailed Component Analysis

### ModelCatalog and ModelFile: Hash Declaration
- ModelFile carries expectedSha256; an empty string indicates “skip hash check.”
- ModelCatalog defines all models with their stock/fork/MTP files and their expected hashes.
- Tests assert that non-empty hashes are exactly 64 hex characters and that only the 2.5-27B repo omits hashes.

Practical example:
- For the 4B stock file, expectedSha256 is set; tests validate its presence and format.

Security implication:
- A missing hash disables integrity verification for that file; this should be limited to repos that genuinely do not publish checksums.

**Section sources**
- [ModelCatalog.kt:5-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L16)
- [ModelCatalog.kt:64-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L139)
- [ModelCatalogTest.kt:48-71](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L48-L71)

### ModelDownloader: Streamed Hashing and Verification
- During download, each chunk updates a streaming Sha256 instance.
- After EOF, the computed digest is compared to expectedSha256 (case-insensitive).
- If expectedSha256 is empty, verification is skipped.
- On success, .part is atomically renamed to the final file and state is persisted.
- On failure, .part is deleted and a retryable failure is emitted; the next attempt restarts from scratch.

Verification paths:
- Normal streamed path: verifyAndPromoteWithHasher().
- Resume full-file path: verifyAndPromote() re-hashes the whole file from disk.

Error messages:
- “checksum verification failed” on mismatch.
- “checksum mismatch after resume” when a fully-resumed file fails verification.

Automatic re-download:
- Failed events are marked retryable; the UI can trigger a new download which starts over from scratch due to .part deletion.

```mermaid
flowchart TD
Start(["download() entry"]) --> Probe["HEAD(url) to get etag/size"]
Probe --> CheckFinal{"final exists?"}
CheckFinal --> |Yes| EmitComplete["Emit Completed"]
CheckFinal --> |No| Prepare["Prepare .part + hasher"]
Prepare --> Stream["Stream chunks<br/>update hasher + write .part"]
Stream --> Verify{"expectedSha256 present?"}
Verify --> |No| Promote["atomicRename(.part -> final)<br/>persist state"]
Verify --> |Yes| Compare{"digest == expected?"}
Compare --> |Yes| Promote
Compare --> |No| DeletePart["delete(.part)"]
DeletePart --> Fail["Emit Failed(retryable=true)"]
Promote --> Done(["Completed"])
Fail --> End(["Exit"])
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelDownloader.kt:252-293](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L293)

**Section sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelDownloader.kt:252-293](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L293)

### DownloadRepository: Event Mapping and Retry Semantics
- start() performs a preflight size check and launches a coroutine that collects events from downloader.download().
- Events map to ModelState statuses: DOWNLOADING, READY, NOT_DOWNLOADED, PAUSED.
- Failed events reset status to NOT_DOWNLOADED and carry the reason and retryable flag.

Retry behavior:
- Because failures are retryable, the UI can call start() again; the flow restarts and, after .part deletion on failure, begins a fresh download.

**Section sources**
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [DownloadModels.kt:7-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L20)

### Platform.Sha256: Streaming Hash Implementation
- expect class Sha256 exposes update() and digestHex().
- Android uses MessageDigest SHA-256.
- iOS uses CC_SHA256_* via cinterop.

These implementations feed the streaming hasher used by ModelDownloader.

**Section sources**
- [Platform.kt:26-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L26-L34)
- [Platform.android.kt:88-97](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L88-L97)
- [Platform.ios.kt:104-131](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L104-L131)

### Tooling: Generating Expected Hashes
- fetch-sha256sums.sh pulls SHA256SUMS from HF repos and prints Kotlin snippet lines for expectedSha256.
- Human review is required before pasting into ModelCatalog; hashes are not auto-committed.

**Section sources**
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

## Dependency Analysis
- ModelCatalog supplies ModelFile definitions (including expectedSha256).
- ModelDownloader depends on ModelCatalog for URLs and hashes, and on Platform.Sha256 for hashing.
- DownloadRepository orchestrates ModelDownloader and surfaces events to UI.
- Platform.Sha256 abstracts OS-specific hashing.

```mermaid
classDiagram
class ModelCatalog {
+ALL : List<BonsaiModel>
+byId(id) BonsaiModel
+default() BonsaiModel
}
class ModelFile {
+fileName : String
+sizeBytes : Long
+expectedSha256 : String
}
class ModelDownloader {
+download(model,file) Flow<DownloadEvent>
-verifyAndPromoteWithHasher(...)
-verifyAndPromote(...)
}
class DownloadRepository {
+start(model,onPreflightBlocked) Boolean
}
class Sha256 {
+update(bytes,offset,length) void
+digestHex() String
}
ModelCatalog --> ModelFile : "declares"
DownloadRepository --> ModelDownloader : "orchestrates"
ModelDownloader --> ModelCatalog : "reads expectedSha256"
ModelDownloader --> Sha256 : "uses"
```

**Diagram sources**
- [ModelCatalog.kt:5-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L16)
- [ModelCatalog.kt:64-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L139)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [Platform.kt:26-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L26-L34)

**Section sources**
- [ModelCatalog.kt:5-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L16)
- [ModelCatalog.kt:64-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L64-L139)
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [Platform.kt:26-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L26-L34)

## Performance Considerations
- Streaming hashing avoids reading the entire file twice; the same I/O stream feeds both the filesystem and the hasher.
- When a resume arrives as a complete file, verification re-hashes from disk once.
- Atomic promotion minimizes risk of partially written final files.
- Backoff and retries reduce transient network failures without compromising integrity.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Checksum mismatch after resume:
  - Cause: server returned a different ETag or truncated data.
  - Behavior: verification fails; .part is deleted; a retryable failure is emitted.
  - Resolution: retry the download; it will restart from scratch.
- Checksum verification failed:
  - Cause: computed digest does not match expectedSha256.
  - Behavior: .part is deleted; a retryable failure is emitted.
  - Resolution: retry the download; if persistent, verify catalog hash correctness.
- File not found on repository:
  - Cause: URL resolution points to a missing file.
  - Behavior: non-retryable failure; instructs to check catalog.
  - Resolution: correct the catalog entry or repo configuration.
- Unknown size skips preflight:
  - If sizeBytes is 0, preflight is skipped; verification still applies when expectedSha256 is present.

Error messages surfaced to UI:
- “network probe failed: ...”
- “file not found on <repo> — check catalog”
- “checksum mismatch after resume”
- “cannot read partial file”
- “unexpected HTTP <status>”
- “checksum verification failed”

**Section sources**
- [ModelDownloader.kt:94-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L94-L127)
- [ModelDownloader.kt:131-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L131-L250)
- [DownloadModels.kt:7-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L20)

## Conclusion
SHA256 verification ensures that downloaded model files are byte-exact matches to the published artifacts. The catalog declares expected hashes; the downloader computes them incrementally and refuses to promote partial files unless they match. Mismatches trigger safe cleanup and retryable failures, preventing corrupted or tampered models from being loaded. The tooling supports maintaining accurate hashes, and the two-stage fork upgrade gate ensures that enabling fork builds happens only after smoke tests pass on both platforms.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Security Implications
- Integrity protection: Only files whose SHA256 matches the catalog are accepted, blocking tampered or corrupted blobs.
- Supply chain assurance: Hashes originate from HF repositories and are reviewed before entering the catalog.
- Risk of disabled checks: Empty expectedSha256 skips verification; limit such cases to repos that truly lack checksums.

[No sources needed since this section provides general guidance]

### Relationship to Two-Stage Fork Upgrade Gate
- Stage 1: Stock-path smoke test must pass.
- Stage 2: Build with the PrismML fork and run the same smoke test on both Android and iOS before flipping the catalog to PQ2_0 files.
- This gate ensures that enabling fork quants (which also have their own expectedSha256 entries) is validated end-to-end before deployment.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)