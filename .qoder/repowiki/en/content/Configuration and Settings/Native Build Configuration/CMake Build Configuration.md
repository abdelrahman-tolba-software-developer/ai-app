# CMake Build Configuration

<cite>
**Referenced Files in This Document**
- [native/CMakeLists.txt](file://native/CMakeLists.txt)
- [native/PIN.md](file://native/PIN.md)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [native/bridge/bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [native/jni/llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [native/ios/build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [shared/src/nativeInterop/cinterop/bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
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
This document explains the CMake-based native build configuration for the project. The central design is a single-source-truth build definition located at native/CMakeLists.txt that drives both Android and iOS builds. It integrates the llama.cpp submodule, defines minimal build flags to control binary size and functionality, configures the bonsai-bridge static library, and applies platform-specific settings such as Android shared-library visibility.

The bridge header defines the stable C ABI between Kotlin/Native and the native implementation. The same ABI allows swapping the underlying llama.cpp source (stock vs fork) without changing application code.

## Project Structure
The native build is organized around a small set of files:
- native/CMakeLists.txt: the single source of truth for building the native stack on Android and iOS.
- native/bridge: the narrow C ABI over llama.cpp used by both platforms.
- native/jni: Android-only JNI wrapper that exposes the bridge to Kotlin.
- native/ios: script that builds an xcframework containing the static libraries for iOS.
- shared/src/nativeInterop/cinterop: cinterop definition that binds Kotlin/Native to the bridge header.

```mermaid
graph TB
A["native/CMakeLists.txt"] --> B["llama.cpp (submodule)"]
A --> C["bonsai-bridge (static lib)"]
C --> D["native/bridge/bonsai_bridge.cpp"]
C --> E["native/bridge/bonsai_bridge.h"]
A --> F["Android: bonsai (shared lib)"]
F --> G["native/jni/llama_jni.cpp"]
H["native/ios/build-llama-xcframework.sh"] --> I["BonsaiNative.xcframework"]
J["shared/src/nativeInterop/cinterop/bonsai.def"] --> E
```

**Diagram sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Core Components
- Single-source-truth CMake entry: native/CMakeLists.txt sets the minimum CMake version, locates the llama.cpp submodule, validates its presence, forces minimal build options, adds the llama subdirectory, and defines the bonsai-bridge static library. On Android, it also defines a shared library wrapping the bridge with visibility settings.
- Bridge layer: native/bridge/bonsai_bridge.h declares a narrow C ABI; native/bridge/bonsai_bridge.cpp implements session management, chat template rendering, tokenization, KV cache reuse, sampling, batching, and error reporting.
- Android integration: native/jni/llama_jni.cpp registers JNI methods against a Kotlin class and bridges calls into the bonsai_* functions.
- iOS integration: native/ios/build-llama-xcframework.sh builds llama.cpp and the bridge per architecture, combines them into fat archives, and produces an xcframework consumed by Kotlin/Native.
- Kotlin/Native binding: shared/src/nativeInterop/cinterop/bonsai.def points to the bridge header so Kotlin can call into the C ABI.

Key responsibilities:
- native/CMakeLists.txt: dependency discovery, flag enforcement, target definitions, platform conditionals.
- bonsai-bridge: stable C ABI, model loading, generation loop, memory management, thread-local errors.
- JNI wrapper: type marshalling, callback invocation, lifecycle management.
- iOS script: multi-arch build, static archive combination, xcframework packaging.

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Architecture Overview
The build system composes three layers:
- Dependency layer: llama.cpp submodule provides the inference engine and GGML backends.
- Bridge layer: a static library exposing a compact C ABI.
- Platform layer: Android JNI shared library or iOS xcframework consuming the bridge.

```mermaid
graph TB
subgraph "Build Inputs"
CM["native/CMakeLists.txt"]
SUB["llama.cpp (submodule)"]
end
subgraph "Bridge Layer"
BRH["bonsai_bridge.h"]
BRCPP["bonsai_bridge.cpp"]
BLIB["libbonsai-bridge.a"]
end
subgraph "Platform Layer"
AND["Android: libbonsai.so"]
IOS["iOS: BonsaiNative.xcframework"]
end
subgraph "Kotlin/Native"
KDEF["bonsai.def"]
end
CM --> SUB
CM --> BLIB
BRH --> BRCPP
BRCPP --> BLIB
AND --> BLIB
IOS --> BLIB
KDEF --> BRH
```

**Diagram sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Detailed Component Analysis

### CMake Entry and Submodule Integration
- Minimum CMake version: 3.22.1 is enforced at the top of the file.
- Submodule path: LLAMA_DIR points to native/llama.cpp.
- Missing-submodule guard: if the directory lacks a CMakeLists.txt, CMake fails fast with a clear message instructing how to initialize the submodule.
- Minimal build flags:
  - LLAMA_BUILD=OFF
  - LLAMA_CURL=OFF
  - LLAMA_BUILD_TESTS=OFF
  - LLAMA_BUILD_EXAMPLES=OFF
  - LLAMA_BUILD_SERVER=OFF
  - GGML_OPENMP=OFF
  - GGML_LLAMAFILE=ON
- These flags reduce binary size and avoid unnecessary features. Disabling tests, examples, server, OpenMP, and CURL removes unused code paths and dependencies. Enabling GGML_LLAMAFILE activates the llamafile backend while keeping other heavy components off.
- Subdirectory inclusion: add_subdirectory(${LLAMA_DIR} llama-build) pulls in the llama.cpp build tree under a controlled namespace.

Impact on binary size and functionality:
- Turning off LLAMA_CURL removes HTTP download support from the native side.
- Turning off LLAMA_BUILD, tests, examples, and server prevents building extra binaries and reduces object files.
- GGML_LLAMAFILE=ON enables the llamafile backend; keep this unless you specifically need another backend.
- GGML_OPENMP=OFF avoids threading overhead and external threading dependencies.

Customizing build options:
- To enable optional features, override these variables before invoking CMake. For example, to enable CURL, pass -DLLAMA_CURL=ON. To disable the llamafile backend, pass -DGGML_LLAMAFILE=OFF.
- Because the values are FORCE'd in the file, overrides must be applied via command-line cache variables or by editing the file for local experiments.

Error handling:
- If the submodule is missing, CMake stops immediately with a fatal error and instructions to run git submodule update --init --recursive.

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

### bonsai-bridge Static Library
- Target: bonsai-bridge is a STATIC library built from native/bridge/bonsai_bridge.cpp.
- Include directories: PUBLIC includes expose the bridge header and the llama.cpp include paths to consumers.
- C++ standard: cxx_std_17 is required for modern C++ features used in the bridge.
- Linking: PUBLIC link to llama ensures consumers automatically pull in the llama library and its transitive dependencies.

Design intent:
- The bridge isolates Kotlin/Native and JNI from llama.cpp internals. It exposes a narrow C ABI defined in bonsai_bridge.h.
- The same ABI supports swapping stock llama.cpp for the PrismML fork without changes in the bridge or Kotlin code.

```mermaid
classDiagram
class BonsaiBridge {
+load(model_path, n_ctx, n_gpu_layers, flash_attn, kv_q8) int64_t
+unload(handle) void
+apply_template(handle, roles, contents, n, add_gen_prompt) char*
+free_string(s) void
+generate(handle, prompt, params, on_batch, user) int32_t
+cancel(handle) void
+last_error() const char*
}
class Session {
-model
-ctx
-vocab
-cancel
-mu
-kv_tokens
+~Session()
}
BonsaiBridge --> Session : "manages"
```

**Diagram sources**
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [native/CMakeLists.txt:30-37](file://native/CMakeLists.txt#L30-L37)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

### Android Shared Library and Visibility
- Conditional compilation: when ANDROID is defined, a SHARED library named bonsai is created from native/jni/llama_jni.cpp.
- Linking: links PRIVATE to bonsai-bridge and log.
- Visibility: compiles with -fvisibility=hidden to minimize exported symbols in the final .so, reducing symbol collisions and binary size.

JNI wrapper responsibilities:
- Registers native methods eagerly in JNI_OnLoad against a specific Kotlin class.
- Marshals strings, arrays, and callbacks between Java/Kotlin and C++.
- Attaches/detaches threads as needed and manages local reference frames during batch callbacks.

```mermaid
sequenceDiagram
participant Kotlin as "Kotlin LlamaNative"
participant JNI as "llama_jni.cpp"
participant Bridge as "bonsai_bridge.cpp"
participant Llama as "llama.cpp"
Kotlin->>JNI : nativeLoad(path, n_ctx, n_gpu_layers, flash_attn, kv_q8)
JNI->>Bridge : bonsai_load(...)
Bridge->>Llama : load model and context
Llama-->>Bridge : handle
Bridge-->>JNI : handle
JNI-->>Kotlin : handle
Kotlin->>JNI : nativeGenerate(handle, prompt, params, stop_tags, callback)
JNI->>Bridge : bonsai_generate(...)
Bridge->>Llama : tokenize, prefill, sample
Bridge-->>JNI : batch_cb(utf8)
JNI-->>Kotlin : onBatch(bytes)
```

**Diagram sources**
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [native/CMakeLists.txt:39-44](file://native/CMakeLists.txt#L39-L44)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

### iOS xcframework Build Script
- Purpose: builds static libraries for device and simulator architectures and packages them into an xcframework.
- Inputs: uses the same LLVM toolchain and CMake variables as the main CMake file.
- Process:
  - Iterates over requested architectures.
  - Configures and builds llama.cpp per architecture.
  - Builds the bridge target using the parent CMake file.
  - Combines per-architecture slices into fat archives.
  - Creates an xcframework including headers from the bridge directory.
- Outputs:
  - native/ios/prebuilt/libbonsai-bridge.a (device slice).
  - native/ios/BonsaiNative.xcframework (multi-arch framework).

Environment variables:
- BONSAI_IOS_ARCHS: list of architectures (default includes arm64 and os-x86_64-sim).
- BONSAI_IOS_MIN: minimum deployment target (default 16.0).

CMake flags passed by the script mirror the minimal build strategy: disabling tests, examples, server, and enabling Metal backend for GPU acceleration.

**Section sources**
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

### Kotlin/Native Interop Definition
- Package and headers: the cinterop definition references the bridge header.
- Static library note: the comment indicates that static libraries are force-loaded via the Gradle build once the iOS script has produced them under native/ios/prebuilt/. The cinterop klib itself only needs the header.

**Section sources**
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

### Fork Upgrade Path and Pinning
- PIN.md documents the pinned commit for the stock llama.cpp submodule and notes the PrismML fork branch that is not yet enabled.
- Upgrade gate: the stock-path smoke test must pass first; then rebuild with the fork and run the same smoke test on both Android and iOS before flipping the catalog to PQ2_0 models.
- Public API stability: because the fork exposes the same public C API, switching requires only a submodule pointer change and a rebuild.

**Section sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

## Dependency Analysis
The build graph centers on the CMake entry point and the llama.cpp submodule. The bridge depends on the llama library, and platform targets depend on the bridge.

```mermaid
graph LR
CM["native/CMakeLists.txt"] --> SUB["llama.cpp (submodule)"]
CM --> BR["bonsai-bridge (static)"]
BR --> LL["llama (from submodule)"]
CM --> AN["Android: bonsai (shared)"]
AN --> BR
IOS["iOS script"] --> BR
IOS --> LL
```

**Diagram sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

## Performance Considerations
- Binary size:
  - Disable LLAMA_CURL, LLAMA_BUILD_TESTS, LLAMA_BUILD_EXAMPLES, LLAMA_BUILD_SERVER, and GGML_OPENMP to remove unused code and dependencies.
  - Keep GGML_LLAMAFILE=ON to use the llamafile backend without pulling in heavier alternatives.
- Generation performance:
  - The bridge uses a sampler chain with penalties, top-k/top-p/min-p/temp, and greedy fallback when temperature is disabled.
  - Context window checks prevent oversized prompts; the context ladder tries decreasing sizes on allocation failure.
  - KV prefix reuse avoids re-evaluating unchanged prefixes across turns.
  - Batch flushing emits UTF-8 batches approximately every 8 tokens or 25 ms to balance latency and throughput.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common CMake issues and resolutions:
- Missing submodule:
  - Symptom: CMake fails with a fatal error indicating the llama.cpp submodule is missing.
  - Resolution: initialize and update the submodule recursively as instructed by the error message.
- CMake version mismatch:
  - Symptom: CMake reports an unsupported minimum version.
  - Resolution: install CMake 3.22.1 or newer.
- iOS build failures:
  - Ensure Xcode and cmake are available. If cmake is not on PATH, export the Android SDK cmake path as shown in the script comments.
  - Verify BONSAI_IOS_ARCHS and BONSAI_IOS_MIN environment variables match your target setup.
- Android linking errors:
  - Confirm the shared library links PRIVATE to bonsai-bridge and log, and that visibility is set to hidden.
- Kotlin/Native interop:
  - Ensure the cinterop definition points to the correct bridge header and that the static libraries exist under native/ios/prebuilt/ after running the iOS script.

**Section sources**
- [native/CMakeLists.txt:8-17](file://native/CMakeLists.txt#L8-L17)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Conclusion
The native build is intentionally minimal and portable. native/CMakeLists.txt acts as the single source of truth, enforcing a strict minimum CMake version, validating the llama.cpp submodule, and applying conservative build flags to keep binaries lean. The bonsai-bridge static library encapsulates the llama.cpp interaction behind a stable C ABI, enabling seamless upgrades between stock and forked llama.cpp. Android and iOS targets consume the bridge through clearly separated mechanisms: a JNI shared library with hidden visibility for Android, and an xcframework produced by a dedicated script for iOS. Customizing build options is straightforward via CMake variables, and common errors are surfaced early with actionable messages.

[No sources needed since this section summarizes without analyzing specific files]