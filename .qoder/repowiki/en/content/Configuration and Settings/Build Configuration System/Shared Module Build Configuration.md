# Shared Module Build Configuration

<cite>
**Referenced Files in This Document**
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)
- [shared/src/nativeInterop/cinterop/bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
- [native/CMakeLists.txt](file://native/CMakeLists.txt)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [native/bridge/bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [native/jni/llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [native/PIN.md](file://native/PIN.md)
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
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
This document explains the build configuration for the shared Kotlin Multiplatform module that powers the app’s AI chat features. It covers:
- KMP plugin and target setup in `shared/build.gradle.kts`
- Source set organization across `commonMain`, `androidMain`, and `iosMain`
- Native interop via cinterop and the `bonsai.def` definition file
- C/C++ integration with llama.cpp through a narrow bridge layer
- Platform-specific compilation flags, resource handling, and testing configuration
- Guidance for adding targets, configuring native flags, and managing cross-platform dependencies

The MVP loads Ternary-Bonsai Q2_0 GGUF files using stock llama.cpp. The PrismML fork is not yet enabled; enabling it requires only a submodule pointer swap plus rebuild because the public C API remains stable.

## Project Structure
The shared module is organized by platform source sets and a native interop layer:
- `shared/src/commonMain`: platform-independent logic, including the dependency graph and engine orchestration
- `shared/src/androidMain`: Android-specific platform behavior and JNI bridge wiring
- `shared/src/iosMain`: iOS-specific platform behavior and cinterop usage
- `shared/src/nativeInterop/cinterop/bonsai.def`: cinterop definition mapping C headers to Kotlin
- `native/`: C/C++ sources, CMake build, JNI wrapper, and iOS prebuilt script

```mermaid
graph TB
subgraph "Shared Module"
common["commonMain<br/>Kotlin multiplatform code"]
android["androidMain<br/>Android platform code"]
ios["iosMain<br/>iOS platform code"]
cinterop["cinterop<br/>bonsai.def"]
end
subgraph "Native Layer"
bridge_h["bonsai_bridge.h<br/>C ABI"]
bridge_cpp["bonsai_bridge.cpp<br/>Bridge implementation"]
jni["llama_jni.cpp<br/>Android JNI wrapper"]
cmake["CMakeLists.txt<br/>Build rules"]
end
common --> cinterop
ios --> cinterop
android --> jni
jni --> bridge_h
bridge_cpp --> bridge_h
cmake --> bridge_cpp
cmake --> jni
```

**Diagram sources**
- [shared/build.gradle.kts:11-36](file://shared/build.gradle.kts#L11-L36)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

**Section sources**
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)

## Core Components
Key build-time components in the shared module:
- KMP plugins and targets: Kotlin Multiplatform, Android Library, Compose Multiplatform, Compose Compiler, Kotlin Serialization
- Target definitions:
  - `androidTarget` with JVM 17
  - iOS targets `iosArm64` and `iosSimulatorArm64` producing static frameworks named `Shared`
- cinterop configuration per iOS target:
  - Definition file `src/nativeInterop/cinterop/bonsai.def`
  - Package `com.bonsai.chat.cinterop`
  - Include directory `native/bridge`
- Source set dependencies:
  - `commonMain`: Compose runtime/foundation/ui/material3/resources, coroutines core, serialization JSON, datetime, Okio, Ktor client core
  - `commonTest`: kotlin-test, coroutines test, Okio fake filesystem
  - `androidMain`: Ktor client okhttp, coroutines Android
  - `iosMain`: Ktor client darwin
- Android external native build:
  - CMake path `native/CMakeLists.txt`, version 3.22.1
  - Arguments `-DANDROID_STL=c++_static`, `-DBONSAI_ANDROID=ON`
  - ABI filters `arm64-v8a`, `x86_64`

```mermaid
flowchart TD
Start(["Gradle configure"]) --> Targets["Configure KMP targets<br/>androidTarget + ios targets"]
Targets --> CInterop["Create cinterop 'bonsai'<br/>defFile + includeDirs + packageName"]
Targets --> Framework["Configure iOS framework<br/>baseName='Shared', isStatic=true"]
Framework --> Linker["Add linkerOpts force_load libbonsai-bridge.a"]
Targets --> SourceSets["Resolve source sets<br/>commonMain / androidMain / iosMain"]
SourceSets --> Deps["Apply dependencies from libs.versions.toml"]
Targets --> AndroidNdk["AGP externalNativeBuild<br/>CMakeLists.txt + args + abiFilters"]
Deps --> End(["Build artifacts ready"])
AndroidNdk --> End
Linker --> End
```

**Diagram sources**
- [shared/build.gradle.kts:11-36](file://shared/build.gradle.kts#L11-L36)
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [gradle/libs.versions.toml:23-57](file://gradle/libs.versions.toml#L23-L57)

**Section sources**
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)

## Architecture Overview
The shared module exposes a stable C ABI over llama.cpp via `bonsai_bridge.h`. On Android, a JNI wrapper calls into this ABI. On iOS, Kotlin/Native uses cinterop to call directly into the same ABI. The bridge encapsulates model loading, context management, tokenization, sampling, KV cache reuse, stop-tag detection, and batched UTF-8 callbacks.

```mermaid
sequenceDiagram
participant App as "App Graph (Kotlin)"
participant Bridge as "bonsai_bridge.*"
participant Llama as "llama.cpp"
participant Android as "JNI Wrapper"
participant iOS as "cinterop"
App->>Bridge : "bonsai_load(model_path, n_ctx, ...)"
Bridge->>Llama : "llama_model_load_from_file(...)"
Llama-->>Bridge : "model handle"
Bridge-->>App : "session handle"
App->>Bridge : "bonsai_generate(handle, prompt, params, on_batch)"
Bridge->>Llama : "tokenize + decode + sample"
Llama-->>Bridge : "tokens"
Bridge-->>App : "on_batch(utf8 bytes)"
Note over Android, iOS : "Android uses JNI wrapper around bonsai_*<br/>iOS uses cinterop against bonsai_bridge.h"
```

**Diagram sources**
- [native/bridge/bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [native/bridge/bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)
- [native/jni/llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

## Detailed Component Analysis

### KMP Plugin and Target Configuration
- Plugins applied: Kotlin Multiplatform, Android Library, Compose Multiplatform, Compose Compiler, Kotlin Serialization
- Android target configured with JVM 17
- iOS targets:
  - `iosArm64()` and `iosSimulatorArm64()`
  - Static framework `Shared`
  - `linkerOpts("-force_load", "native/ios/prebuilt/libbonsai-bridge.a")`
  - cinterop `bonsai` created per iOS target with def file and include dirs

```mermaid
classDiagram
class GradleConfig {
+plugins()
+kotlinTargets()
+sourceSets()
+androidDsl()
}
class IosTarget {
+binaries.framework()
+compilations.main.cinterops.create("bonsai")
}
class AndroidTarget {
+compilerOptions.jvmTarget
+externalNativeBuild.cmake
}
GradleConfig --> IosTarget : "configures"
GradleConfig --> AndroidTarget : "configures"
```

**Diagram sources**
- [shared/build.gradle.kts:3-9](file://shared/build.gradle.kts#L3-L9)
- [shared/build.gradle.kts:11-36](file://shared/build.gradle.kts#L11-L36)
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)

**Section sources**
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)

### Source Set Organization and Dependencies
- `commonMain`: UI and engine logic, coroutines, serialization, networking core
- `commonTest`: unit tests and test utilities
- `androidMain`: Android network stack and coroutine dispatcher
- `iosMain`: Darwin-based networking
- Dependency versions centralized in `libs.versions.toml`

```mermaid
graph LR
common["commonMain"] --> deps_common["Compose, Coroutines, Serialization,<br/>Okio, Ktor Core"]
android["androidMain"] --> deps_android["Ktor OkHttp, Coroutines Android"]
ios["iosMain"] --> deps_ios["Ktor Darwin"]
test["commonTest"] --> deps_test["kotlin-test, Coroutines Test,<br/>Okio FakeFileSystem"]
```

**Diagram sources**
- [shared/build.gradle.kts:38-63](file://shared/build.gradle.kts#L38-L63)
- [gradle/libs.versions.toml:23-57](file://gradle/libs.versions.toml#L23-L57)

**Section sources**
- [shared/build.gradle.kts:38-63](file://shared/build.gradle.kts#L38-L63)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)

### Native Interop and bonsai.def
- cinterop package `com.bonsai.chat.cinterop` generated from `bonsai_bridge.h`
- Include directory points to `native/bridge`
- Static library linking is handled at the framework level via `linkerOpts`; cinterop klib only needs the header

```mermaid
flowchart TD
Def["bonsai.def<br/>package + headers"] --> Gen["Kotlin/Native cinterop generator"]
Gen --> Klib["Generated klib<br/>com.bonsai.chat.cinterop"]
Klib --> IOS["iOS targets use cinterop"]
Def --> Include["includeDirs = native/bridge"]
Include --> Header["bonsai_bridge.h"]
```

**Diagram sources**
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [shared/build.gradle.kts:31-35](file://shared/build.gradle.kts#L31-L35)

**Section sources**
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [shared/build.gradle.kts:31-35](file://shared/build.gradle.kts#L31-L35)

### C/C++ Integration and Bridge Layer
- `bonsai_bridge.h` defines a narrow C ABI over llama.cpp used by both Android JNI and iOS cinterop
- `bonsai_bridge.cpp` implements session lifecycle, template application, generation loop, KV cache reuse, stop tags, and error reporting
- `llama_jni.cpp` registers JNI methods eagerly and bridges Java types to the C ABI
- `CMakeLists.txt` builds:
  - Static library `bonsai-bridge` linked against `llama`
  - Android shared library `bonsai` wrapping JNI entry points
  - Compile options and feature flags for llama.cpp and ggml backends

```mermaid
classDiagram
class BonsaiBridgeH {
+typedef bonsai_gen_params
+typedef bonsai_batch_cb
+bonsai_load(...)
+bonsai_unload(...)
+bonsai_apply_template(...)
+bonsai_free_string(...)
+bonsai_generate(...)
+bonsai_cancel(...)
+bonsai_last_error()
}
class BonsaiBridgeCpp {
+Session
+apply_chat_template(...)
+contains_stop_tag(...)
+bonsai_load(...)
+bonsai_generate(...)
}
class LlmaJni {
+batch_cb(...)
+native_load(...)
+native_apply_template(...)
+native_generate(...)
+native_cancel(...)
+native_unload(...)
+native_last_error(...)
}
BonsaiBridgeCpp --> BonsaiBridgeH : "implements"
LlmaJni --> BonsaiBridgeH : "calls"
```

**Diagram sources**
- [native/bridge/bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [native/bridge/bonsai_bridge.cpp:37-359](file://native/bridge/bonsai_bridge.cpp#L37-L359)
- [native/jni/llama_jni.cpp:15-149](file://native/jni/llama_jni.cpp#L15-L149)

**Section sources**
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

### Platform-Specific Compilation Options and Resource Processing
- Android:
  - CMake arguments: `-DANDROID_STL=c++_static`, `-DBONSAI_ANDROID=ON`
  - ABI filters: `arm64-v8a`, `x86_64`
  - CMake version pinned to 3.22.1
- iOS:
  - Static framework `Shared`
  - Force-load prebuilt static library `libbonsai-bridge.a`
  - cinterop includes `native/bridge`
- Resources:
  - Compose resources are included via `compose.components.resources` in `commonMain`
  - Model files are managed at runtime via Okio FileSystem and platform paths exposed by `AppGraph`

```mermaid
flowchart TD
AndroidCfg["Android CMake args<br/>STL + BONSAI_ANDROID<br/>ABI filters"] --> BuildAndroid["Build libbonsai.so"]
IosCfg["iOS framework + linkerOpts<br/>+ cinterop includeDirs"] --> BuildIos["Build Shared framework"]
CommonRes["Compose resources<br/>commonMain"] --> Artifacts["Shared module artifacts"]
RuntimeFs["Okio FileSystem + platformRootDir"] --> Models["Model files at runtime"]
```

**Diagram sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [shared/build.gradle.kts:18-36](file://shared/build.gradle.kts#L18-L36)
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt:34-36](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L34-L36)

**Section sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [shared/build.gradle.kts:18-36](file://shared/build.gradle.kts#L18-L36)
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt:34-36](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L34-L36)

### Testing Configuration
- `commonTest` dependencies:
  - `kotlin-test`
  - `kotlinx-coroutines-test`
  - `okio-fakefilesystem`
- Tests can run on the JVM host without requiring native binaries

```mermaid
flowchart TD
TestDeps["commonTest dependencies"] --> JvmHost["Run on JVM host"]
JvmHost --> UnitTests["Unit tests for common logic"]
```

**Diagram sources**
- [shared/build.gradle.kts:51-55](file://shared/build.gradle.kts#L51-L55)

**Section sources**
- [shared/build.gradle.kts:51-55](file://shared/build.gradle.kts#L51-L55)

### Adding New Platform Targets
To add a new KMP target:
- Add the target under `kotlin {}` block alongside existing iOS targets
- If the target requires native interop:
  - Create a cinterop entry with `defFile` and `includeDirs`
  - Ensure any required static libraries are force-loaded via `linkerOpts`
- If the target needs platform-specific dependencies:
  - Add them under the corresponding source set (`newTargetMain.dependencies`)
- For Android or iOS, ensure external native build or prebuilt artifacts exist

```mermaid
flowchart TD
Start(["Add target"]) --> Define["Define target in kotlin {}"]
Define --> Interop{"Needs native interop?"}
Interop --> |Yes| CInterop["Create cinterop entry<br/>defFile + includeDirs"]
Interop --> |No| Skip["Skip cinterop"]
CInterop --> Libs["Ensure static libs available<br/>and linkerOpts configured"]
Define --> Deps["Add platform dependencies<br/>under newTargetMain"]
Libs --> Done(["Target ready"])
Deps --> Done
Skip --> Done
```

[No sources needed since this diagram shows conceptual workflow, not actual code structure]

### Configuring Native Compilation Flags
- Android:
  - Modify `externalNativeBuild.cmake.arguments` in `shared/build.gradle.kts`
  - Adjust `abiFilters` for supported ABIs
- iOS:
  - Update `linkerOpts` to include additional static libraries if needed
  - Extend `includeDirs` for new headers
- CMake:
  - Toggle llama.cpp/ggml options in `native/CMakeLists.txt`
  - Add compile options or link libraries to `bonsai-bridge` or `bonsai`

```mermaid
flowchart TD
AndroidArgs["Android CMake args"] --> Ndk["NDK build"]
IosLinker["iOS linkerOpts"] --> XCFramework["XCFramework packaging"]
CMakeFlags["CMakeLists.txt flags"] --> NativeLibs["Native libraries"]
Ndk --> Artifacts["Android artifacts"]
XCFramework --> Artifacts
NativeLibs --> Artifacts
```

**Diagram sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [shared/build.gradle.kts:18-36](file://shared/build.gradle.kts#L18-L36)
- [native/CMakeLists.txt:19-44](file://native/CMakeLists.txt#L19-L44)

**Section sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [shared/build.gradle.kts:18-36](file://shared/build.gradle.kts#L18-L36)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

### Managing Cross-Platform Dependencies
- Centralize versions and modules in `gradle/libs.versions.toml`
- Reference libraries via `libs.<name>` in `shared/build.gradle.kts`
- Split platform-specific dependencies by source set:
  - `commonMain`: shared libraries
  - `androidMain`: Android-only libraries
  - `iosMain`: iOS-only libraries
  - `commonTest`: test-only libraries

```mermaid
graph TB
Toml["libs.versions.toml"] --> Versions["Versions catalog"]
Toml --> Libraries["Libraries catalog"]
Toml --> Plugins["Plugins catalog"]
Gradle["shared/build.gradle.kts"] --> UseLibs["Use libs.* in source sets"]
UseLibs --> Common["commonMain"]
UseLibs --> Android["androidMain"]
UseLibs --> Ios["iosMain"]
UseLibs --> Test["commonTest"]
```

**Diagram sources**
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [shared/build.gradle.kts:38-63](file://shared/build.gradle.kts#L38-L63)

**Section sources**
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [shared/build.gradle.kts:38-63](file://shared/build.gradle.kts#L38-L63)

### Platform-Specific Behavior via expect/actual
- `AppGraph.kt` declares `expect` functions for GPU layers and quantized KV cache
- `AppGraph.android.kt` and `AppGraph.ios.kt` provide `actual` implementations
- These control inference settings such as Metal offloading and KV cache quantization

```mermaid
classDiagram
class AppGraphCommon {
+expect platformGpuLayers() Int
+expect platformQuantizedKv() Boolean
}
class AppGraphAndroid {
+actual platformGpuLayers() Int = 0
+actual platformQuantizedKv() Boolean = false
}
class AppGraphIos {
+actual platformGpuLayers() Int = 99
+actual platformQuantizedKv() Boolean = true
}
AppGraphCommon <|-- AppGraphAndroid : "actual"
AppGraphCommon <|-- AppGraphIos : "actual"
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt:151-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L151-L156)
- [shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt:151-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L151-L156)
- [shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

## Dependency Analysis
- Direct dependencies:
  - Kotlin Multiplatform plugins and Android Library plugin
  - Compose Multiplatform and Compose Compiler
  - Kotlin Serialization plugin
  - Ktor client core and platform-specific clients
  - Coroutines core and platform variants
  - Okio and Okio fake filesystem
- Native dependencies:
  - llama.cpp via CMake subdirectory
  - ggml backends toggled via CMake options
  - Prebuilt static library `libbonsai-bridge.a` for iOS
- Coupling:
  - `bonsai_bridge.h` is the stability boundary between Kotlin and native code
  - `llama_jni.cpp` depends on `bonsai_bridge.h` and Java classes
  - cinterop depends on `bonsai_bridge.h` and include directories

```mermaid
graph TB
Kmp["KMP Plugins"] --> Shared["shared/build.gradle.kts"]
Compose["Compose Plugins"] --> Shared
Ser["Kotlin Serialization"] --> Shared
Shared --> CommonDeps["commonMain dependencies"]
Shared --> AndroidDeps["androidMain dependencies"]
Shared --> IosDeps["iosMain dependencies"]
Shared --> CInterop["cinterop 'bonsai'"]
CInterop --> Header["bonsai_bridge.h"]
Shared --> AndroidNdk["Android externalNativeBuild"]
AndroidNdk --> CMake["native/CMakeLists.txt"]
CMake --> Llama["llama.cpp"]
CMake --> Bridge["bonsai-bridge"]
Bridge --> JNI["llama_jni.cpp"]
```

**Diagram sources**
- [shared/build.gradle.kts:3-9](file://shared/build.gradle.kts#L3-L9)
- [shared/build.gradle.kts:38-63](file://shared/build.gradle.kts#L38-L63)
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

**Section sources**
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

## Performance Considerations
- Context size ladder:
  - Allocation falls back from requested `n_ctx` to `n_ctx/2` and `n_ctx/4` to avoid OOM
- Batched output:
  - Batches emitted when ~8 tokens or ~25 ms elapsed
- Sampling chain:
  - Penalties, top-k/top-p/min-p/temp, greedy fallback when temperature is zero
- KV cache reuse:
  - Exact prefix matching avoids re-evaluating unchanged prompts
- Platform tuning:
  - iOS: Metal offloads all layers and uses q8_0 KV cache
  - Android: CPU inference with f16 KV cache until fork upgrade

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Missing llama.cpp submodule:
  - CMake fails with a fatal error instructing to run `git submodule update --init --recursive`
- iOS prebuilt static library missing:
  - Ensure `native/ios/prebuilt/libbonsai-bridge.a` exists before building iOS targets
- JNI registration failures:
  - Verify class names and method signatures match registered natives
  - Ensure `GenerateCallback.onBatch` signature matches expected descriptor
- Last error retrieval:
  - Use `bonsai_last_error()` to inspect thread-local error messages after failures

```mermaid
flowchart TD
ErrorStart(["Native build or runtime error"]) --> CheckSubmodule["Check llama.cpp submodule present"]
CheckSubmodule --> SubmoduleOK{"Submodule OK?"}
SubmoduleOK --> |No| InitSubmodule["Run git submodule update"]
SubmoduleOK --> |Yes| CheckPrebuilt["Check iOS prebuilt static lib"]
CheckPrebuilt --> PrebuiltOK{"Prebuilt OK?"}
PrebuiltOK --> |No| RebuildPrebuilt["Rebuild via ios/build-llama-xcframework.sh"]
PrebuiltOK --> |Yes| CheckJNI["Verify JNI registrations"]
CheckJNI --> JNIOK{"Registrations OK?"}
JNIOK --> |No| FixSignatures["Fix class/method descriptors"]
JNIOK --> |Yes| InspectError["Call bonsai_last_error()"]
InspectError --> Resolve["Resolve based on message"]
```

**Diagram sources**
- [native/CMakeLists.txt:13-17](file://native/CMakeLists.txt#L13-L17)
- [shared/build.gradle.kts:27-30](file://shared/build.gradle.kts#L27-L30)
- [native/jni/llama_jni.cpp:151-189](file://native/jni/llama_jni.cpp#L151-L189)
- [native/bridge/bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)

**Section sources**
- [native/CMakeLists.txt:13-17](file://native/CMakeLists.txt#L13-L17)
- [shared/build.gradle.kts:27-30](file://shared/build.gradle.kts#L27-L30)
- [native/jni/llama_jni.cpp:151-189](file://native/jni/llama_jni.cpp#L151-L189)
- [native/bridge/bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)

## Conclusion
The shared module’s build configuration cleanly separates platform concerns while exposing a stable C ABI for native integration. KMP targets, cinterop, and CMake work together to produce consistent artifacts across Android and iOS. The narrow bridge layer ensures that switching from stock llama.cpp to the PrismML fork is a submodule pin and rebuild, preserving the Kotlin surface. Follow the guidelines for adding targets, configuring native flags, and managing dependencies to maintain a robust and portable build.

[No sources needed since this section summarizes without analyzing specific files]