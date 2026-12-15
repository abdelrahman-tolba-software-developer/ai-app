# Fork Upgrade Gate Process

<cite>
**Referenced Files in This Document**
- [native/PIN.md](file://native/PIN.md)
- [native/CMakeLists.txt](file://native/CMakeLists.txt)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [native/bridge/bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [native/jni/llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [native/ios/build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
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
This document explains the two-stage fork upgrade gate that transitions the app from stock llama.cpp to the PrismML fork builds. The gate exists because stock llama.cpp supports Q2_0 but does not support PQ2_0 or PTQ1_0 quantizations required for advanced features such as speculative decoding with MTP. The fork is enabled only after:
- A stock-path smoke test passes, and
- The fork build plus the same smoke test pass on both Android and iOS.

The switch itself is controlled by `ModelCatalog.quantFor`, which selects between stock Q2_0 files and fork-only PQ2_0 files. Because stock and fork share the same public llama.cpp C API exposed through `bonsai_bridge.h`, enabling the fork is a submodule pointer swap plus rebuild — no Kotlin changes are required.

## Project Structure
The native layer is built once per platform using a single source of truth:
- `native/CMakeLists.txt` drives Android builds and documents the fork upgrade path.
- `native/ios/build-llama-xcframework.sh` builds the iOS xcframework using the same variables.
- `native/bridge/bonsai_bridge.{h,cpp}` defines and implements the narrow C ABI over llama.cpp.
- `native/jni/llama_jni.cpp` wraps the C ABI for Android.
- `shared/src/commonMain/kotlin/.../models/ModelCatalog.kt` holds model metadata and the quantization selection logic.
- `native/PIN.md` pins upstream commits and documents the upgrade gate.

```mermaid
graph TB
subgraph "Kotlin Layer"
MC["ModelCatalog.kt"]
end
subgraph "Native Bridge"
H["bonsai_bridge.h"]
CPP["bonsai_bridge.cpp"]
JNI["llama_jni.cpp"]
end
subgraph "Upstream"
STOCK["stock llama.cpp (master)"]
FORK["PrismML fork (prism branch)"]
end
subgraph "Build"
CMAKE["native/CMakeLists.txt"]
IOS["native/ios/build-llama-xcframework.sh"]
PIN["native/PIN.md"]
end
MC --> H
JNI --> H
CPP --> H
CMAKE --> STOCK
CMAKE --> FORK
IOS --> STOCK
IOS --> FORK
PIN --> CMAKE
PIN --> IOS
```

**Diagram sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

## Core Components
- Stock vs fork dependency pinning: `native/PIN.md` records the pinned commit for stock llama.cpp and the fork’s target branch/ref. It also states the upgrade gate rule: stock smoke test must be green before attempting the fork build and cross-platform smoke tests.
- Build system: `native/CMakeLists.txt` sets up the bridge library and links against the vendored llama.cpp. It explicitly documents that switching to the fork is a submodule pointer swap plus rebuild.
- Stability boundary: `native/bridge/bonsai_bridge.h` defines the stable C ABI used by both Android JNI and iOS cinterop. Its header comment emphasizes that the fork exposes the same public C API, so enabling it requires no Kotlin changes.
- Quantization selection: `ModelCatalog.kt` contains model entries with `stockFile` and optional `forkFile`/`forkMtpFile`. The catalog is the place where the actual file choice is made; flipping to PQ2_0 files happens here after successful validation.

**Section sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

## Architecture Overview
The upgrade gate enforces a strict sequence: validate stock behavior, then validate the fork on both platforms, then flip the catalog. The stability contract at `bonsai_bridge.h` ensures the Kotlin layer remains unchanged across the swap.

```mermaid
sequenceDiagram
participant Dev as "Developer"
participant Stock as "Stock Build"
participant Smoke as "Smoke Test"
participant Fork as "Fork Build"
participant Cat as "ModelCatalog.kt"
Dev->>Stock : Pin stock llama.cpp (PIN.md)
Stock-->>Dev : Build succeeds
Dev->>Smoke : Run stock-path smoke test
Smoke-->>Dev : Green
Dev->>Fork : Swap submodule to fork (PIN.md), rebuild
Fork-->>Dev : Build succeeds
Dev->>Smoke : Run same smoke test on Android + iOS
Smoke-->>Dev : Green
Dev->>Cat : Flip to PQ2_0 files
Cat-->>Dev : App uses fork quantizations
```

**Diagram sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

## Detailed Component Analysis

### Why the Gate Exists: Stock vs Fork Quantization Support
- Stock llama.cpp supports Q2_0, which the MVP loads today.
- Advanced features require PQ2_0 and PTQ1_0 packings, available only in the PrismML fork (`prism` branch).
- The fork maintains the same public C API surface, so enabling it is a submodule swap plus rebuild.

```mermaid
flowchart TD
Start(["Start"]) --> CheckQuant{"Required quantization?"}
CheckQuant --> |Q2_0| UseStock["Use stock llama.cpp"]
CheckQuant --> |PQ2_0 / PTQ1_0| UseFork["Use PrismML fork"]
UseStock --> GateCheck["Run stock smoke test"]
GateCheck --> |Pass| ContinueStock["Continue with stock"]
GateCheck --> |Fail| Rollback["Roll back and fix stock build"]
UseFork --> ForkGate["Run fork smoke test on Android + iOS"]
ForkGate --> |Pass| EnableFork["Enable fork in ModelCatalog"]
ForkGate --> |Fail| RollbackFork["Roll back fork change"]
```

[No sources needed since this diagram shows conceptual workflow, not actual code structure]

### Two-Stage Upgrade Gate Procedure
Stage 1: Validate stock
- Ensure `native/PIN.md` points to the stock commit.
- Build via `native/CMakeLists.txt` (Android) and `native/ios/build-llama-xcframework.sh` (iOS).
- Run the stock-path smoke test. It must pass before any fork work begins.

Stage 2: Validate fork
- Update `native/PIN.md` to point to the fork’s pinned commit on the `prism` branch.
- Rebuild both platforms using the same scripts.
- Run the same smoke test on Android and iOS. Both must pass.
- Only then flip `ModelCatalog.kt` to use PQ2_0 files.

```mermaid
flowchart TD
S1["Pin stock commit (PIN.md)"] --> B1["Build Android + iOS"]
B1 --> T1["Run stock smoke test"]
T1 --> |Fail| R1["Fix stock build; do not proceed"]
T1 --> |Pass| S2["Pin fork commit (PIN.md)"]
S2 --> B2["Rebuild Android + iOS"]
B2 --> T2["Run same smoke test on Android + iOS"]
T2 --> |Fail| R2["Roll back fork pin; keep stock"]
T2 --> |Pass| F["Flip ModelCatalog to PQ2_0 files"]
```

**Diagram sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

**Section sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

### ModelCatalog.quantFor Switching Mechanism
- Each `BonsaiModel` entry includes:
  - `stockFile`: mainline-compatible Q2_0 file used by the stock build.
  - `forkFile`: fork-only PQ2_0 file.
  - `forkMtpFile`: fork-only PQ2_0 file with MTP head for speculative decoding.
- The catalog is the single decision point for selecting which quantization format is downloaded and loaded. Flipping to PQ2_0 files is the final step after passing the fork gate.

```mermaid
classDiagram
class BonsaiModel {
+id
+displayName
+hfRepo
+stockFile
+forkFile
+forkMtpFile
+mtpAvailable
+minRamGb
+experimental
}
class ModelFile {
+fileName
+sizeBytes
+expectedSha256
}
class ModelCatalog {
+ALL
+byId(id)
+default()
+recommendedFor(deviceRamGb)
+visibleFor(deviceRamGb, showExperimental)
}
BonsaiModel --> ModelFile : "uses"
ModelCatalog --> BonsaiModel : "manages"
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

### Stability Contract: Stable C ABI Boundary
- `bonsai_bridge.h` defines the narrow C ABI used by both Android JNI and iOS cinterop.
- The header comment explicitly states that the PrismML fork keeps the same public C API, so upgrading from stock to fork is a rebuild, not a code change.
- `bonsai_bridge.cpp` implements the bridge functions that load models, apply templates, generate text, cancel generation, and report last errors.
- `llama_jni.cpp` registers JNI methods that forward calls into the bridge, ensuring the Kotlin layer interacts only with the stable C ABI.

```mermaid
sequenceDiagram
participant Kotlin as "Kotlin Layer"
participant JNI as "llama_jni.cpp"
participant Bridge as "bonsai_bridge.cpp"
participant Upstream as "llama.cpp (stock or fork)"
Kotlin->>JNI : Call native method
JNI->>Bridge : bonsai_* function
Bridge->>Upstream : llama_* API
Upstream-->>Bridge : Result or error
Bridge-->>JNI : Return value
JNI-->>Kotlin : Response
```

**Diagram sources**
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

**Section sources**
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

### Build Reproducibility and PIN.md Commit Pins
- `native/PIN.md` is the authoritative record of upstream dependencies, including repo URLs, branches/refs, pinned commits, and rationale.
- For stock, the pinned commit is recorded; for the fork, the target branch/ref and the requirement to pin a commit before enabling are documented.
- `native/CMakeLists.txt` references the vendored llama.cpp directory and documents that switching to the fork is a submodule pointer swap plus rebuild.
- `native/ios/build-llama-xcframework.sh` mirrors the same build configuration for iOS, ensuring consistent behavior across platforms.

```mermaid
flowchart TD
P["Read PIN.md"] --> V["Verify submodule at llama.cpp"]
V --> |Present| B["Configure CMake (Android/iOS)"]
V --> |Missing| I["git submodule update --init --recursive"]
I --> B
B --> O["Produce native artifacts"]
```

**Diagram sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

**Section sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

## Dependency Analysis
- Kotlin depends on the stable C ABI defined in `bonsai_bridge.h`.
- Android JNI depends on the bridge and forwards calls to it.
- iOS build script compiles the bridge and packs static libraries into an xcframework.
- Both platforms depend on the vendored llama.cpp directory whose commit is pinned in `native/PIN.md`.
- `ModelCatalog.kt` is the only Kotlin-side control point for choosing stock vs fork quantization files.

```mermaid
graph LR
MC["ModelCatalog.kt"] --> ABI["bonsai_bridge.h"]
JNI["llama_jni.cpp"] --> ABI
BRIDGE["bonsai_bridge.cpp"] --> ABI
CMAKE["CMakeLists.txt"] --> VEND["vendored llama.cpp"]
IOS["build-llama-xcframework.sh"] --> VEND
PIN["PIN.md"] --> CMAKE
PIN --> IOS
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

**Section sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

## Performance Considerations
- PQ2_0 and PTQ1_0 quantizations enable advanced features like speculative decoding with MTP, which can improve throughput when supported by the fork.
- The bridge uses context-size ladder fallbacks during context creation to handle memory constraints.
- Generation batches output in small UTF-8 chunks to balance latency and UI responsiveness.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Submodule missing: If the vendored llama.cpp directory is absent, run the submodule initialization command indicated by the build script.
- Build failures after swapping forks:
  - Confirm `native/PIN.md` points to the correct fork commit.
  - Rebuild both Android and iOS targets using the documented scripts.
  - Ensure the same smoke test that validated stock now validates the fork on both platforms.
- Smoke test failures:
  - Do not flip `ModelCatalog.kt` until both platform smoke tests pass.
  - If the fork smoke test fails, roll back the fork pin and keep the stock build.
- Error reporting:
  - The bridge exposes a thread-local last-error accessor; inspect it when native calls fail.

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

## Conclusion
The fork upgrade gate protects release quality by enforcing a two-stage validation process: stock smoke test first, then fork smoke tests on both Android and iOS. The stable C ABI boundary at `bonsai_bridge.h` guarantees that enabling the fork requires no Kotlin changes. `ModelCatalog.kt` centralizes quantization selection, and `native/PIN.md` ensures reproducibility through explicit commit pins. Following the documented procedures and rollback steps keeps upgrades safe and predictable.