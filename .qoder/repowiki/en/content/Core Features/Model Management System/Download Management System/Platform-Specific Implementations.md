# Platform-Specific Implementations

<cite>
**Referenced Files in This Document**
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [DownloadRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt)
- [DownloadModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt)
- [HttpClientFactory.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt)
- [HttpClientFactory.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt)
- [HttpClientFactory.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt)
- [Platform.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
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
This document explains the platform-specific download implementations for Android and iOS, focusing on how both platforms implement a common expect/actual contract to provide resumable, verifiable model downloads with proper lifecycle management, battery considerations, memory pressure handling, storage strategies, and network connectivity awareness. The shared implementation performs byte-level streaming, SHA-256 verification, and resume semantics; platform differences are isolated behind small, well-defined interfaces.

## Project Structure
The download subsystem is organized into:
- Common layer (expect declarations and shared logic):
  - Download orchestration and data models
  - Expect declarations for platform primitives (storage, hashing, memory pressure, time, battery, network metering)
  - Ktor client factory expect declaration
- Android actuals:
  - OkHttp-backed HTTP client
  - Storage root under app-private external files
  - Memory pressure via ComponentCallbacks2
  - Network metering via ConnectivityManager
- iOS actuals:
  - Darwin (NSURLSession) HTTP client configured for incremental streaming
  - Application Support storage with iCloud backup exclusion
  - Memory pressure via NSNotificationCenter
  - Network metering via NWPathMonitor

```mermaid
graph TB
subgraph "Common"
DM["ModelDownloader"]
DR["DownloadRepository"]
HM["HttpClientFactory (expect)"]
PM["Platform (expect)"]
end
subgraph "Android"
HMA["HttpClientFactory.actual (OkHttp)"]
PMA["Platform.actual"]
end
subgraph "iOS"
HMI["HttpClientFactory.actual (Darwin)"]
PMI["Platform.actual"]
end
DM --> HM
DR --> DM
HM --> HMA
HM --> HMI
PM --> PMA
PM --> PMI
```

**Diagram sources**
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [Platform.ios.kt:1-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L165)

**Section sources**
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [Platform.ios.kt:1-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L165)

## Core Components
- ModelDownloader: Resumable, single-stream downloader that writes to a `.part` file, streams SHA-256, honors ETag-based resume, retries with exponential backoff + jitter, and atomically promotes `.part` to final file after verification. It emits typed events for progress, verification, completion, and failure.
- DownloadRepository: Orchestrates per-model jobs, reconciles disk state at startup, enforces preflight checks (RAM and free space), exposes a stable StateFlow of model states, and supports pause/resume/cancel semantics.
- HttpClientFactory (expect/actual): Abstracts platform HTTP engines (OkHttp on Android, Darwin on iOS) so the downloader remains engine-agnostic.
- Platform (expect/actual): Provides storage roots, storage info, device RAM, network metering, SHA-256 streaming, memory pressure callbacks, time, and battery info.

Key behaviors:
- Resume semantics: Range requests with If-Range based on live ETag; stale partials are discarded.
- Verification: Streaming SHA-256 against catalog hash when available; full re-hash if resumed from complete partial.
- Persistence: download.state.json tracks URL, ETag, bytes done, total, and optional SHA-256.
- Backoff: Exponential backoff capped at 30 seconds with jitter for retryable failures.
- Cooperative pause: Cancelling the collecting coroutine preserves .part for later resume.

**Section sources**
- [ModelDownloader.kt:25-347](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L347)
- [DownloadRepository.kt:15-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L15-L139)
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)

## Architecture Overview
The system uses a layered design:
- UI interacts with DownloadRepository.
- Repository launches coroutines that collect ModelDownloader flows.
- ModelDownloader uses platformHttpClient (expect/actual) for streaming I/O.
- Platform primitives abstract OS specifics (storage, hashing, memory pressure, network).

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant Repo as "DownloadRepository"
participant DL as "ModelDownloader"
participant Net as "platformHttpClient"
participant Plat as "Platform"
UI->>Repo : start(model)
Repo->>Repo : reconcile()
Repo->>DL : download(model, file)
DL->>Net : HEAD(url)
Net-->>DL : headers (ETag, Content-Length)
DL->>Plat : storageInfo(), currentTimeMillis()
loop Streamed fetch
DL->>Net : GET(url) with Range/If-Range
Net-->>DL : PartialContent/OK
DL->>DL : write .part, update hasher, emit Progress
DL->>Plat : currentTimeMillis()
end
DL->>DL : verifyAndPromote()
DL-->>Repo : Completed/Failed
Repo-->>UI : StateFlow updates
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [DownloadRepository.kt:49-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L90)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)

