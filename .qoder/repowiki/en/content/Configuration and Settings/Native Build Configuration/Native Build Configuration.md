# Native Build Configuration

<cite>
**Referenced Files in This Document**
- [CMakeLists.txt](file://native/CMakeLists.txt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [PIN.md](file://native/PIN.md)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
- [build.gradle.kts](file://shared/build.gradle.kts)
</cite>

## Update Summary
**Changes Made**
- Updated iOS build configuration section to reflect dynamic framework linking requirements
- Added documentation for stricter validation including disabled shared library builds and code-signing restrictions
- Enhanced troubleshooting guide with new validation error handling
- Updated architecture diagrams to show dynamic framework setup
- Added contributor guidance for build process updates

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
This document explains the native build configuration system that compiles and links llama.cpp into Android and iOS targets through a stable C ABI boundary. It covers:
- The single source of truth for native builds: `native/CMakeLists.txt`.
- The stable C ABI defined by `native/bridge/bonsai_bridge.h` and implemented in `native/bridge/bonsai_bridge.cpp`.
- The Android JNI wrapper in `native/jni/llama_jni.cpp`, including memory management and error handling.
- The iOS xcframework build script `native/ios/build-llama-xcframework.sh` and platform-specific flags with dynamic framework linking requirements.
- Kotlin integration via `shared/src/**/bridge/LlamaNative.*` and cinterop definition `shared/src/nativeInterop/cinterop/bonsai.def`.
- Submodule management, fork switching, and the two-stage gate process documented in `native/PIN.md`.

The design intentionally keeps the public C ABI stable so that swapping from stock llama.cpp to the PrismML fork is a submodule pointer change plus rebuild with no Kotlin or bridge code changes.

## Project Structure
The native layer is organized around three responsibilities:
- Build configuration: `native/CMakeLists.txt` drives both Android and iOS builds using shared variables.
- Stable C ABI: `native/bridge/bonsai_bridge.h` and `.cpp` define and implement the narrow interface over llama.cpp.
- Platform bindings:
  - Android: `native/jni/llama_jni.cpp` registers JNI methods against `com.bonsai.chat.bridge.LlamaNative`.
  - iOS: `native/ios/build-llama-xcframework.sh` produces an xcframework with dynamic framework linking; Kotlin/Native uses `shared/src/nativeInterop/cinterop/bonsai.def` to bind the same header.

```mermaid
graph TB
subgraph "Kotlin Shared"
LLM["LlamaNative.kt"]
AND["LlamaNative.android.kt"]
IOS["LlamaNative.ios.kt"]
DEF["bonsai.def"]
end
subgraph "Native Bridge"
HDR["bonsai_bridge.h"]
IMP["bonsai_bridge.cpp"]
end
subgraph "Android"
JNI["llama_jni.cpp"]
CMN["CMakeLists.txt (ANDROID)"]
end
subgraph "iOS"
XCF["build-llama-xcframework.sh"]
DYN["Dynamic Framework Setup"]
end
subgraph "LLM Core"
LLAMA["llama.cpp (submodule)"]
end
LLM --> AND
LLM --> IOS
AND --> JNI
IOS --> DEF
JNI --> HDR
DEF --> HDR
HDR --> IMP
IMP --> LLAMA
CMN --> IMP
XCF --> LLAMA
XCF --> DYN
DYN --> IMP
```

**Diagram sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L126)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L126)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Core Components
- CMake build entry point:
  - Detects and requires the llama.cpp submodule.
  - Configures minimal llama/ggml features.
  - Builds a static bridge library and, on Android, a shared JNI library.
- Stable C ABI:
  - Declares generation parameters, callbacks, session handle, template rendering, cancellation, and last-error access.
- Android JNI wrapper:
  - Eagerly registers native methods.
  - Manages JNIEnv attachment, local frames, UTF-8 arrays, and callback invocation.
- iOS xcframework builder:
  - Compiles device and simulator slices, combines them, and emits an xcframework plus a convenience fat archive.
  - Enforces strict validation for static archives and dynamic framework linking requirements.
- Kotlin integration:
  - Common API contract in `LlamaNative.kt`.
  - Android actual uses JNI.
  - iOS actual uses cinterop generated bindings with dynamic framework setup.

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L126)

