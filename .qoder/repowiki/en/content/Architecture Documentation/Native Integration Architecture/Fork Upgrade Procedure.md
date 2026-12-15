# Fork Upgrade Procedure

<cite>
**Referenced Files in This Document**
- [PIN.md](file://native/PIN.md)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [CMakeLists.txt](file://native/CMakeLists.txt)
- [build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [ModelCatalogTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt)
- [fetch-sha256sums.sh](file://native/tools/fetch-sha256sums.sh)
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
This document describes the two-stage fork upgrade procedure that allows switching between the stock llama.cpp build and the PrismML fork without changing Kotlin code. The upgrade is gated by a strict sequence: first verify the current stock build, then build and smoke-test the fork on both Android and iOS, and only then flip the model catalog to PQ2_0 files.

The key enabler is public API compatibility: both the stock and fork implementations expose the same C interface declared in `bonsai_bridge.h`. Therefore, enabling the fork is a submodule pointer swap plus rebuild — no Kotlin changes are required.

## Project Structure
The upgrade touches three layers:
- Native dependency pin and build configuration
- Stable C ABI boundary (`bonsai_bridge.h`)
- Model catalog that selects which GGUF file to download and load

```mermaid
graph TB
subgraph "Kotlin Layer"
MC["ModelCatalog.kt<br/>quantFor selection"]
MCT["ModelCatalogTest.kt"]
end
subgraph "Native Layer"
PIN["PIN.md<br/>submodule pins"]
CMAKE["CMakeLists.txt<br/>llama.cpp + bridge"]
BRIDGE["bonsai_bridge.h<br/>stable C ABI"]
IOS["build-llama-xcframework.sh<br/>iOS build"]
TOOLS["fetch-sha256sums.sh<br/>hash source"]
end
MC --> BRIDGE
MCT --> MC
CMAKE --> BRIDGE
IOS --> CMAKE
PIN --> CMAKE
TOOLS --> MC
```

**Diagram sources**
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

## Core Components
- **Stock vs fork pin**: `native/PIN.md` documents the pinned commit for stock llama.cpp and the fork branch/ref, plus the upgrade gate rules.
- **Stable C ABI**: `native/bridge/bonsai_bridge.h` defines the narrow C surface used by both Android JNI and iOS cinterop. It explicitly notes that the PrismML fork exposes the same public C API, making the upgrade a rebuild-only change.
- **Build wiring**: `native/CMakeLists.txt` includes the llama.cpp submodule and links `bonsai-bridge` against it; comments describe the fork upgrade path as a submodule pointer swap.
- **iOS build script**: `native/ios/build-llama-xcframework.sh` builds the static library bundle and xcframework using the same variables as the Android build.
- **Model catalog**: `shared/.../ModelCatalog.kt` holds `stockFile`, `forkFile`, and `forkMtpFile` per model, with comments indicating when each is used. Tests assert sizes, hashes, and visibility rules.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)

## Architecture Overview
The upgrade hinges on a stable contract at the native boundary. Both stock and fork implement the same C functions declared in `bonsai_bridge.h`. The Kotlin layer never calls into llama.cpp directly; it uses the bridge. Consequently, swapping the llama.cpp submodule from stock to the fork requires no Kotlin changes.

```mermaid
sequenceDiagram
participant App as "Android/iOS App"
participant Bridge as "bonsai_bridge.h"
participant Llama as "llama.cpp (stock or fork)"
participant Catalog as "ModelCatalog.kt"
App->>Bridge : "bonsai_load(model_path, ...)"
Bridge->>Llama : "GGUF load via public C API"
Llama-->>Bridge : "session handle or error"
App->>Bridge : "bonsai_generate(prompt, params, cb)"
Bridge->>Llama : "decode tokens"
Llama-->>Bridge : "UTF-8 batches"
Bridge-->>App : "on_batch callbacks"
Note over Catalog,Bridge : "Catalog selects .gguf file; bridge remains unchanged"
```

**Diagram sources**
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)

## Detailed Component Analysis

### Stage 1 — Stock-path smoke test verification
Goal: confirm the current build works correctly with the pinned stock commit before any fork work begins.

- Verify the pinned commit for stock llama.cpp is present and valid.
- Build the Android shared library and the iOS xcframework.
- Run the same smoke test on both platforms:
  - Download the stock Q2_0 file for the default model.
  - Load the model through `bonsai_load`.
  - Generate a short prompt and verify batched UTF-8 output arrives via `bonsai_batch_cb`.
  - Confirm `bonsai_last_error` is empty after success.
- Ensure all existing tests pass, especially `ModelCatalogTest`.

Validation criteria:
- Build succeeds for Android and iOS.
- Smoke test passes on both platforms.
- No regressions in `ModelCatalogTest` assertions (sizes, hashes, visibility).

Rollback:
- If smoke test fails, revert any accidental local changes and re-run with the original pinned commit. Do not proceed to Stage 2 until green.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)

### Stage 2 — Build and test the PrismML fork, then flip the catalog
Goal: validate the fork build on both platforms and only then switch the catalog to PQ2_0 files.

Steps:
1. Update the fork pin in `native/PIN.md` to the target commit on the `prism` branch (prism-v7 line).
2. Rebuild the native libraries:
   - Android: run the Gradle task that invokes `native/CMakeLists.txt`.
   - iOS: run `native/ios/build-llama-xcframework.sh`.
