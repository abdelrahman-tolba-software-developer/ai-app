# Platform-Specific Implementations

<cite>
**Referenced Files in This Document**
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [CMakeLists.txt](file://native/CMakeLists.txt)
- [build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [PIN.md](file://native/PIN.md)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
- [ForegroundActivity.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/ForegroundActivity.android.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
- [Speech.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt)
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
This document explains the platform-specific native bridge implementations that connect Kotlin Multiplatform code to llama.cpp on Android and iOS. It covers:
- The Android JNI wrapper, including Java Native Interface setup, callback handling, thread attachment, and garbage collection coordination.
- The iOS cinterop bindings and how Swift/Kotlin interop works through generated bindings.
- The Kotlin expect/actual pattern used for LlamaNative abstraction across platforms.
- Build configuration differences between Android (NDK + CMake) and iOS (Xcode + xcframework).
- Platform-specific optimizations, memory management strategies, and debugging approaches.
- Troubleshooting guidance for symbol resolution, library loading, and architecture-specific issues.
- The platform seam architecture providing lifecycle-aware access to Android Activities for future integrations.

The narrow C ABI defined by bonsai_bridge.h is the stability boundary between Kotlin and native code. Both Android and iOS targets call the same functions, enabling a fork upgrade path without Kotlin changes.

## Project Structure
The native layer is organized around a stable C ABI and two platform adapters:
- A shared C ABI implementation (bonsai_bridge.*) over llama.cpp.
- An Android JNI adapter (llama_jni.cpp) exposing methods via RegisterNatives.
- An iOS cinterop binding driven by a .def file and Gradle configuration.
- Build scripts for Android (CMake) and iOS (shell script producing an xcframework).
- Platform seam components providing lifecycle-aware access to platform-specific resources.

```mermaid
graph TB
subgraph "Kotlin Multiplatform"
Common["commonMain<br/>LlamaNative.kt"]
AndroidK["androidMain<br/>LlamaNative.android.kt"]
IOSK["iosMain<br/>LlamaNative.ios.kt"]
PlatformK["platform<br/>Platform.android.kt"]
EndK["platform<br/>ForegroundActivity.android.kt"]
end
subgraph "Android"
JNI["JNI Wrapper<br/>llama_jni.cpp"]
LibB["libbonsai.so"]
end
subgraph "iOS"
CI["cinterop<br/>bonsai.def"]
FW["xcframework<br/>BonsaiNative.xcframework"]
Static["static libs<br/>libbonsai-bridge.a"]
end
subgraph "Native Core"
BridgeH["bonsai_bridge.h"]
BridgeCpp["bonsai_bridge.cpp"]
Llama["llama.cpp (vendored)"]
end
Common --> AndroidK
Common --> IOSK
AndroidK --> JNI
JNI --> LibB
IOSK --> CI
CI --> FW
FW --> Static
LibB --> BridgeH
Static --> BridgeH
BridgeH --> BridgeCpp
BridgeCpp --> Llama
PlatformK --> EndK
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [ForegroundActivity.android.kt:1-62](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/ForegroundActivity.android.kt#L1-L62)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [ForegroundActivity.android.kt:1-62](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/ForegroundActivity.android.kt#L1-L62)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)

## Core Components
- Narrow C ABI (bonsai_bridge.h): Defines the public surface for load, unload, template rendering, generation, cancellation, and error reporting. It is intentionally minimal and stable so that both Android and iOS can share it and future fork upgrades do not require Kotlin changes.
- Bridge implementation (bonsai_bridge.cpp): Implements session management, context sizing ladder, chat template rendering, tokenization, KV cache reuse, sampling chain, stop-tag detection, and batched UTF-8 emission.
- Android JNI wrapper (llama_jni.cpp): Registers native methods eagerly, manages JNIEnv per-thread, scopes local references, and invokes a Kotlin callback with byte arrays.
- iOS cinterop bindings (LlamaNative.ios.kt + bonsai.def): Generates Kotlin bindings from the header; wraps calls in memScoped; passes callbacks via a heap box.
- Kotlin expect/actual (LlamaNative.kt + android/ios actuals): Provides a unified API for commonMain while delegating to platform-specific implementations.
- Platform seam architecture (ForegroundActivity.android.kt): Provides lifecycle-aware access to the current Activity for future integrations requiring platform-specific capabilities.

Key responsibilities:
- Memory ownership: C-side malloc'ed strings must be freed via the provided free function; Kotlin side ensures proper lifecycle.
- Threading: JNI attaches/detaches threads as needed; iOS uses synchronous cinterop calls.
- Error propagation: Thread-local last-error string surfaced to Kotlin.
- Platform integration: Lifecycle-aware Activity tracking for runtime permissions and system integrations.

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [ForegroundActivity.android.kt:1-62](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/ForegroundActivity.android.kt#L1-L62)

## Architecture Overview
The system exposes a single Kotlin interface (expect object) implemented per platform. On Android, the actual delegates to JNI methods registered in the native library. On iOS, the actual calls into cinterop-generated functions backed by static libraries packaged in an xcframework.

```mermaid
sequenceDiagram
participant App as "App Code"
participant Common as "LlamaNative.kt"
participant Android as "LlamaNative.android.kt"
participant JNI as "llama_jni.cpp"
participant Bridge as "bonsai_bridge.*"
participant Llama as "llama.cpp"
App->>Common : load(path, nCtx, nGpuLayers, flashAttn, kvQ8)
Common->>Android : load(...)
Android->>JNI : nativeLoad(...)
JNI->>Bridge : bonsai_load(...)
Bridge->>Llama : llama_model_load_from_file(...)
Llama-->>Bridge : model handle
Bridge-->>JNI : session handle
JNI-->>Android : Long handle
Android-->>Common : Long handle
Common-->>App : Long handle
```

**Diagram sources**
- [LlamaNative.kt:29-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L29-L51)
- [LlamaNative.android.kt:23-26](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L26)
- [llama_jni.cpp:52-60](file://native/jni/llama_jni.cpp#L52-L60)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

## Detailed Component Analysis

### Android JNI Wrapper (llama_jni.cpp)
Responsibilities:
- Eager registration of native methods against the Kotlin class using RegisterNatives.
- Global JavaVM reference capture in JNI_OnLoad for thread attachment.
- Callback invocation with UTF-8 batches, ensuring JNIEnv acquisition, local frame scoping, and thread detachment when attached.
- Parameter marshalling for load, applyTemplate, generate, cancel, unload, and lastError.

Garbage collection coordination:
- Local references are created within PushLocalFrame/PopLocalFrame to avoid leaking JVM objects during long-running callbacks.
- Strings are released immediately after use; array elements are deleted after copying to C buffers.

Exception handling:
- Errors are propagated via thread-local last_error string exposed through the C ABI; JNI returns 0 or -1 where appropriate and surfaces messages via lastError().

```mermaid
flowchart TD
Start(["JNI_OnLoad"]) --> GetEnv["Get JNIEnv"]
GetEnv --> FindClass["Find 'com.bonsai.chat.bridge.LlamaNative'"]
FindClass --> FindCB["Find 'GenerateCallback'"]
FindCB --> GetMethodID["GetMethodID('onBatch')"]
GetMethodID --> Register["RegisterNatives(g_methods)"]
Register --> Done([Return JNI_VERSION_1_6])
subgraph "batch_cb flow"
BStart(["batch_cb(user, utf8, len)"]) --> Attach{"AttachCurrentThread?"}
Attach --> |Yes| AttachNow["AttachCurrentThread()"]
Attach --> |No| UseEnv["Use cached JNIEnv"]
AttachNow --> PushFrame["PushLocalFrame(16)"]
UseEnv --> PushFrame
PushFrame --> NewArr["NewByteArray(len)"]
NewArr --> SetRegion["SetByteArrayRegion(...)"]
SetRegion --> CallJava["CallVoidMethod(callback, onBatch, arr)"]
CallJava --> PopFrame["PopLocalFrame(nullptr)"]
PopFrame --> Detach{"Attached?"}
Detach --> |Yes| DetachNow["DetachCurrentThread()"]
Detach --> |No| End(["Exit"])
DetachNow --> End
end
```

**Diagram sources**
- [llama_jni.cpp:165-190](file://native/jni/llama_jni.cpp#L165-L190)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)

**Section sources**
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

### iOS cinterop Bindings (LlamaNative.ios.kt + bonsai.def)
Responsibilities:
- Generate Kotlin bindings from bonsai_bridge.h via cinterop def.
- Wrap C calls in memScoped to manage C memory lifetimes.
- Pass Kotlin lambdas across the C boundary using a heap-allocated holder.
- Convert C strings to Kotlin strings and ensure freeing of allocated buffers.

Swift/Kotlin interop:
- The generated cinterop klib exposes functions like bonsai_load, bonsai_generate, etc., which Kotlin code calls directly.
- The build script produces an xcframework containing device and simulator slices; Gradle links the static archive for development and the xcframework for distribution.

```mermaid
sequenceDiagram
participant K as "LlamaNative.ios.kt"
participant CI as "cinterop (bonsai.def)"
participant C as "bonsai_bridge.*"
participant L as "llama.cpp"
K->>CI : memScoped { ... }
CI->>C : bonsai_load(...), bonsai_apply_template(...), bonsai_generate(...)
C->>L : llama_* calls
L-->>C : results / tokens
C-->>CI : C strings / handles
CI-->>K : Kotlin types
```

**Diagram sources**
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)

**Section sources**
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

### Kotlin Expect/Actual Pattern (LlamaNative)
- commonMain declares expect object LlamaNative with methods for load, applyTemplate, generate, cancel, unload, and lastError.
- androidMain provides actual object that loads libbonsai and forwards to external JNI functions.
- iosMain provides actual object that calls cinterop functions.

```mermaid
classDiagram
class LlamaNative_common {
<<expect>>
+load(path, nCtx, nGpuLayers, flashAttn, kvQ8) Long
+applyTemplate(handle, roles, contents, addGenPrompt) String
+generate(handle, prompt, params, onBatch) Int
+cancel(handle) void
+unload(handle) void
+lastError() String
}
class LlamaNative_android {
<<actual>>
+load(...) Long
+applyTemplate(...) String
+generate(...) Int
+cancel(...) void
+unload(...) void
+lastError() String
-nativeLoad(...) Long
-nativeApplyTemplate(...) String
-nativeGenerate(...) Int
-nativeCancel(...) void
-nativeUnload(...) void
-nativeLastError() String
}
class LlamaNative_ios {
<<actual>>
+load(...) Long
+applyTemplate(...) String
+generate(...) Int
+cancel(...) void
+unload(...) void
+lastError() String
}
LlamaNative_common <|-- LlamaNative_android : "actual"
LlamaNative_common <|-- LlamaNative_ios : "actual"
```

**Diagram sources**
- [LlamaNative.kt:29-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L29-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:32-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L32-L109)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)

### Platform Seam Architecture (ForegroundActivity)
The platform seam architecture provides lifecycle-aware access to Android Activities for future integrations requiring platform-specific capabilities. This component serves as the single accessor for the current foreground Activity, enabling features like dialer integration, WhatsApp sharing, Maps navigation, and notification settings access.

Key features:
- Lifecycle-aware Activity tracking through Application.ActivityLifecycleCallbacks
- Idempotent registration pattern preventing multiple callback registrations
- Automatic cleanup on pause and destroy events to prevent memory leaks
- Null-safe access pattern allowing callers to check before use
- Integration with existing platform bootstrap patterns

```mermaid
flowchart TD
A["Application.attach()"] --> B["registerActivityLifecycleCallbacks"]
B --> C["Track Activity Lifecycle Events"]
C --> D["onActivityResumed: Store Activity Reference"]
C --> E["onActivityPaused: Clear Activity Reference"]
C --> F["onActivityDestroyed: Clear Activity Reference"]
D --> G["current(): Return Active Activity"]
E --> H["current(): Return null"]
F --> H
```

**Diagram sources**
- [ForegroundActivity.android.kt:28-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/ForegroundActivity.android.kt#L28-L53)

**Section sources**
- [ForegroundActivity.android.kt:1-62](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/ForegroundActivity.android.kt#L1-L62)

### Build Configuration Differences

#### Android (NDK + CMake)
- Gradle configures externalNativeBuild pointing to native/CMakeLists.txt.
- CMake builds a static bridge library and a shared JNI library (libbonsai.so) only for Android.
- STL is set to c++_static; ABIs include arm64-v8a and x86_64.

```mermaid
flowchart TD
A["Gradle (shared/build.gradle.kts)"] --> B["externalNativeBuild -> CMakeLists.txt"]
B --> C["add_library(bonsai SHARED)"]
C --> D["Link bonsai-bridge + log"]
D --> E["Produce libbonsai.so"]
```

**Diagram sources**
- [shared/build.gradle.kts:76-92](file://shared/build.gradle.kts#L76-L92)
- [CMakeLists.txt:39-44](file://native/CMakeLists.txt#L39-L44)

**Section sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

#### iOS (Xcode + xcframework)
- Shell script builds llama.cpp and the bridge for device and simulator architectures, then combines them into fat archives and creates an xcframework.
- Gradle links the static archive (-force_load) for the Shared framework and sets up cinterop with the header.

```mermaid
flowchart TD
S["build-llama-xcframework.sh"] --> X["cmake configure (Xcode generator)"]
X --> Y["Build libllama.a, libggml*.a, libbonsai-bridge.a"]
Y --> Z["libtool -static combine slices"]
Z --> W["xcodebuild -create-xcframework"]
W --> O["Output: BonsaiNative.xcframework + libbonsai-bridge.a"]
```

**Diagram sources**
- [build-llama-xcframework.sh:37-80](file://native/ios/build-llama-xcframework.sh#L37-L80)
- [shared/build.gradle.kts:21-35](file://shared/build.gradle.kts#L21-L35)

**Section sources**
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/build.gradle.kts:18-35](file://shared/build.gradle.kts#L18-L35)

### Platform-Specific Optimizations and Memory Management
- Context-size ladder: If initial n_ctx allocation fails, the bridge retries with halved sizes down to a minimum, improving robustness on constrained devices.
- KV cache prefix reuse: Exact token-prefix matching avoids re-decoding unchanged prefixes, reducing latency across turns.
- Batched UTF-8 emission: Generation emits complete UTF-8 batches at ~8 tokens or every 25 ms, balancing throughput and UI responsiveness.
- Sampling chain: Reference parameters mirror model card defaults; temperature gating selects between greedy and stochastic decoding.
- JNI local frames: Ensures no leaks during callbacks; immediate release of string chars and local refs.
- iOS cinterop: Uses memScoped and nativeHeap to manage C memory safely; frees allocated strings returned by the bridge.
- Platform seam memory management: ForegroundActivity automatically clears Activity references on pause/destroy to prevent memory leaks across backgrounding and configuration changes.

**Section sources**
- [bonsai_bridge.cpp:159-170](file://native/bridge/bonsai_bridge.cpp#L159-L170)
- [bonsai_bridge.cpp:247-271](file://native/bridge/bonsai_bridge.cpp#L247-L271)
- [bonsai_bridge.cpp:294-359](file://native/bridge/bonsai_bridge.cpp#L294-L359)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)
- [ForegroundActivity.android.kt:41-51](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/ForegroundActivity.android.kt#L41-L51)

## Dependency Analysis
The dependency graph shows how Kotlin code depends on platform adapters, which in turn depend on the stable C ABI and llama.cpp.

```mermaid
graph LR
Common["LlamaNative.kt"] --> AndroidA["LlamaNative.android.kt"]
Common --> IOSSA["LlamaNative.ios.kt"]
AndroidA --> JNIW["llama_jni.cpp"]
IOSSA --> CIDef["bonsai.def"]
JNIW --> BridgeH["bonsai_bridge.h"]
CIDef --> BridgeH
BridgeH --> BridgeCpp["bonsai_bridge.cpp"]
BridgeCpp --> Llama["llama.cpp"]
PlatformK["Platform.android.kt"] --> Foreground["ForegroundActivity.android.kt"]
Speech["Speech.android.kt"] --> Foreground
```

**Diagram sources**
- [LlamaNative.kt:29-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L29-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:32-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L32-L109)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [ForegroundActivity.android.kt:1-62](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/ForegroundActivity.android.kt#L1-L62)
- [Speech.android.kt:179-274](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L179-L274)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [ForegroundActivity.android.kt:1-62](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/ForegroundActivity.android.kt#L1-L62)
- [Speech.android.kt:179-274](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L179-L274)

## Performance Considerations
- Prefer larger n_ctx on capable devices; the ladder fallback mitigates out-of-memory errors on constrained hardware.
- Use KV prefix reuse to reduce prefill cost on follow-up prompts.
- Tune sampling parameters according to model card defaults; disable temperature for deterministic outputs.
- Keep batch flush thresholds balanced; the default (~8 tokens or 25 ms) offers good interactivity.
- On Android, ensure the correct ABI is built; missing x86_64 will cause runtime failures on emulators.
- On iOS, prefer the xcframework for distribution; the single-abi static archive is convenient for local development.
- Platform seam overhead is minimal; ForegroundActivity uses weak references and automatic cleanup to avoid performance impact.

## Troubleshooting Guide

### Android: Symbol Resolution and Library Loading
- Symptom: IllegalStateException indicating libbonsai not available on this ABI.
- Causes:
  - Missing x86_64 build for emulator testing.
  - ABI mismatch between app and compiled libbonsai.so.
- Actions:
  - Verify abiFilters include the target ABI.
  - Ensure System.loadLibrary("bonsai") succeeds before any native calls.
  - Check lastError() for underlying C errors if load returns 0.

**Section sources**
- [LlamaNative.android.kt:8-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L8-L21)
- [shared/build.gradle.kts:76-84](file://shared/build.gradle.kts#L76-L84)

### Android: JNI Registration Failures
- Symptom: JNI_OnLoad returns error or methods not found.
- Causes:
  - Class name mismatch or missing method signatures.
  - Callback method ID lookup failure.
- Actions:
  - Confirm CLASS_NAME matches the Kotlin package/class.
  - Ensure g_methods signatures match Kotlin external declarations.
  - Validate GenerateCallback.onBatch signature exists.

**Section sources**
- [llama_jni.cpp:11-12](file://native/jni/llama_jni.cpp#L11-L12)
- [llama_jni.cpp:151-163](file://native/jni/llama_jni.cpp#L151-L163)
- [llama_jni.cpp:165-190](file://native/jni/llama_jni.cpp#L165-L190)

### iOS: cinterop Linking and Framework Issues
- Symptom: Undefined symbols or missing headers during build.
- Causes:
  - xcframework not built or stale prebuilt artifacts.
  - Incorrect includeDirs or defFile configuration.
- Actions:
  - Re-run build-llama-xcframework.sh to regenerate prebuilt artifacts.
  - Ensure shared/build.gradle.kts includes the defFile and includeDirs.
  - For distribution, link the xcframework; for dev, verify -force_load points to the correct static archive.

**Section sources**
- [build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/build.gradle.kts:21-35](file://shared/build.gradle.kts#L21-L35)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

### iOS: Memory Leaks Across the C Boundary
- Symptom: Retained allocations or crashes after generation.
- Causes:
  - Not freeing strings returned by the bridge.
  - Holder not freed after synchronous call.
- Actions:
  - Always call the free function for allocated strings.
  - Ensure memScoped blocks properly scope allocations.
  - Free the heap box in a finally block after the synchronous call.

**Section sources**
- [LlamaNative.ios.kt:39-54](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L39-L54)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)

### Android: Platform Seam Integration Issues
- Symptom: NullPointerException when accessing ForegroundActivity.current() or permission dialogs not appearing.
- Causes:
  - ForegroundActivity.attach() not called before use.
  - Activity lifecycle not properly tracked.
  - Multiple attach() calls causing callback registration issues.
- Actions:
  - Ensure ForegroundActivity.attach(app) is called during application initialization.
  - Verify the Activity lifecycle callbacks are properly registered.
  - Check that attach() is idempotent and only registers once.
  - Use ForegroundActivity.current() with null checks before attempting operations.

**Section sources**
- [ForegroundActivity.android.kt:28-60](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/ForegroundActivity.android.kt#L28-L60)
- [Speech.android.kt:179-274](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L179-L274)

### Cross-Platform: Fork Upgrade Gate
- Requirement: Stock-path smoke test must pass first; then rebuild with the fork and run the same smoke test on both platforms before flipping the catalog to PQ2_0 files.
- Impact: No Kotlin changes required; only submodule pointer swap and rebuild due to stable C ABI.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-6](file://native/bridge/bonsai_bridge.h#L1-L6)

## Conclusion
The platform-specific native bridges provide a clean separation between Kotlin Multiplatform code and llama.cpp. The narrow C ABI ensures stability across Android and iOS, while platform adapters handle threading, memory, and build specifics. The platform seam architecture extends this foundation by providing lifecycle-aware access to platform-specific resources like Activities, enabling future integrations such as dialer, WhatsApp, Maps, and notification settings. Following the documented troubleshooting steps and performance recommendations helps maintain reliability and efficiency across devices and architectures.