## Architecture Overview
The native stack exposes a narrow C ABI that both Android and iOS Kotlin layers call. On Android, a thin JNI layer translates between Java/Kotlin types and the C ABI. On iOS, Kotlin/Native cinterop binds directly to the same header with dynamic framework linking to resolve symbols properly. The underlying inference engine is llama.cpp, configured through CMake options.

```mermaid
sequenceDiagram
participant App as "Kotlin Engine"
participant Common as "LlamaNative.kt"
participant Android as "LlamaNative.android.kt"
participant JNI as "llama_jni.cpp"
participant Bridge as "bonsai_bridge.cpp"
participant LLM as "llama.cpp"
participant iOS as "Dynamic Framework"
App->>Common : load(path, nCtx, nGpuLayers, flashAttn, kvQ8)
Common->>Android : forward
Android->>JNI : nativeLoad(...)
JNI->>Bridge : bonsai_load(...)
Bridge->>LLM : model + context init
LLM-->>Bridge : session handle
Bridge-->>JNI : handle
JNI-->>Android : handle
Android-->>App : handle
App->>Common : generate(handle, prompt, params, onBatch)
Common->>Android : forward
Android->>JNI : nativeGenerate(...)
JNI->>Bridge : bonsai_generate(...)
Bridge->>LLM : tokenize, prefill, decode loop
Bridge-->>JNI : batch_cb(utf8)
JNI-->>Android : onBatch(bytes)
Android-->>App : onBatch(String)
Note over iOS : Dynamic framework linking resolves<br/>symbol dependencies at runtime
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

## Detailed Component Analysis

### CMake Build Configuration
Key behaviors:
- Requires minimum CMake version and defines project language.
- Validates presence of the llama.cpp submodule and fails fast if missing.
- Forces minimal feature set: disables tests, examples, server, OpenMP; enables GGML backend used by the app.
- Adds llama.cpp as a subdirectory and builds it.
- Creates a static bridge library exposing the C ABI and links it to llama.
- On Android, creates a shared library wrapping the bridge and applies visibility settings.

Compiler detection and toolchain selection are delegated to CMake's standard behavior and the Android/iOS toolchains invoked by Gradle and the iOS script. Optimization flags are not hard-coded here; they are controlled by platform toolchains and the iOS script's `-O` defaults for Release builds.

```mermaid
flowchart TD
Start(["Configure native build"]) --> CheckSub["Check llama.cpp exists"]
CheckSub --> |Missing| Fail["Fail with message"]
CheckSub --> |Present| SetFlags["Set LLAMA/GGML flags"]
SetFlags --> AddLLAMA["add_subdirectory(llama.cpp)"]
AddLLAMA --> BuildBridge["Build bonsai-bridge static lib"]
BuildBridge --> IsAndroid{"ANDROID?"}
IsAndroid --> |Yes| BuildJNI["Build libbonsai.so with JNI"]
IsAndroid --> |No| End(["Done"])
BuildJNI --> End
```

**Diagram sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

### Stable C ABI: bonsai_bridge.h
The header defines:
- A generation parameter struct mirroring sampling knobs.
- A batch callback type for streaming UTF-8 output.
- Session lifecycle functions: load/unload.
- Template rendering returning a malloc'ed string freed by `bonsai_free_string`.
- Synchronous generation with cancellation and thread-local last error.

This header is the contract between Kotlin and native code and is reused by both Android JNI and iOS cinterop.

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
class BonsaiCallbacks {
<<callback>>
+on_batch(user, utf8, len)
}
class BonsaiAPI {
+bonsai_load(model_path, n_ctx, n_gpu_layers, flash_attn, kv_q8) int64_t
+bonsai_unload(handle) void
+bonsai_apply_template(handle, roles, contents, n, add_gen_prompt) char*
+bonsai_free_string(s) void
+bonsai_generate(handle, prompt, params, on_batch, user) int32_t
+bonsai_cancel(handle) void
+bonsai_last_error() const char*
}
BonsaiAPI --> BonsaiGenParams : "uses"
BonsaiAPI --> BonsaiCallbacks : "invokes"
```

