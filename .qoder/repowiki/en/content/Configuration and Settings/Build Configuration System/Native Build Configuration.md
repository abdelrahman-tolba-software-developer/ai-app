# Native Build Configuration

<cite>
**Referenced Files in This Document**
- [native/CMakeLists.txt](file://native/CMakeLists.txt)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [native/bridge/bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [native/jni/llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [native/PIN.md](file://native/PIN.md)
- [native/ios/build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
- [shared/src/nativeInterop/cinterop/bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
- [androidApp/build.gradle.kts](file://androidApp/build.gradle.kts)
- [gradle.properties](file://gradle.properties)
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
This document explains the native C/C++ build configuration integrated with Gradle for Android and iOS. It focuses on:
- The single source of truth for native compilation: `native/CMakeLists.txt`.
- Integration of the vendored llama.cpp submodule and the bridge layer.
- Platform-specific targets for Android (JNI) and iOS (xcframework).
- The stable C ABI boundary defined by `bonsai_bridge.h` between Kotlin and native code.
- How to add new native functions, configure compiler flags, and handle platform-specific optimizations.
- Memory management, error handling, and debugging strategies across the language boundary.

The project treats llama.cpp as a third-party dependency pinned at a specific commit. The stock path is currently enabled; the PrismML fork is not yet enabled and requires a two-stage gate before switching model files.

**Section sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

## Project Structure
The native build is centered around one CMake file that drives both platforms through different entry points:
- Android: Gradle invokes CMake via the shared module’s `externalNativeBuild`.
- iOS: A shell script builds an xcframework containing static libraries consumed by Kotlin/Native.

```mermaid
graph TB
subgraph "Gradle"
Shared["shared/build.gradle.kts"]
AndroidApp["androidApp/build.gradle.kts"]
Props["gradle.properties"]
end
subgraph "Native"
CMake["native/CMakeLists.txt"]
BridgeH["native/bridge/bonsai_bridge.h"]
BridgeCpp["native/bridge/bonsai_bridge.cpp"]
JNI["native/jni/llama_jni.cpp"]
IOS["native/ios/build-llama-xcframework.sh"]
Def["shared/src/nativeInterop/cinterop/bonsai.def"]
end
subgraph "Submodule"
Llama["llama.cpp (vendored)"]
end
Shared --> CMake
AndroidApp --> Shared
Props --> Shared
CMake --> Llama
CMake --> BridgeCpp
CMake --> JNI
IOS --> CMake
IOS --> Llama
Shared --> Def
Def --> BridgeH
```

**Diagram sources**
- [shared/build.gradle.kts:66-93](file://shared/build.gradle.kts#L66-L93)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [shared/build.gradle.kts:66-93](file://shared/build.gradle.kts#L66-L93)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Core Components
- `native/CMakeLists.txt`: Single source of truth for building the bridge and platform targets. It pins llama.cpp options, adds the bridge static library, and conditionally builds the Android JNI target.
- `native/bridge/bonsai_bridge.h`: Stable C ABI boundary used by both Android JNI and iOS cinterop.
- `native/bridge/bonsai_bridge.cpp`: Implementation of the C ABI over llama.cpp, including session lifecycle, chat template rendering, generation loop, KV cache reuse, stop-tag handling, and thread-local error reporting.
- `native/jni/llama_jni.cpp`: Android-only thin JNI wrapper mapping Kotlin calls to the C ABI, including batch callback bridging and eager method registration.
- `native/ios/build-llama-xcframework.sh`: Builds device and simulator slices of llama.cpp + ggml backends and the bridge into static archives and an xcframework for Kotlin/Native linking.
- `shared/build.gradle.kts`: Configures Android externalNativeBuild (CMake) and iOS cinterop/linker options for the prebuilt static archive.
- `shared/src/nativeInterop/cinterop/bonsai.def`: Declares the cinterop header for Kotlin/Native consumption.
- `native/PIN.md`: Documents the pinned llama.cpp commits and the upgrade gate for enabling the PrismML fork.

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

## Architecture Overview
The system has three layers:
- Kotlin layer: Calls into native via JNI (Android) or cinterop (iOS).
- C ABI boundary: `bonsai_bridge.h` defines the stable contract.
- Native implementation: `bonsai_bridge.cpp` implements the contract over llama.cpp; Android adds a JNI wrapper.

```mermaid
graph TB
KotlinCommon["Kotlin commonMain<br/>com.bonsai.chat.bridge"]
KotlinAndroid["Kotlin androidMain<br/>JNI bindings"]
KotlinIOS["Kotlin iosMain<br/>cinterop bindings"]
JNI["native/jni/llama_jni.cpp"]
Bridge["native/bridge/bonsai_bridge.cpp"]
Header["native/bridge/bonsai_bridge.h"]
Llama["llama.cpp (vendored)"]
KotlinCommon --> KotlinAndroid
KotlinCommon --> KotlinIOS
KotlinAndroid --> JNI
KotlinIOS --> Header
JNI --> Header
JNI --> Bridge
Bridge --> Llama
```

**Diagram sources**
- [shared/build.gradle.kts:31-36](file://shared/build.gradle.kts#L31-L36)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

## Detailed Component Analysis

### CMake Build System (`native/CMakeLists.txt`)
Responsibilities:
- Enforces minimum CMake version and project language.
- Locates the vendored llama.cpp submodule and fails fast if missing.
- Disables unnecessary llama.cpp components to minimize binary size and build time.
- Enables GGML Metal backend for iOS when built via the iOS script.
- Adds the bridge static library and links it against llama.
- Conditionally builds the Android SHARED JNI target with hidden visibility.

Key behaviors:
- Submodule validation ensures reproducible builds.
- Target features set C++17 for the bridge.
- Android target links against log and hides symbols for smaller binaries.

```mermaid
flowchart TD
Start(["Configure native build"]) --> CheckSubmodule{"llama.cpp present?"}
CheckSubmodule --> |No| Fail["Fail: initialize submodule"]
CheckSubmodule --> |Yes| SetOptions["Set llama/ggml options"]
SetOptions --> AddBridge["Add bonsai-bridge static lib"]
AddBridge --> LinkLLaMA["Link against llama"]
LinkLLaMA --> IsAndroid{"ANDROID defined?"}
IsAndroid --> |Yes| AddJNI["Add bonsai SHARED JNI target"]
IsAndroid --> |No| End(["Done"])
AddJNI --> End
```

**Diagram sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

### Stable C ABI Boundary (`bonsai_bridge.h`)
Purpose:
- Defines the narrow C ABI used by both Android JNI and iOS cinterop.
- Exposes session lifecycle, chat template rendering, synchronous generation, cancellation, and last-error access.
- Uses simple, portable types and NUL-terminated UTF-8 strings.

Contract highlights:
- `bonsai_load` returns a session handle or 0 on failure.
- `bonsai_apply_template` returns a malloc’ed string freed via `bonsai_free_string`.
- `bonsai_generate` returns token count or -1 on error, emits batches via callback.
- Thread-local last error message is always available.

```mermaid
classDiagram
class BonsaiABI {
+int64_t bonsai_load(model_path, n_ctx, n_gpu_layers, flash_attn, kv_q8)
+void bonsai_unload(handle)
+char* bonsai_apply_template(handle, roles, contents, n, add_gen_prompt)
+void bonsai_free_string(s)
+int32_t bonsai_generate(handle, prompt, params, on_batch, user)
+void bonsai_cancel(handle)
+const char* bonsai_last_error()
}
class GenParams {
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
class BatchCallback {
+void(*bonsai_batch_cb)(user, utf8, len)
}
BonsaiABI --> GenParams : "uses"
BonsaiABI --> BatchCallback : "emits"
```

**Diagram sources**
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

### Bridge Implementation (`bonsai_bridge.cpp`)
Responsibilities:
- Implements all functions declared in the C ABI.
- Manages session state, including model, context, vocabulary, cancel flag, mutex, and exact KV prefix tokens.
- Renders chat templates using llama.cpp’s embedded template with a ChatML fallback.
- Tokenizes prompts, enforces context window limits, and performs prefix KV reuse.
- Runs a sampler chain supporting temperature, top-k, top-p, min-p, penalties, and greedy mode.
- Emits complete UTF-8 batches approximately every ~8 tokens or 25 ms.
- Handles stop tags and EOG tokens, and exposes thread-local errors.

Memory and safety:
- Strings returned from `bonsai_apply_template` are allocated with `malloc` and must be freed via `bonsai_free_string`.
- Session destructor frees llama context and model.
- Cancel flag is atomic and checked during prefill and decode loops.

```mermaid
sequenceDiagram
participant Caller as "Caller (JNI / cinterop)"
participant Bridge as "bonsai_bridge.cpp"
participant LLaMA as "llama.cpp"
Caller->>Bridge : bonsai_load(model_path, n_ctx, ...)
Bridge->>LLaMA : llama_model_load_from_file(...)
Bridge->>LLaMA : llama_init_from_model(..., n_ctx ladder)
Bridge-->>Caller : handle (>0) or 0
Caller->>Bridge : bonsai_generate(handle, prompt, params, on_batch, user)
Bridge->>LLaMA : tokenize(prompt)
Bridge->>Bridge : check KV prefix reuse
loop until done or max_tokens
Bridge->>LLaMA : sample()
Bridge->>LLaMA : decode(batch)
Bridge->>Bridge : append piece, check stop tag
Bridge->>Caller : on_batch(utf8, len)
end
Bridge-->>Caller : generated count or -1
```

**Diagram sources**
- [native/bridge/bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)

**Section sources**
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

### Android JNI Wrapper (`llama_jni.cpp`)
Responsibilities:
- Maps Kotlin methods to the C ABI.
- Registers native methods eagerly in `JNI_OnLoad` against `com.bonsai.chat.bridge.LlamaNative`.
- Bridges batch callbacks to Kotlin by attaching/detaching threads and managing local references.
- Converts Kotlin arrays and strings to C-compatible buffers and vice versa.

Thread-safety:
- Each JNI call obtains a JNIEnv for the current thread and scopes local references safely.
- Callbacks detach threads when they attached them.

```mermaid
sequenceDiagram
participant Kotlin as "Kotlin androidMain"
participant JNI as "llama_jni.cpp"
participant Bridge as "bonsai_bridge.cpp"
Kotlin->>JNI : nativeLoad(path, n_ctx, ...)
JNI->>Bridge : bonsai_load(...)
Bridge-->>JNI : handle
JNI-->>Kotlin : handle
Kotlin->>JNI : nativeGenerate(handle, prompt, params, stopTags, callback)
JNI->>Bridge : bonsai_generate(handle, prompt, &params, batch_cb, &ctx)
loop batches
Bridge->>JNI : batch_cb(user, utf8, len)
JNI->>Kotlin : callback.onBatch(byte[])
end
JNI-->>Kotlin : generated count
```

**Diagram sources**
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/bridge/bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

**Section sources**
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

### iOS Build Script (`build-llama-xcframework.sh`)
Responsibilities:
- Builds llama.cpp and ggml backends for device and simulator architectures.
- Builds the bridge static library per architecture.
- Combines slices into fat archives and creates an xcframework.
- Copies the device slice to `native/ios/prebuilt/libbonsai-bridge.a` for Kotlin/Native linking.

Platform specifics:
- Uses Xcode generator and sets deployment target.
- Enables GGML Metal backend for GPU acceleration on iOS.
- Reuses the same variables and options as the Android CMake file where applicable.

```mermaid
flowchart TD
Start(["Run iOS script"]) --> ForArch{"For each arch"}
ForArch --> ConfigureLLaMA["Configure llama.cpp (Xcode)"]
ConfigureLLaMA --> ConfigureBridge["Configure parent CMake for bridge"]
ConfigureBridge --> BuildBridge["Build bonsai-bridge"]
BuildBridge --> CollectLibs["Collect .a libs"]
CollectLibs --> NextArch{"More archs?"}
NextArch --> |Yes| ForArch
NextArch --> |No| Combine["Combine slices per platform"]
Combine --> XCW["Create xcframework"]
XCW --> CopyDevice["Copy device slice to prebuilt"]
CopyDevice --> End(["Done"])
```

**Diagram sources**
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

**Section sources**
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

### Gradle Integration Points
Android:
- `shared/build.gradle.kts` configures `externalNativeBuild { cmake }`, passes `-DANDROID_STL=c++_static` and `-DBONSAI_ANDROID=ON`, filters ABIs, and points to `native/CMakeLists.txt`.
- `androidApp/build.gradle.kts` depends on `projects.shared` and disables minification for the release build type due to JNI and data classes.

iOS:
- `shared/build.gradle.kts` enables cinterop for `bonsai_bridge.h`, sets package name, includes headers, and force-loads the prebuilt static archive into the framework.
- `shared/src/nativeInterop/cinterop/bonsai.def` declares the header and package for Kotlin/Native.

```mermaid
graph LR
Gradle["Gradle"] --> SharedKTS["shared/build.gradle.kts"]
SharedKTS --> CMakePath["native/CMakeLists.txt"]
SharedKTS --> CInterop["cinterop/bonsai.def"]
SharedKTS --> LinkOpts["linkerOpts force_load libbonsai-bridge.a"]
AndroidApp["androidApp/build.gradle.kts"] --> SharedKTS
```

**Diagram sources**
- [shared/build.gradle.kts:66-93](file://shared/build.gradle.kts#L66-L93)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [androidApp/build.gradle.kts:54-59](file://androidApp/build.gradle.kts#L54-L59)

**Section sources**
- [shared/build.gradle.kts:66-93](file://shared/build.gradle.kts#L66-L93)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [androidApp/build.gradle.kts:54-59](file://androidApp/build.gradle.kts#L54-L59)

## Dependency Analysis
- CMake depends on the vendored llama.cpp submodule and produces:
  - `libbonsai-bridge.a` (static bridge).
  - On Android: `libbonsai.so` (SHARED JNI target) linked against the bridge and log.
- iOS script builds static archives for device and simulator and packages them into an xcframework.
- Kotlin/Native consumes the header via cinterop and links the prebuilt static archive.
- Android Gradle plugin invokes CMake to build the JNI target.

```mermaid
graph TB
CMake["native/CMakeLists.txt"] --> LLaMA["llama.cpp"]
CMake --> BridgeStatic["libbonsai-bridge.a"]
CMake --> JNIShared["libbonsai.so (Android)"]
IOS["build-llama-xcframework.sh"] --> BridgeStatic
IOS --> XCW["BonsaiNative.xcframework"]
SharedKTS["shared/build.gradle.kts"] --> CMake
SharedKTS --> XCW
SharedKTS --> CInterop["cinterop/bonsai.def"]
```

**Diagram sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/build.gradle.kts:66-93](file://shared/build.gradle.kts#L66-L93)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/build.gradle.kts:66-93](file://shared/build.gradle.kts#L66-L93)

## Performance Considerations
- llama.cpp options disable tests, examples, server, and OpenMP to reduce build time and binary size.
- GGML Metal is enabled for iOS to leverage GPU acceleration.
- Context allocation uses a ladder strategy to maximize success under memory pressure.
- Generation batching flushes complete UTF-8 text approximately every ~8 tokens or 25 ms to balance latency and throughput.
- Prompt prefill chunks are limited to 512 tokens per decode call to avoid large allocations.
- Sampler chain supports temperature-based sampling or greedy decoding depending on parameters.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Missing llama.cpp submodule:
  - Symptom: CMake fails early indicating the submodule is missing.
  - Resolution: Initialize and update the submodule recursively before building.
- Model load failures:
  - Symptom: `bonsai_load` returns 0 and `bonsai_last_error` reports failure.
  - Resolution: Verify model path and permissions; ensure sufficient memory for context allocation.
- Context too small:
  - Symptom: Generation fails with prompt longer than context window.
  - Resolution: Increase `n_ctx` or shorten prompts; the ladder will try smaller contexts automatically.
- Stop tag partial emission:
  - Symptom: Partial stop tag text may appear in the last batch.
  - Resolution: Trim accumulated text at the delimiter in Kotlin; do not modify the C++ behavior.
- JNI callback crashes:
  - Symptom: Crash when invoking Kotlin callback from native.
  - Resolution: Ensure proper JNIEnv attachment/detachment and local reference scoping in the JNI wrapper.
- iOS build failures:
  - Symptom: Script errors due to missing tools or SDK paths.
  - Resolution: Install Xcode and ensure CMake is available; adjust PATH if necessary.

**Section sources**
- [native/CMakeLists.txt:13-17](file://native/CMakeLists.txt#L13-L17)
- [native/bridge/bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [native/bridge/bonsai_bridge.cpp:242-245](file://native/bridge/bonsai_bridge.cpp#L242-L245)
- [native/bridge/bonsai_bridge.cpp:339-341](file://native/bridge/bonsai_bridge.cpp#L339-L341)
- [native/jni/llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [native/ios/build-llama-xcframework.sh:1-11](file://native/ios/build-llama-xcframework.sh#L1-L11)

## Conclusion
The native build is intentionally minimal and focused:
- One CMake file governs both Android and iOS builds.
- A narrow C ABI isolates Kotlin from llama.cpp internals, enabling safe upgrades between stock and fork builds without Kotlin changes.
- Platform-specific integration points are clearly separated: Gradle for Android, shell script for iOS.
- Memory ownership and error propagation are explicit across the boundary, making debugging and maintenance predictable.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Adding a New Native Function
Steps:
- Declare the function in `bonsai_bridge.h` with simple C types and clear ownership semantics for strings and handles.
- Implement the function in `bonsai_bridge.cpp`, following existing patterns for error handling, session locking, and memory management.
- For Android:
  - Add a corresponding JNI method in `llama_jni.cpp`.
  - Register the method in `JNI_OnLoad` with the correct signature.
- For iOS:
  - No Kotlin changes are required if the C ABI remains stable; cinterop will pick up the new declaration.

**Section sources**
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)

### Configuring Compiler Flags
- C++ standard:
  - Set via `target_compile_features` for the bridge target.
- Android:
  - Hidden symbol visibility reduces binary size.
  - STL is statically linked via Gradle arguments.
- iOS:
  - Metal backend enabled via the build script.
  - Deployment target and architectures controlled by environment variables.

**Section sources**
- [native/CMakeLists.txt:36-44](file://native/CMakeLists.txt#L36-L44)
- [shared/build.gradle.kts:76-83](file://shared/build.gradle.kts#L76-L83)
- [native/ios/build-llama-xcframework.sh:19-44](file://native/ios/build-llama-xcframework.sh#L19-L44)

### Handling Platform-Specific Optimizations
- Android:
  - Use `-fvisibility=hidden` to reduce exported symbols.
  - Keep JNI wrappers thin to minimize overhead.
- iOS:
  - Enable GGML Metal for GPU acceleration.
  - Build separate device and simulator slices and combine into an xcframework.

**Section sources**
- [native/CMakeLists.txt:42-44](file://native/CMakeLists.txt#L42-L44)
- [native/ios/build-llama-xcframework.sh:37-59](file://native/ios/build-llama-xcframework.sh#L37-L59)

### Memory Management Across the Language Boundary
- Ownership rules:
  - `bonsai_apply_template` returns a `malloc`’ed string; callers must free via `bonsai_free_string`.
  - Session handles are opaque pointers; lifetime managed by `bonsai_load`/`bonsai_unload`.
- JNI considerations:
  - Local references must be scoped and released promptly.
  - Threads calling back into Kotlin must attach/detach correctly.

**Section sources**
- [native/bridge/bonsai_bridge.h:38-43](file://native/bridge/bonsai_bridge.h#L38-L43)
- [native/bridge/bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [native/jni/llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)

### Error Handling Protocols
- Last error:
  - Thread-local string accessible via `bonsai_last_error`; never NULL.
- Return codes:
  - Load returns 0 on failure; generate returns -1 on error.
- Validation:
  - Null checks for handles, parameters, and callbacks.
  - Context window checks before decoding.

**Section sources**
- [native/bridge/bonsai_bridge.h:55-56](file://native/bridge/bonsai_bridge.h#L55-L56)
- [native/bridge/bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)
- [native/bridge/bonsai_bridge.cpp:210-245](file://native/bridge/bonsai_bridge.cpp#L210-L245)

### Debugging Native Code from Kotlin Applications
- Android:
  - Use LLDB with the APK and attach to the process.
  - Inspect JNI logs and thread states; verify JNIEnv attachment in callbacks.
- iOS:
  - Use Xcode debugger with the app and breakpoints in the bridge.
  - Confirm the xcframework contains the expected slices and headers.

[No sources needed since this section provides general guidance]

### Fork Upgrade Gate
- Current state:
  - Stock llama.cpp is pinned and enabled.
- Required steps:
  - Ensure stock-path smoke test passes.
  - Build with the fork and run the same smoke test on Android and iOS.
  - Only after both pass, flip the catalog to PQ2_0 files.

**Section sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)