## Detailed Component Analysis

### Android Implementation Notes
- HTTP engine: OkHttp provides streaming response bodies suitable for byte-level progress and resumable `.part` append semantics.
- Storage location: App-private external directory (`getExternalFilesDir(null)`), falling back to internal `filesDir`. Models stored under a `models` subdirectory.
- Memory pressure: Registered via `ComponentCallbacks2.onTrimMemory` and `onLowMemory`; handlers invoked through `AndroidBootstrap`.
- Network metering: Uses `ConnectivityManager` and `NetworkCapabilities` to determine unmetered connectivity.
- Battery info: Read from `BatteryManager`.

Note: The shared downloader intentionally avoids using Android’s DownloadManager to retain byte-level control over progress and SHA-256 verification.

**Section sources**
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [ModelDownloader.kt:25-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L366)

### iOS Implementation Notes
- HTTP engine: Darwin (NSURLSession) configured for incremental streaming; redirects enabled; cellular access allowed; timeout set.
- Storage location: Application Support/models with iCloud backup exclusion flag set.
- Memory pressure: Observes `UIApplication.didReceiveMemoryWarningNotification` and invokes registered handlers.
- Network metering: Uses `NWPathMonitor` to detect Wi-Fi/Ethernet availability; unknown state treated as metered to avoid silent data usage.
- Battery info: Read from `UIDevice`.

Background session configuration:
- The current implementation streams downloads within the app process using Darwin engine settings rather than a dedicated background URLSessionConfiguration. Long-running downloads rely on cooperative cancellation and persisted `.part` + state JSON to resume after app restart or suspension.

**Section sources**
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)
- [Platform.ios.kt:1-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L165)
- [ModelDownloader.kt:25-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L25-L366)

### Common Interface Contract (Expect/Actual)
The following platform primitives are declared in common and implemented per platform:
- Storage: `modelRootDir()`, `storageInfo()`
- Device facts: `deviceRamGb()`, `isNetworkUnmetered()`, `batteryInfo()`
- Hashing: `Sha256` class with streaming `update` and `digestHex`
- Lifecycle: `onMemoryPressure(handler)`
- Time: `currentTimeMillis()`
- Networking: `platformHttpClient(configure)`

```mermaid
classDiagram
class Platform {
<<expect>>
+modelRootDir() String
+storageInfo() StorageInfo
+deviceRamGb() Int
+isNetworkUnmetered() Boolean
+onMemoryPressure(handler) void
+currentTimeMillis() Long
+batteryInfo() BatteryInfo
}
class Sha256 {
<<expect>>
+update(bytes, offset, length) void
+digestHex() String
}
class HttpClientFactory {
<<expect>>
+platformHttpClient(configure) HttpClient
}
class PlatformAndroid {
<<actual>>
+modelRootDir() String
+storageInfo() StorageInfo
+deviceRamGb() Int
+isNetworkUnmetered() Boolean
+onMemoryPressure(handler) void
+currentTimeMillis() Long
+batteryInfo() BatteryInfo
}
class PlatformIOS {
<<actual>>
+modelRootDir() String
+storageInfo() StorageInfo
+deviceRamGb() Int
+isNetworkUnmetered() Boolean
+onMemoryPressure(handler) void
+currentTimeMillis() Long
+batteryInfo() BatteryInfo
}
class HttpClientFactoryAndroid {
<<actual>>
+platformHttpClient(configure) HttpClient
}
class HttpClientFactoryIOS {
<<actual>>
+platformHttpClient(configure) HttpClient
}
Platform <|.. PlatformAndroid : "actual"
Platform <|.. PlatformIOS : "actual"
HttpClientFactory <|.. HttpClientFactoryAndroid : "actual"
HttpClientFactory <|.. HttpClientFactoryIOS : "actual"
```