**Diagram sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

### Bridge Implementation: bonsai_bridge.cpp
Responsibilities:
- Session management with model, context, vocabulary, cancel flag, mutex, and KV token list for prefix reuse.
- Chat template rendering with fallback when the embedded template is unsupported.
- Generation pipeline:
  - Tokenize full prompt with sizing pass then fill pass.
  - Exact KV prefix reuse across turns.
  - Prefill remaining tokens in chunks.
  - Sampler chain based on reference sampling values.
  - Streaming batches bounded by time and token count thresholds.
  - Stop tag detection and graceful flush on cancel.
- Error reporting via thread-local last error string.

Memory management:
- Session allocated on heap and destroyed on unload.
- Strings returned by `bonsai_apply_template` must be freed by the caller via `bonsai_free_string`.
- Local buffers and samplers are freed before return paths.

```mermaid
flowchart TD
Enter(["bonsai_generate"]) --> Validate["Validate handle, params, callback"]
Validate --> Tokenize["Tokenize prompt (size then fill)"]
Tokenize --> CheckLen{"Prompt fits context?"}
CheckLen --> |No| Err["Set error, return -1"]
CheckLen --> |Yes| Reuse["Compare KV tokens and skip prefix"]
Reuse --> Prefill["Prefill tokens in chunks"]
Prefill --> InitSampler["Init sampler chain"]
InitSampler --> Loop{"Max tokens reached?"}
Loop --> |No| Sample["Sample next token"]
Sample --> Decode["Decode one token"]
Decode --> Append["Append piece to pending/response"]
Append --> StopCheck{"Stop tag found?"}
StopCheck --> |Yes| Flush["Flush final batch"]
StopCheck --> |No| BatchCheck{"Batch threshold?"}
BatchCheck --> |Yes| Emit["Emit batch"]
BatchCheck --> |No| Loop
Emit --> Loop
Flush --> Exit(["Return generated count"])
Err --> Exit
```

**Diagram sources**
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

### Android JNI Wrapper: llama_jni.cpp
Highlights:
- Eager registration of native methods in `JNI_OnLoad` against `com.bonsai.chat.bridge.LlamaNative`.
- Thread-safe callback invocation:
  - Attaches current thread to JVM if needed.
  - Uses local frame scopes to avoid leaks.
  - Converts UTF-8 bytes to `jbyteArray` and invokes `GenerateCallback.onBatch`.
- Parameter marshalling:
  - Copies strings into temporary storage to keep valid pointers during calls.
  - Releases UTF chars and deletes local refs promptly.
- Error propagation:
  - Returns result codes and exposes last error via `bonsai_last_error`.

```mermaid
sequenceDiagram
participant Kotlin as "LlamaNative.android.kt"
participant JNI as "llama_jni.cpp"
participant Bridge as "bonsai_bridge.cpp"
Kotlin->>JNI : nativeGenerate(handle, prompt, params, callback)
JNI->>JNI : Copy strings, build params
JNI->>Bridge : bonsai_generate(handle, prompt, &params, batch_cb, ctx)
Bridge-->>JNI : batch_cb(user, utf8, len)
JNI->>JNI : Attach thread, PushLocalFrame
JNI->>Kotlin : callback.onBatch(byte[])
JNI->>JNI : PopLocalFrame, Detach if attached
Bridge-->>JNI : generated count
JNI-->>Kotlin : int result
```

**Diagram sources**
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)

**Section sources**
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)

### iOS xcframework Build: build-llama-xcframework.sh
**Updated** The iOS build script now enforces stricter validation requirements and dynamic framework linking to resolve symbol resolution issues that occur with static frameworks.

Highlights:
- Iterates over architectures (device arm64 and simulator x86_64).
- Configures and builds llama.cpp with Metal enabled and OpenMP disabled.
- Builds the bridge target per architecture using the parent CMake file.
- Combines static archives per platform slice using `libtool`.
- Creates an xcframework containing headers and libraries.
- Copies a device-only fat archive for direct Kotlin/Native linking during development.

