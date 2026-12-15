# Android JNI Build Setup

<cite>
**Referenced Files in This Document**
- [androidApp/build.gradle.kts](file://androidApp/build.gradle.kts)
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
- [native/CMakeLists.txt](file://native/CMakeLists.txt)
- [native/jni/llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [native/PIN.md](file://native/PIN.md)
- [shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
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
This document explains the Android native build setup for the application, focusing on how the Android Gradle Plugin integrates with CMake through `externalNativeBuild`, NDK configuration, and ABI targeting. It also documents the JNI layer implementation, memory management patterns, exception handling across the JNI boundary, thread safety considerations, Android-specific compilation flags, shared library naming and packaging, and practical guidance for adding new JNI functions, debugging native crashes, and optimizing incremental builds.

The project uses a narrow C ABI (`bonsai_*`) as the stability boundary between Kotlin and native code. The stock llama.cpp submodule is pinned and treated as a third-party dependency; enabling the PrismML fork requires only a rebuild because the public C API remains compatible.

## Project Structure
The native build is driven from the shared module using AGP’s classic `externalNativeBuild { cmake }` block, which points to a single source-of-truth CMake script. The Android application module consumes the shared module and packages resulting `.so` files into the APK.

```mermaid
graph TB
subgraph "Gradle Modules"
A["androidApp<br/>build.gradle.kts"]
B["shared<br/>build.gradle.kts"]
end
subgraph "Native Build"
C["native/CMakeLists.txt"]
D["native/bridge/bonsai_bridge.h"]
E["native/jni/llama_jni.cpp"]
F["llama.cpp (vendored submodule)"]
end
subgraph "Kotlin Layer"
G["LlamaNative.kt (expect)"]
H["LlamaNative.android.kt (actual)"]
I["LlamaLlmEngine.kt"]
end
A --> B
B --> C
C --> D
C --> E
C --> F
H --> E
G --> H
I --> H
```

**Diagram sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/jni/llama_jni.cpp:1-10](file://native/jni/llama_jni.cpp#L1-L10)
- [native/bridge/bonsai_bridge.h:1-12](file://native/bridge/bonsai_bridge.h#L1-L12)
- [shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt:29-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L29-L51)
- [shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt:38-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L81)

**Section sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [androidApp/build.gradle.kts:33-40](file://androidApp/build.gradle.kts#L33-L40)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

## Core Components
- **AGP integration**: The shared module configures `externalNativeBuild { cmake }` with CMake path, version, arguments, and ABI filters. The Android app module disables legacy packaging and sets Java/Kotlin targets.
- **CMake entry point**: `native/CMakeLists.txt` validates the vendored llama.cpp submodule, disables unused features, builds a static bridge library, and defines the Android SHARED library that wraps the C ABI.
- **JNI wrapper**: `llama_jni.cpp` registers native methods eagerly, bridges Kotlin calls to `bonsai_*` functions, manages JNIEnv lifecycles, and handles batch callbacks.
- **Stability boundary**: `bonsai_bridge.h` defines the stable C ABI used by both Android JNI and iOS cinterop.
- **Kotlin bridge**: `LlamaNative.kt` declares the expect contract; `LlamaNative.android.kt` provides the actual JNI-backed implementation.

**Section sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [native/CMakeLists.txt:19-44](file://native/CMakeLists.txt#L19-L44)
- [native/jni/llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [native/bridge/bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt:29-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L29-L51)
- [shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt:38-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L81)

## Architecture Overview
The runtime flow starts in Kotlin, crosses into JNI, then calls into the stable C ABI implemented by the bridge, which delegates to llama.cpp. Batch callbacks return UTF-8 strings back to Kotlin.

```mermaid
sequenceDiagram
participant App as "Android App"
participant Kotlin as "LlamaNative.android.kt"
participant JNI as "llama_jni.cpp"
participant Bridge as "bonsai_bridge.h"
participant Llama as "llama.cpp"
App->>Kotlin : load(path, nCtx, nGpuLayers, flashAttn, kvQ8)
Kotlin->>JNI : nativeLoad(...)
JNI->>Bridge : bonsai_load(...)
Bridge->>Llama : GGUF model init
Llama-->>Bridge : handle
Bridge-->>JNI : handle
JNI-->>Kotlin : handle
App->>Kotlin : generate(handle, prompt, params, onBatch)
Kotlin->>JNI : nativeGenerate(...)
JNI->>Bridge : bonsai_generate(..., batch_cb, user)
Bridge->>Llama : decode loop
Llama-->>JNI : batch_cb(utf8, len)
JNI->>Kotlin : callback.onBatch(bytes)
Kotlin-->>App : String batches
```

**Diagram sources**
- [shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [native/jni/llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [native/bridge/bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)

## Detailed Component Analysis

### AGP and CMake Integration
- The shared module enables `externalNativeBuild { cmake }` with:
  - CMake path pointing to `native/CMakeLists.txt`.
  - CMake version `3.22.1`.
  - Arguments `-DANDROID_STL=c++_static` and `-DBONSAI_ANDROID=ON`.
  - ABI filters `arm64-v8a` and `x86_64`.
- The Android app module:
  - Disables minification for release due to JNI and large data classes.
  - Uses modern packaging (`useLegacyPackaging = false`).
  - Sets Java/Kotlin target to JVM 17.

```mermaid
flowchart TD
Start(["Gradle sync"]) --> Shared["shared/build.gradle.kts<br/>externalNativeBuild { cmake }"]
Shared --> CMakePath["path = native/CMakeLists.txt"]
Shared --> Args["arguments: ANDROID_STL, BONSAI_ANDROID"]
Shared --> ABIs["abiFilters: arm64-v8a, x86_64"]
CMakePath --> Build["CMake generates build system"]
Args --> Build
ABIs --> Build
Build --> Output[".so per ABI"]
Output --> Package["APK packaging (jniLibs)"]
```

**Diagram sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [androidApp/build.gradle.kts:27-40](file://androidApp/build.gradle.kts#L27-L40)

**Section sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [androidApp/build.gradle.kts:27-40](file://androidApp/build.gradle.kts#L27-L40)

### CMake Configuration and ABI Targeting
- Validates the vendored llama.cpp submodule exists before building.
- Disables unnecessary components to reduce binary size and build time.
- Builds a static bridge library `bonsai-bridge` linking against `llama`.
- For Android, builds a shared library `bonsai` from `llama_jni.cpp`, links `bonsai-bridge` and `log`, and applies `-fvisibility=hidden`.

```mermaid
flowchart TD
Root["native/CMakeLists.txt"] --> Validate["Check llama.cpp submodule"]
Validate --> Flags["Disable LLAMA/GGML features"]
Flags --> Static["add_library(bonsai-bridge STATIC)"]
Static --> LinkStatic["target_link_libraries(bonsai-bridge PUBLIC llama)"]
LinkStatic --> Android{"ANDROID?"}
Android --> |Yes| Shared["add_library(bonsai SHARED)"]
Shared --> CompileOpts["compile_options: -fvisibility=hidden"]
Shared --> LinkShared["link: bonsai-bridge, log"]
```

**Diagram sources**
- [native/CMakeLists.txt:13-44](file://native/CMakeLists.txt#L13-L44)

**Section sources**
- [native/CMakeLists.txt:13-44](file://native/CMakeLists.txt#L13-L44)

### JNI Layer Implementation
Key responsibilities:
- Eager registration of native methods via `JNI_OnLoad`.
- Conversion of Kotlin arrays and strings to C-compatible buffers.
- Safe invocation of the `bonsai_*` C ABI.
- Thread-safe callback handling with proper `JNIEnv` acquisition and local reference scoping.

Memory management patterns:
- `GetStringUTFChars`/`ReleaseStringUTFChars` pairs are used consistently.
- Local references created inside loops are deleted promptly.
- Callbacks use `PushLocalFrame`/`PopLocalFrame` to bound local ref growth.
- Allocated strings from the bridge are freed via `bonsai_free_string`.

Exception handling:
- Errors are surfaced through `bonsai_last_error()` and returned to Kotlin as strings.
- JNI method signatures must match exactly; mismatches cause runtime failures during registration or invocation.

Thread safety:
- A global `JavaVM` pointer is stored at load time.
- Callbacks attach/detach threads when necessary and scope local refs safely.
- Generation runs synchronously on the calling thread; higher-level engine serializes access.

```mermaid
classDiagram
class GenCtx {
+env : JNIEnv*
+callback : jobject
}
class JNI_Llama {
+JNI_OnLoad(vm) int
+nativeLoad(env, path, n_ctx, n_gpu_layers, flash_attn, kv_q8) jlong
+nativeApplyTemplate(env, handle, roles, contents, add_gen_prompt) jstring
+nativeGenerate(env, handle, prompt, temp, top_p, top_k, min_p, presence, repeat_pen, repeat_last_n, max_tokens, stop_tags, callback) jint
+nativeCancel(env, handle) void
+nativeUnload(env, handle) void
+nativeLastError(env) jstring
-batch_cb(user, utf8, len) void
}
class BonsaiBridge {
+bonsai_load(...)
+bonsai_unload(...)
+bonsai_apply_template(...)
+bonsai_free_string(...)
+bonsai_generate(...)
+bonsai_cancel(...)
+bonsai_last_error()
}
JNI_Llama --> BonsaiBridge : "calls"
```

**Diagram sources**
- [native/jni/llama_jni.cpp:15-50](file://native/jni/llama_jni.cpp#L15-L50)
- [native/jni/llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [native/jni/llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [native/bridge/bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

**Section sources**
- [native/jni/llama_jni.cpp:15-50](file://native/jni/llama_jni.cpp#L15-L50)
- [native/jni/llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [native/jni/llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [native/bridge/bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

### Stability Boundary: bonsai_bridge.h
- Defines `bonsai_gen_params`, batch callback type, and all exported functions.
- Declares `extern "C"` linkage to ensure C ABI compatibility.
- Serves as the contract between Android JNI and iOS cinterop; changes here require coordinated updates.

```mermaid
erDiagram
GEN_PARAMS {
float temp
float top_p
int32 top_k
float min_p
float presence_penalty
float repeat_penalty
int32 repeat_last_n
int32 max_tokens
char** stop_tags
int32 stop_tag_count
}
CALLBACK {
void(*fn)(void*, const char*, int32)
}
API {
int64_t load(...)
void unload(...)
char* apply_template(...)
void free_string(...)
int32 generate(...)
void cancel(...)
const char* last_error()
}
GEN_PARAMS ||--o{ API : "used by"
CALLBACK ||--o{ API : "invoked by"
```

**Diagram sources**
- [native/bridge/bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

**Section sources**
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

### Kotlin Bridge and Engine Contract
- `LlamaNative.kt` defines the expect interface and `NativeGenParams`.
- `LlamaNative.android.kt` implements the actual JNI methods and converts Kotlin types to native parameters.
- `LlamaLlmEngine.kt` enforces a single inference dispatcher and mutex to serialize native context usage.

```mermaid
classDiagram
class LlamaNative_expect {
+load(...)
+applyTemplate(...)
+generate(...)
+cancel(...)
+unload(...)
+lastError()
}
class LlamaNative_android {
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
class LlamaLlmEngine {
-inferenceDispatcher
-loadMutex
-handle
+isLoaded
+load(...)
+generate(...)
+cancel(...)
+unload(...)
}
LlamaNative_android ..|> LlamaNative_expect : "actual"
LlamaLlmEngine --> LlamaNative_android : "uses"
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt:29-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L29-L51)
- [shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt:38-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L81)
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt:16-37](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L37)

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt:29-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L29-L51)
- [shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt:38-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L81)
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt:16-37](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L16-L37)

### Android-Specific Compilation Flags and Security Implications
- `-fvisibility=hidden` is applied to the Android SHARED library. This reduces symbol export surface, mitigating accidental symbol exposure and potential conflicts with other libraries.
- Combined with `c++_static` STL, it avoids dynamic STL collisions and ensures consistent runtime behavior across devices.

Security implications:
- Hidden visibility limits the exported symbols to those explicitly marked, reducing attack surface and symbol clashes.
- Static STL avoids multiple copies of the standard library in process space.

**Section sources**
- [native/CMakeLists.txt:39-44](file://native/CMakeLists.txt#L39-L44)
- [shared/build.gradle.kts:76-84](file://shared/build.gradle.kts#L76-L84)

### Shared Library Naming and Packaging
- CMake defines `add_library(bonsai SHARED ...)` producing `libbonsai.so`.
- AGP packages `.so` files under `jniLibs` into the APK. Modern packaging is enabled via `useLegacyPackaging = false`.
- ABI filters restrict outputs to `arm64-v8a` and `x86_64`.

Packaging flow:
- CMake produces per-ABI `.so` files.
- AGP scans `jniLibs` and includes them in the APK.
- At runtime, `System.loadLibrary("bonsai")` resolves the correct ABI variant.

**Section sources**
- [native/CMakeLists.txt:39-44](file://native/CMakeLists.txt#L39-L44)
- [shared/build.gradle.kts:76-84](file://shared/build.gradle.kts#L76-L84)
- [androidApp/build.gradle.kts:33-40](file://androidApp/build.gradle.kts#L33-L40)

### Adding New JNI Functions
To add a new function:
1. Extend `bonsai_bridge.h` with the new C function signature if needed.
2. Implement the function in the bridge layer.
3. Add a corresponding `nativeXxx` method declaration in `LlamaNative.android.kt`.
4. Register the method in `g_methods[]` in `llama_jni.cpp` with the exact signature descriptor.
5. Update `JNI_OnLoad` if you need to cache method IDs or class references.
6. Rebuild and verify via the Kotlin expect interface.

```mermaid
flowchart TD
A["Define C API in bonsai_bridge.h"] --> B["Implement in bridge layer"]
B --> C["Add external fun in LlamaNative.android.kt"]
C --> D["Register in g_methods[] with signature"]
D --> E["Update JNI_OnLoad if caching needed"]
E --> F["Rebuild and test"]
```

**Diagram sources**
- [native/bridge/bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)
- [native/jni/llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt:65-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L65-L81)

**Section sources**
- [native/bridge/bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)
- [native/jni/llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt:65-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L65-L81)

### Debugging Native Crashes with ndk-stack
- Capture a crash log from Logcat.
- Use `ndk-stack` with the unstripped `.so` to map stack traces to source lines.
- Ensure debug symbols are available during development builds; avoid stripping in debug configurations.
- Correlate logs with `bonsai_last_error()` output from Kotlin to identify failure points.

[No sources needed since this section provides general guidance]

### Optimizing Build Performance with Incremental Compilation
- Keep `externalNativeBuild` minimal and reuse CMake caches.
- Disable unused features in CMake to reduce compile units.
- Limit ABI filters to required architectures.
- Avoid unnecessary reconfiguration by keeping CMake arguments stable.
- Use Gradle parallel execution and daemon for faster iterations.

[No sources needed since this section provides general guidance]

## Dependency Analysis
The build depends on:
- AGP and Kotlin Multiplatform plugins.
- CMake 3.22.1.
- Vendored llama.cpp submodule.
- Static bridge library linking to llama.
- Android log library.

```mermaid
graph LR
Gradle["Gradle Scripts"] --> CMake["CMakeLists.txt"]
CMake --> Bridge["bonsai-bridge (STATIC)"]
Bridge --> Llama["llama (vendored)"]
CMake --> JNI["libbonsai (SHARED)"]
JNI --> Log["android log"]
Kotlin["Kotlin Bridge"] --> JNI
```

**Diagram sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [native/CMakeLists.txt:19-44](file://native/CMakeLists.txt#L19-L44)

**Section sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [native/CMakeLists.txt:19-44](file://native/CMakeLists.txt#L19-L44)

## Performance Considerations
- Serialization: The engine uses a single-threaded dispatcher to prevent concurrent decoding on the same native context.
- Batch coalescing: Native batches (~8 tokens / 25 ms) are further conflated on the Kotlin side for smooth UI frames.
- Binary size: Disabling LLAMA/GGML features and using hidden visibility reduces footprint.
- STL choice: Static STL avoids runtime conflicts and improves startup predictability.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Symbol conflicts:
  - Ensure `-fvisibility=hidden` is applied to the SHARED library.
  - Avoid exporting unnecessary symbols from the bridge.
- Memory leaks:
  - Always pair `GetStringUTFChars` with `ReleaseStringUTFChars`.
  - Delete local references created in loops.
  - Free allocated strings via `bonsai_free_string`.
- JNI signature mismatches:
  - Verify descriptors in `g_methods[]` match Kotlin `external` declarations.
- Thread safety:
  - Attach/detach threads in callbacks and scope local refs with `PushLocalFrame`/`PopLocalFrame`.
- Fork upgrade gate:
  - Validate stock-path smoke tests first, then rebuild with the fork and run the same tests on both platforms before flipping the catalog.

**Section sources**
- [native/CMakeLists.txt:39-44](file://native/CMakeLists.txt#L39-L44)
- [native/jni/llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

## Conclusion
The Android JNI build integrates cleanly with AGP through `externalNativeBuild`, using a single CMake script to manage dependencies, feature flags, and ABI targeting. The JNI layer provides a thin, safe wrapper around a stable C ABI, ensuring predictable memory management, robust error reporting, and thread-safe callbacks. With careful attention to symbol visibility, JNI signatures, and lifecycle management, the setup supports incremental builds, reliable packaging, and straightforward extension paths for new functionality.