**Diagram sources**
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [Platform.ios.kt:1-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L165)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [HttpClientFactory.android.kt:1-15](file://shared/src/androidMain/kotlin/com/bonsai/chat/net/HttpClientFactory.android.kt#L1-L15)
- [HttpClientFactory.ios.kt:1-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/net/HttpClientFactory.ios.kt#L1-L24)

### Download Flow Algorithm
```mermaid
flowchart TD
Start(["Start download"]) --> Probe["HEAD(url) to get ETag and size"]
Probe --> Exists{"Final file exists?"}
Exists --> |Yes| Complete(["Emit Completed"])
Exists --> |No| ValidateResume["Check .part and saved state<br/>Validate ETag match"]
ValidateResume --> ResumeValid{"Resume valid?"}
ResumeValid --> |Yes| StreamFrom["GET with Range/If-Range"]
ResumeValid --> |No| Reset["Delete .part, reset bytesDone=0"]
Reset --> StreamFrom
StreamFrom --> WritePart["Append to .part, update hasher, emit Progress"]
WritePart --> EOF{"EOF reached?"}
EOF --> |No| WritePart
EOF --> |Yes| Verify["Verify SHA-256 (streaming or re-hash)"]
Verify --> Promote["Atomic rename .part -> final<br/>Write state.json"]
Promote --> Complete
```

**Diagram sources**
- [ModelDownloader.kt:82-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L82-L250)
- [ModelDownloader.kt:252-293](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L252-L293)

### Data Models
```mermaid
erDiagram
DOWNLOAD_STATE {
string url
string etag
long doneBytes
long totalBytes
string sha256
long completedAtMs
}
MODEL_STATUS {
enum NOT_DOWNLOADED
enum DOWNLOADING
enum PAUSED
enum READY
enum CORRUPT
enum TOO_LARGE_FOR_DEVICE
}
DOWNLOAD_EVENT {
enum Started
enum Progress
enum Verifying
enum Completed
enum Failed
}
MODEL_STATE {
BonsaiModel model
ModelStatus status
DownloadEvent event
}
```

**Diagram sources**
- [DownloadModels.kt:7-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadModels.kt#L7-L59)

## Dependency Analysis
- ModelDownloader depends on:
  - platformHttpClient (expect) for networking
  - Platform primitives for storage, hashing, time, and memory pressure
  - Okio FileSystem for atomic promotion and safe deletion
- DownloadRepository depends on:
  - ModelDownloader for execution
  - Platform.storageInfo for preflight checks
  - ModelCatalog for metadata and IDs
- Platform actuals depend on:
  - Android: ActivityManager, ConnectivityManager, BatteryManager, MessageDigest
  - iOS: NSFileManager, NWPathMonitor, CoreCrypto, UIDevice

```mermaid
graph LR
DR["DownloadRepository"] --> DM["ModelDownloader"]
DM --> HF["HttpClientFactory (expect)"]
DM --> PL["Platform (expect)"]
HF --> HFA["HttpClientFactory.actual (Android/iOS)"]
PL --> PLA["Platform.actual (Android/iOS)"]
```

**Diagram sources**
- [DownloadRepository.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L1-L140)
- [ModelDownloader.kt:1-366](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L1-L366)
- [HttpClientFactory.kt:1-12](file://shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt#L1-L12)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)

## Performance Considerations
- Streaming I/O: Both platforms stream responses to avoid buffering entire models in memory.
- Progress sampling: Emits progress every ~250 ms and computes rate windows for ETA.
- Retry strategy: Exponential backoff up to 30 seconds with jitter for transient failures.
- Atomic promotion: Minimizes risk of corrupt final files by renaming only after successful verification.
- Preflight checks: Free-space check includes headroom (~1.6x) to accommodate KV/compute buffers.
- Network awareness: Unmetered detection prevents accidental cellular usage on both platforms.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Checksum mismatch after resume:
  - Cause: Server ignored Range or content changed; ETag validation failed.
  - Action: Restart download; ensure ETag matches before resuming.
- Unexpected HTTP status:
  - Behavior: Treated as retryable for server errors (>=500); otherwise logs reason.
  - Action: Inspect network conditions and retry.
- Cancellation/pause:
  - Behavior: Cooperative pause preserves `.part` and state; resume picks up where left off.
  - Action: Use repository pause/resume APIs; do not delete `.part` unless discarding.
- Storage preflight blocked:
  - Cause: Insufficient free space relative to model size plus headroom.
  - Action: Free space or choose smaller quantization.
- Memory pressure:
  - Android: Handlers triggered via `onTrimMemory`/`onLowMemory`.
  - iOS: Handlers triggered via `didReceiveMemoryWarning` notification.
  - Action: Ensure callers register handlers to unload heavy resources.

**Section sources**
- [ModelDownloader.kt:149-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L149-L250)
- [DownloadRepository.kt:49-112](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/DownloadRepository.kt#L49-L112)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

## Conclusion
The download subsystem achieves cross-platform consistency by centralizing complex download logic in shared code while isolating platform differences behind minimal expect/actual contracts. Android leverages OkHttp streaming and app-private storage; iOS uses Darwin (NSURLSession) streaming and Application Support storage with iCloud exclusion. Both platforms provide robust resume, verification, memory pressure handling, and network metering awareness. The result is a resilient, efficient, and user-friendly model download experience across devices.

[No sources needed since this section summarizes without analyzing specific files]