**Enhanced Validation Requirements:**
- **Disabled shared library builds**: Explicitly sets `-DBUILD_SHARED_LIBS=OFF` to ensure static archives are produced.
- **Code-signing restrictions**: Sets `-DCMAKE_XCODE_ATTRIBUTE_CODE_SIGNING_ALLOWED=NO` to prevent signing issues during build.
- **Static archive discovery**: Uses enhanced validation to discover all required static archives (`libbonsai-bridge.a`, `libllama.a`, `libggml.a`, `libggml-base.a`, `libggml-cpu.a`, `libggml-metal.a`).
- **Symbol resolution**: Ensures proper symbol resolution through dynamic framework linking in the Kotlin build configuration.

Platform-specific flags:
- Deployment target configurable via environment variable.
- System name and OS architectures passed explicitly.
- Release configuration used for final artifacts.

```mermaid
flowchart TD
Start(["Start iOS build"]) --> ForArch["For each arch (arm64, os-x86_64-sim)"]
ForArch --> CMakeLLAMA["Configure llama.cpp with Xcode generator"]
CMakeLLAMA --> ValidateShared["Validate BUILD_SHARED_LIBS=OFF"]
ValidateShared --> CMakeBridge["Configure native bridge via parent CMake"]
CMakeBridge --> BuildBridge["Build bonsai-bridge target"]
BuildBridge --> DiscoverLibs["Discover static archives"]
DiscoverLibs --> ValidateArchives["Validate required archives present"]
ValidateArchives --> Collect["Collect .a files per arch"]
Collect --> NextArch{"More archs?"}
NextArch --> |Yes| ForArch
NextArch --> |No| Combine["Combine slices per platform with libtool"]
Combine --> XCFFrame["Create xcframework"]
XCFFrame --> CopyDev["Copy device slice for dev linking"]
CopyDev --> End(["Done"])
```

**Diagram sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)

**Section sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)

### Kotlin Integration and C Interop
- Common API contract:
  - `LlamaNative.kt` declares the expected platform object and method signatures.
  - `NativeGenParams` mirrors the C struct fields.
  - `GenerateCallback` is the stream callback shape.
- Android actual:
  - Loads `libbonsai` eagerly and validates availability.
  - Maps Kotlin lists and lambdas to JNI arrays and function pointers.
- iOS actual:
  - Uses cinterop-generated bindings from `bonsai.def`.
  - Marshals strings, arrays, and callback boxes safely within `memScoped`.
  - Frees native-allocated strings returned by the bridge.
  - **Dynamic framework setup**: Requires `isStatic = false` in framework configuration to enable proper linker options and symbol resolution.

**Updated** The iOS build now requires dynamic framework linking to resolve symbol dependencies properly. The framework configuration must use `isStatic = false` to allow `-force_load` linker options to take effect, ensuring all `bonsai_*` and `llama_*` symbols are properly resolved.