3. Run the same smoke test on both platforms using the fork build:
   - Load the same stock Q2_0 file first to prove ABI compatibility.
   - Then load the fork-only PQ2_0 file and verify generation.
4. Only if both platforms pass, flip `ModelCatalog.quantFor` (or equivalent selection logic) to use `forkFile` (PQ2_0) instead of `stockFile` (Q2_0).
5. Re-run `ModelCatalogTest` and platform smoke tests.

Why this works:
- `bonsai_bridge.h` declares a stable C ABI that both stock and fork implement.
- `CMakeLists.txt` comments state the fork upgrade path is a submodule pointer swap plus rebuild only.

Quantization type selection logic:
- `stockFile` contains Ternary-Bonsai-2-*-Q2_0.gguf files, which are mainline-compatible with stock llama.cpp.
- `forkFile` contains Ternary-Bonsai-2-*-PQ2_0.gguf files requiring the PrismML fork.
- `forkMtpFile` contains PQ2_0 + built-in MTP head files for speculative decoding, also fork-only.
- The catalog carries size and SHA256 values for each file; tests enforce coherence.

```mermaid
flowchart TD
Start(["Start"]) --> PinFork["Update PIN.md fork commit"]
PinFork --> BuildAndroid["Rebuild Android (CMake)"]
BuildAndroid --> BuildIOS["Rebuild iOS (xcframework.sh)"]
BuildIOS --> SmokeStock["Smoke test stock Q2_0 on both platforms"]
SmokeStock --> SmokeStockOK{"Both platforms OK?"}
SmokeStockOK -- "No" --> Rollback["Revert changes, fix build"]
Rollback --> BuildAndroid
SmokeStockOK -- "Yes" --> SmokePQ2["Smoke test PQ2_0 on both platforms"]
SmokePQ2 --> SmokePQ2OK{"Both platforms OK?"}
SmokePQ2OK -- "No" --> Rollback
SmokePQ2OK -- "Yes" --> FlipCatalog["Flip catalog to PQ2_0 files"]
FlipCatalog --> Retest["Run ModelCatalogTest + smoke tests"]
Retest --> Done(["Done"])
```

**Diagram sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)

## Dependency Analysis
The fork upgrade affects a small set of tightly coupled components:

```mermaid
graph LR
PIN["PIN.md"] --> CMAKE["CMakeLists.txt"]
CMAKE --> BRIDGE["bonsai_bridge.h"]
IOS["build-llama-xcframework.sh"] --> CMAKE
MC["ModelCatalog.kt"] --> BRIDGE
MCT["ModelCatalogTest.kt"] --> MC
TOOLS["fetch-sha256sums.sh"] --> MC
```

Key relationships:
- `PIN.md` pins the llama.cpp commit and fork branch; `CMakeLists.txt` consumes the submodule directory.
- `bonsai_bridge.h` is the stability boundary consumed by both Android and iOS builds.
- `ModelCatalog.kt` selects `.gguf` files; tests ensure catalog integrity.
- `fetch-sha256sums.sh` provides hash data used to populate `expectedSha256` fields.

**Diagram sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [ModelCatalog.kt:40-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L40-L139)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

## Performance Considerations
- PQ2_0 and PTQ1_0 packings require the PrismML fork; they are not supported by stock llama.cpp.
- The fork enables additional capabilities such as MTP speculative decoding via `forkMtpFile`.
- Keep builds minimal: the CMake configuration disables unnecessary targets to reduce compile time and binary size.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues during the transition:

- Submodule missing or wrong commit:
  - Symptom: CMake fails because `llama.cpp` is absent or does not match the pin.
  - Action: Initialize/update the submodule and verify the pinned commit in `PIN.md`.

- iOS build failures:
  - Symptom: Xcode toolchain or deployment target errors.
  - Action: Ensure Xcode and cmake are available; adjust deployment target via environment variables used by `build-llama-xcframework.sh`.

- Hash mismatches after catalog changes:
  - Symptom: Download validation fails for new PQ2_0 files.
  - Action: Regenerate hashes with `native/tools/fetch-sha256sums.sh`, review them, and update `ModelCatalog.kt`.

- Smoke test regression:
  - Symptom: Generation fails or returns errors on either platform.
  - Action: Re-run the stock Q2_0 smoke test first to isolate whether the issue is with the fork build or the model file. Use `bonsai_last_error` to inspect messages.

- Test failures:
  - Symptom: `ModelCatalogTest` fails on sizes or hashes.
  - Action: Verify sizes and hex-length hashes; ensure only the 2.5-27B entry omits a hash where applicable.

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)

## Conclusion
The two-stage fork upgrade procedure ensures a safe transition from stock llama.cpp to the PrismML fork:
- Stage 1 validates the current stock build with the pinned commit.
- Stage 2 builds and smoke-tests the fork on both Android and iOS before flipping the catalog to PQ2_0 files.
Public API compatibility via `bonsai_bridge.h` makes this possible without Kotlin changes. Follow the validation criteria and rollback steps to maintain a reliable release process.

[No sources needed since this section summarizes without analyzing specific files]