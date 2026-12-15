# Fork Integration and Upgrade Path

<cite>
**Referenced Files in This Document**
- [PIN.md](file://native/PIN.md)
- [CMakeLists.txt](file://native/CMakeLists.txt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [ModelDownloader.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt)
- [ModelCatalogTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt)
- [DownloadStateTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt)
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
- [androidApp/build.gradle.kts](file://androidApp/build.gradle.kts)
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
This document explains how the project integrates two llama.cpp backends behind a stable C ABI boundary: stock ggml-org/llama.cpp (mainline) and the PrismML fork (PrismML-Eng/llama.cpp, branch `prism`). The goal is to enable PQ2_0/PTQ1_0 quantization packings and MTP speculative decoding without changing Kotlin code or the native bridge contract. The upgrade path is gated by a two-stage verification process that first validates the stock build, then validates the fork build on both Android and iOS before flipping the model catalog to PQ2_0 files.

Key design points:
- The public C ABI surface is defined in the bridge header; both stock and fork expose the same llama.cpp public C API, so switching is a submodule pointer change plus rebuild.
- Version pinning for both upstreams is centralized in a single file.
- Model selection logic lives in the shared Kotlin layer and can be flipped once the fork passes validation.

## Project Structure
The integration spans three layers:
- Native build and bridge: CMake configuration, JNI wrapper, iOS xcframework script, and the narrow C ABI header/implementation.
- Shared Kotlin model catalog: declares stock and fork model files, sizes, hashes, and selection helpers.
- Platform Gradle wiring: Android externalNativeBuild and iOS cinterop/linker options.

```mermaid
graph TB
subgraph "Shared Kotlin"
MC["ModelCatalog.kt"]
MD["ModelDownloader.kt"]
end
subgraph "Native Bridge"
H["bonsai_bridge.h"]
CPP["bonsai_bridge.cpp"]
JNI["llama_jni.cpp"]
end
subgraph "Upstream Submodule"
STOCK["ggml-org/llama.cpp (stock)"]
FORK["PrismML-Eng/llama.cpp (fork)"]
end
subgraph "Platform Builds"
ANDROID["Android CMake + AGP"]
IOS["iOS xcframework script"]
end
MC --> MD
MD --> H
JNI --> H
CPP --> H
ANDROID --> CPP
IOS --> CPP
ANDROID --> STOCK
IOS --> STOCK
ANDROID -.-> FORK
IOS -.-> FORK
```

**Diagram sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:62-64](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L62-L64)

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)

## Core Components
- Stable C ABI boundary: The bridge header defines the exact interface used by both Android JNI and iOS cinterop. It is intentionally minimal and stable.
- Native implementation: The bridge implementation calls into llama.cpp APIs and manages sessions, tokenization, sampling, and streaming batches.
- Build system: A single CMake entry point builds the bridge and links against the vendored llama.cpp submodule. Android uses externalNativeBuild; iOS uses an xcframework script.
- Model catalog: Declares stock and fork model files with sizes and checksums, and exposes selection helpers.
- Upgrade gate: A documented two-stage gate ensures stock smoke tests pass before enabling the fork and flipping the catalog.

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

## Architecture Overview
The architecture isolates the backend swap behind a stable C ABI. Stock and fork are interchangeable at link time because they share the same public C API. The Kotlin layer never changes when switching backends; only the submodule pointer and rebuild differ.

```mermaid
sequenceDiagram
participant App as "Android/iOS App"
participant Kotlin as "Kotlin Layer"
participant JNI as "JNI / cinterop"
participant Bridge as "bonsai_bridge.*"
participant Llama as "llama.cpp (stock or fork)"
App->>Kotlin : Request model load/generate
Kotlin->>JNI : Call native methods
JNI->>Bridge : bonsai_load(...)
Bridge->>Llama : llama_model_load_from_file(...)
Llama-->>Bridge : Session handle
Bridge-->>JNI : Handle
JNI-->>Kotlin : Handle
Kotlin->>JNI : Generate(prompt, params)
JNI->>Bridge : bonsai_generate(...)
Bridge->>Llama : Tokenize, decode, sample
Llama-->>Bridge : Tokens
Bridge-->>JNI : UTF-8 batches
JNI-->>Kotlin : Batch callback
Kotlin-->>App : Streamed text
```

**Diagram sources**
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

## Detailed Component Analysis

### Stable C ABI Boundary
The bridge header defines a compact C ABI over llama.cpp. It includes generation parameters, batch callbacks, session lifecycle, chat template rendering, cancellation, and last-error reporting. Because the PrismML fork preserves this public C API, enabling the fork requires no Kotlin or bridge changes.

```mermaid
classDiagram
class BonsaiGenParams {
+float temp
+float top_p
+int32_t top_k
+float min_p
+float presence_penalty
+float repeat_penalty
+int32_t repeat_last_n
+int32_t max_tokens
+const char* const* stop_tags
+int32_t stop_tag_count
}
class BridgeAPI {
+bonsai_load(model_path, n_ctx, n_gpu_layers, flash_attn, kv_q8) int64_t
+bonsai_unload(handle) void
+bonsai_apply_template(handle, roles, contents, n, add_gen_prompt) char*
+bonsai_free_string(s) void
+bonsai_generate(handle, prompt, params, on_batch, user) int32_t
+bonsai_cancel(handle) void
+bonsai_last_error() const char*
}
class JNIWrapper {
+nativeLoad(...)
+nativeApplyTemplate(...)
+nativeGenerate(...)
+nativeCancel(...)
+nativeUnload(...)
+nativeLastError()
}
BridgeAPI <.. JNIWrapper : "called by"
BridgeAPI ..> BonsaiGenParams : "uses"
```

**Diagram sources**
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

### Native Build and Backend Selection
A single CMake entry point configures the llama.cpp submodule and builds the static bridge library. Android links it into a shared JNI library; iOS builds per-arch slices and packages them into an xcframework. The script and CMake variables are the only places that need updating when swapping the submodule pointer.

```mermaid
flowchart TD
Start(["Configure Build"]) --> CheckSubmodule{"llama.cpp submodule present?"}
CheckSubmodule --> |No| Error["Fail fast: initialize submodule"]
CheckSubmodule --> |Yes| Configure["Set llama.cpp flags<br/>disable examples/tests/server"]
Configure --> AddBridge["Add bonsai-bridge target"]
AddBridge --> LinkLLama["Link against llama"]
LinkLLama --> Platform{"Platform?"}
Platform --> |Android| JNI["Build libbonsai.so via externalNativeBuild"]
Platform --> |iOS| XCFW["Build per-arch libs and create xcframework"]
JNI --> End(["Artifacts ready"])
XCFW --> End
```

**Diagram sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/build.gradle.kts:22-35](file://shared/build.gradle.kts#L22-L35)
- [shared/build.gradle.kts:76-90](file://shared/build.gradle.kts#L76-L90)

### Two-Stage Upgrade Gate
The fork upgrade gate enforces a strict sequence:
1. Stock-path smoke test must be green.
2. Switch the submodule pointer to the pinned fork commit.
3. Rebuild on both Android and iOS.
4. Run the same smoke test on both platforms.
5. Only after both succeed, flip the catalog to PQ2_0 files.

```mermaid
flowchart TD
S0(["Start upgrade"]) --> S1["Run stock smoke test"]
S1 --> S2{"Stock smoke test passed?"}
S2 --> |No| Rollback["Abort upgrade<br/>keep stock submodule"]
S2 --> |Yes| S3["Update submodule to fork commit"]
S3 --> S4["Rebuild Android"]
S4 --> S5["Rebuild iOS"]
S5 --> S6["Run smoke test on Android"]
S6 --> S7{"Android smoke test passed?"}
S7 --> |No| Rollback
S7 --> |Yes| S8["Run smoke test on iOS"]
S8 --> S9{"iOS smoke test passed?"}
S9 --> |No| Rollback
S9 --> |Yes| S10["Flip catalog to PQ2_0 files"]
S10 --> S11(["Upgrade complete"])
```

**Diagram sources**
- [PIN.md:8-11](file://native/PIN.md#L8-L11)

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

### Submodule Management and PIN.md
Version pinning is centralized in a table that records repo URL, branch/ref, pinned commit, and rationale. The stock path is pinned to a specific mainline commit suitable for Q2_0 models. The fork is recorded but not yet enabled; its commit is marked TBD until the gate completes.

```mermaid
flowchart TD
A["Developer edits PIN.md"] --> B["git update submodules to pinned commits"]
B --> C["Rebuild native (Android + iOS)"]
C --> D["Run smoke tests"]
D --> E{"Tests pass?"}
E --> |Yes| F["Proceed to catalog flip"]
E --> |No| G["Rollback submodule pointers"]
```

**Diagram sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

### ModelCatalog.quantFor Logic and Quantization Selection
The catalog declares three model variants per size:
- stockFile: mainline-compatible Q2_0 GGUF.
- forkFile: PQ2_0 GGUF requiring the fork.
- forkMtpFile: PQ2_0 with built-in MTP head for speculative decoding (when available).

Selection behavior:
- Default download path prefers forkMtpFile if available, otherwise forkFile, otherwise stockFile.
- UI and tests reference stockFile for baseline compatibility checks.
- The catalog also tracks mtpAvailable and experimental flags to gate visibility.

```mermaid
flowchart TD
Start(["Select file for model"]) --> CheckMTP{"forkMtpFile present?"}
CheckMTP --> |Yes| UseMTP["Use forkMtpFile"]
CheckMTP --> |No| CheckFork{"forkFile present?"}
CheckFork --> |Yes| UseFork["Use forkFile"]
CheckFork --> |No| UseStock["Use stockFile"]
UseMTP --> End(["Resolved file"])
UseFork --> End
UseStock --> End
```

**Diagram sources**
- [ModelCatalog.kt:41-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L41-L56)
- [ModelCatalog.kt:66-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L66-L139)
- [ModelDownloader.kt:62-64](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L62-L64)

**Section sources**
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [ModelDownloader.kt:62-64](file://shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt#L62-L64)

### Compatibility Matrix: llama.cpp Versions and Quantization Types
- Stock mainline (ggml-org/llama.cpp): Supports Q2_0 GGUF files used by the MVP.
- PrismML fork (PrismML-Eng/llama.cpp, branch `prism`): Required for PQ2_0 and PTQ1_0 packings, plus MTP speculative decoding.
- ABI compatibility: Both backends expose the same public C API consumed by the bridge, enabling a submodule pointer swap without Kotlin changes.

Notes:
- PTQ1_0 support exists in the fork’s ggml internals and is isolated from mainline to keep the stock build compatible with Q2_0-only workflows.
- PQ2_0 files are smaller than Q2_0 equivalents and require the fork to decode correctly.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [ModelCatalog.kt:41-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L41-L56)

### Step-by-Step Migration Procedure
1. Verify stock baseline
   - Ensure stock smoke tests pass on Android and iOS.
   - Confirm stockFile downloads and loads successfully.
2. Prepare fork
   - Update the fork commit in the version pin table.
   - Initialize/update the fork submodule pointer.
3. Rebuild
   - Android: trigger externalNativeBuild to produce libbonsai.so.
   - iOS: run the xcframework script to produce device/simulator slices and the framework.
4. Validate fork
   - Run the same smoke tests on Android and iOS using forkFile/forkMtpFile where applicable.
   - Confirm error paths and cancellation behave identically.
5. Flip catalog
   - Once both platforms pass, switch default selection to PQ2_0 files.
   - Keep stockFile entries for rollback and regression testing.
6. Publish artifacts
   - Commit updated submodule pointers and version pins.
   - Tag release with verified hashes and sizes.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [ModelCatalog.kt:66-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L66-L139)

### Rollback Strategy
- If any stage fails, revert the submodule pointer to the last known-good stock commit.
- Keep stockFile entries in the catalog to ensure the app continues to function.
- Preserve forkFile/forkMtpFile metadata for future re-validation without forcing immediate usage.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [ModelCatalog.kt:41-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L41-L56)

### Testing Requirements
- Smoke tests must cover:
  - Model loading for stockFile and forkFile/forkMtpFile.
  - Generation with KV reuse and cancellation.
  - Chat template rendering.
  - Error reporting via last-error interface.
- Platform matrix:
  - Android: arm64-v8a and x86_64 ABIs.
  - iOS: device arm64 and simulator x86_64 slices.
- Catalog assertions:
  - Verify all declared files are .gguf.
  - Verify default model size and fork file sizes match catalog entries.
  - Verify mtpAvailable flags and visibility rules.

**Section sources**
- [ModelCatalogTest.kt:16-44](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L16-L44)
- [ModelCatalogTest.kt:51-51](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L51-L51)
- [DownloadStateTest.kt:38-75](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt#L38-L75)

## Dependency Analysis
The dependency graph shows clear separation between Kotlin, bridge, and platform build scripts. The bridge depends on the llama.cpp public C API; Kotlin depends on the bridge via JNI/cinterop; platform scripts depend on CMake and the submodule.

```mermaid
graph LR
Kotlin["Kotlin Layer"] --> JNI["JNI / cinterop"]
JNI --> Bridge["bonsai_bridge.*"]
Bridge --> Llama["llama.cpp Public C API"]
AndroidGradle["Android Gradle"] --> CMake["CMakeLists.txt"]
IosScript["iOS Script"] --> CMake
CMake --> Submodule["llama.cpp Submodule"]
```

**Diagram sources**
- [shared/build.gradle.kts:22-35](file://shared/build.gradle.kts#L22-L35)
- [shared/build.gradle.kts:76-90](file://shared/build.gradle.kts#L76-L90)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

**Section sources**
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

## Performance Considerations
- PQ2_0 models reduce memory footprint compared to Q2_0, improving fit on low-RAM devices.
- MTP speculative decoding can improve throughput when supported by the fork and model variant.
- Context ladder fallback mitigates allocation failures by trying reduced context sizes.
- KV prefix reuse avoids redundant prefill work across turns.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and remedies:
- Missing submodule: The build fails fast if the llama.cpp directory is absent; initialize submodules recursively.
- ABI mismatch: If linking errors occur after switching forks, confirm the bridge header matches the active backend’s public C API.
- Download failures: Verify expected SHA256 values and sizes in the catalog; some repos do not publish checksums and rely on size-only verification.
- Smoke test failures: Re-run stock smoke tests to isolate whether the issue is with the fork or environment/toolchain.

**Section sources**
- [CMakeLists.txt:13-17](file://native/CMakeLists.txt#L13-L17)
- [ModelCatalog.kt:5-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L5-L16)
- [DownloadStateTest.kt:48-55](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt#L48-L55)

## Conclusion
The integration strategy keeps the stock and fork interchangeable through a stable C ABI boundary and a single source of truth for version pins. The two-stage upgrade gate ensures robustness across Android and iOS before enabling PQ2_0/MTP features. By isolating PQ2_0/PTQ1_0 support in the fork while preserving mainline compatibility, the project maintains a safe migration path with clear rollback procedures and comprehensive testing requirements.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Technical Rationale for Isolating PQ2_0/PTQ1_0 in the Fork
- Mainline compatibility: The MVP relies on Q2_0 GGUF files that stock llama.cpp decodes reliably. Keeping PQ2_0/PTQ1_0 in the fork avoids introducing non-mainline quantization paths into the stock build.
- Feature gating: MTP speculative decoding and specialized quantizations are gated behind the fork, allowing controlled rollout and targeted testing.
- ABI stability: Since both backends expose the same public C API, enabling the fork is a submodule pointer swap plus rebuild, with no Kotlin changes required.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [ModelCatalog.kt:41-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L41-L56)