```mermaid
classDiagram
class LlamaNative_Common {
<<expect>>
+load(path, nCtx, nGpuLayers, flashAttn, kvQ8) Long
+applyTemplate(handle, roles, contents, addGenPrompt) String
+generate(handle, prompt, params, onBatch) Int
+cancel(handle) void
+unload(handle) void
+lastError() String
}
class LlamaNative_Android {
<<actual>>
+load(...)
+applyTemplate(...)
+generate(...)
+cancel(...)
+unload(...)
+lastError()
-nativeLoad(...)
-nativeApplyTemplate(...)
-nativeGenerate(...)
-nativeCancel(...)
-nativeUnload(...)
-nativeLastError()
}
class LlamaNative_iOS {
<<actual>>
+load(...)
+applyTemplate(...)
+generate(...)
+cancel(...)
+unload(...)
+lastError()
}
LlamaNative_Common <|-- LlamaNative_Android
LlamaNative_Common <|-- LlamaNative_iOS
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L126)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L126)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Dependency Analysis
- CMake depends on:
  - Presence of `llama.cpp` submodule.
  - llama/ggml targets built via `add_subdirectory`.
  - Android NDK toolchain for shared library creation.
- JNI depends on:
  - `bonsai_bridge.h` for the C ABI.
  - JVM JNI API for method registration and callback invocation.
- iOS build depends on:
  - Xcode toolchain and cmake.
  - `libtool` and `xcodebuild` for combining and packaging.
  - **Dynamic framework linking** for proper symbol resolution.
- Kotlin depends on:
  - Android JNI symbols registered by `llama_jni.cpp`.
  - iOS cinterop bindings generated from `bonsai_bridge.h`.
  - **Dynamic framework configuration** with `isStatic = false` for linker options.

```mermaid
graph LR
CMake["CMakeLists.txt"] --> LLAMA["llama.cpp"]
CMake --> Bridge["bonsai-bridge"]
Bridge --> JNI["llama_jni.cpp"]
Bridge --> KCommon["LlamaNative.kt"]
JNI --> KAndroid["LlamaNative.android.kt"]
KIOS["LlamaNative.ios.kt"] --> KCommon
Def["bonsai.def"] --> KIOS
Script["build-llama-xcframework.sh"] --> LLAMA
Script --> Bridge
Script --> DynLink["Dynamic Framework Linking"]
DynLink --> KIOS
```

**Diagram sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L126)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L126)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Performance Considerations
- Context ladder: If initial `n_ctx` allocation fails, the bridge retries with halved sizes down to a floor, improving robustness on constrained devices.
- KV prefix reuse: Exact token comparison avoids re-evaluating unchanged prefixes, reducing latency across turns.
- Batching: Output is flushed either after a token threshold or a time threshold, balancing throughput and UI responsiveness.
- Sampler chain: Reference sampling values are applied consistently; greedy mode is selected when temperature is zero.
- Android JNI: Local frame scoping and explicit detach prevent thread leaks and reduce GC pressure during streaming.
- iOS xcframework: Building only required ggml backends reduces binary size and link time.
- **Dynamic framework linking**: Proper symbol resolution eliminates runtime symbol lookup overhead and prevents undefined symbol errors.

## Troubleshooting Guide
Common issues and resolutions:
- Missing llama.cpp submodule:
  - Symptom: CMake fails early with a fatal error.
  - Resolution: Initialize and update the submodule recursively before building.
- Android ABI mismatch:
  - Symptom: Runtime exception indicating libbonsai is unavailable.
  - Resolution: Ensure the correct ABI is built and packaged; emulator x86_64 may require a dedicated build.
- Callback crashes on Android:
  - Symptom: Crash or leak during streaming.
  - Resolution: Verify JNIEnv attachment, local frame usage, and proper detachment in the JNI callback path.
- iOS build failures:
  - Symptom: CMake or xcodebuild errors related to deployment target or SDK paths.
  - Resolution: Export the correct CMake path and ensure Xcode tools are available; verify architecture names and deployment target.
- **iOS static archive validation failures**:
  - Symptom: Build fails with "no static archives under build dir" or "missing required archive".
  - Resolution: Ensure `-DBUILD_SHARED_LIBS=OFF` is honored and all required archives (`libbonsai-bridge.a`, `libllama.a`, `libggml.a`, `libggml-base.a`, `libggml-cpu.a`, `libggml-metal.a`) are present.
- **iOS symbol resolution errors**:
  - Symptom: Undefined symbols or linker errors for `bonsai_*` or `llama_*` functions.
  - Resolution: Verify that the iOS framework uses `isStatic = false` in the framework configuration to enable proper `-force_load` linker options.
- Fork upgrade smoke test:
  - Symptom: Regression after enabling the fork.
  - Resolution: Follow the two-stage gate: validate stock path first, then build and run the same smoke test on both platforms before flipping the catalog.

**Section sources**
- [CMakeLists.txt:13-17](file://native/CMakeLists.txt#L13-L17)
- [LlamaNative.android.kt:8-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L8-L21)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [build-llama-xcframework.sh:65-78](file://native/ios/build-llama-xcframework.sh#L65-L78)
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

## Conclusion
The native build system centers on a single CMake configuration and a stable C ABI that decouples Kotlin from the underlying llama.cpp implementation. This design enables safe upgrades between stock and fork builds without touching Kotlin code. The Android JNI wrapper and iOS xcframework script provide platform-appropriate integration while preserving the same contract. The updated iOS build configuration now enforces stricter validation requirements and dynamic framework linking to ensure reliable symbol resolution and build consistency. Following the documented gates and practices ensures reliable builds and smooth transitions to new quantization formats and speculative decoding features.

## Appendices

### Adding a New Native Function
Steps:
- Extend `bonsai_bridge.h` with the new function signature under `extern "C"`.
- Implement the function in `bonsai_bridge.cpp`, adhering to the existing error-handling and memory ownership conventions.
- For Android:
  - Add a corresponding JNI function in `llama_jni.cpp`.
  - Register it in the native method table.
  - Declare the external function in `LlamaNative.android.kt` and expose it in `LlamaNative.kt`.
- For iOS:
  - No code changes are required beyond rebuilding; cinterop will pick up the new symbol from `bonsai_bridge.h`.
  - Expose it in `LlamaNative.ios.kt` via the generated bindings.

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [LlamaNative.android.kt:65-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L65-L81)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)

### Configuring Compiler Optimizations
- Android:
  - Optimization levels are typically controlled by Gradle and the NDK toolchain; the CMake file does not hard-code optimization flags.
  - Visibility is hidden for the Android shared library to reduce symbol exposure.
- iOS:
  - Release builds use the default optimization level for the Xcode generator; deployment target and architectures are set explicitly in the script.
  - **Dynamic framework linking** requires `isStatic = false` to enable proper linker options.

**Section sources**
- [CMakeLists.txt:39-44](file://native/CMakeLists.txt#L39-L44)
- [build-llama-xcframework.sh:37-52](file://native/ios/build-llama-xcframework.sh#L37-L52)
- [build.gradle.kts:22-38](file://shared/build.gradle.kts#L22-L38)

### Handling Platform Differences
- Android:
  - Uses JNI to translate between Kotlin types and C ABI.
  - Manages thread attachment and local frames for callbacks.
- iOS:
  - Uses cinterop to bind directly to the C ABI.
  - Manages memory via `memScoped` and explicit freeing of native-allocated strings.
  - **Requires dynamic framework linking** for proper symbol resolution and linker option support.

**Section sources**
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)

### llama.cpp Integration and Submodule Management
- Stock llama.cpp is vendored as a submodule pinned at a specific commit.
- The PrismML fork is documented but not yet enabled; enabling it requires changing the submodule pointer and rebuilding.
- The public C API remains compatible, so no Kotlin or bridge changes are necessary for the swap.

Upgrade gate:
- Stage 1: Ensure the stock-path smoke test passes.
- Stage 2: Build with the fork and run the same smoke test on both Android and iOS.
- Only after both stages pass should the model catalog be flipped to PQ2_0 files.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [CMakeLists.txt:11-17](file://native/CMakeLists.txt#L11-L17)
- [bonsai_bridge.h:1-6](file://native/bridge/bonsai_bridge.h#L1-L6)

### iOS Build Process Updates for Contributors
**Updated** Contributors must update their build processes to accommodate the new validation requirements and dynamic framework setup:

**Required Changes:**
1. **Ensure static library builds**: Verify that `-DBUILD_SHARED_LIBS=OFF` is properly set in CMake configurations.
2. **Disable code signing during build**: Use `-DCMAKE_XCODE_ATTRIBUTE_CODE_SIGNING_ALLOWED=NO` to prevent signing issues.
3. **Verify static archive discovery**: Ensure all required archives are discovered and validated during the build process.
4. **Update Kotlin framework configuration**: Set `isStatic = false` in the iOS framework configuration to enable proper linker options.
5. **Rebuild xcframework**: Run the iOS build script to regenerate the xcframework with proper validation.

**Validation Requirements:**
- All six required static archives must be present: `libbonsai-bridge.a`, `libllama.a`, `libggml.a`, `libggml-base.a`, `libggml-cpu.a`, `libggml-metal.a`.
- Dynamic framework linking must be enabled for proper symbol resolution.
- Code signing must be disabled during the build process.

**Section sources**
- [build-llama-xcframework.sh:42-56](file://native/ios/build-llama-xcframework.sh#L42-L56)
- [build-llama-xcframework.sh:65-78](file://native/ios/build-llama-xcframework.sh#L65-L78)
- [build.gradle.kts:22-38](file://shared/build.gradle.kts#L22-L38)