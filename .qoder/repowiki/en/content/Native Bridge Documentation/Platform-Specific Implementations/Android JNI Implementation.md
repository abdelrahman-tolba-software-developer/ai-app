# Android JNI Implementation

<cite>
**Referenced Files in This Document**
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [CMakeLists.txt](file://native/CMakeLists.txt)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [AndroidManifest.xml](file://androidApp/src/main/AndroidManifest.xml)
- [MainActivity.kt](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt)
- [Speech.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt)
- [SpeechController.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
- [androidApp/build.gradle.kts](file://androidApp/build.gradle.kts)
- [PIN.md](file://native/PIN.md)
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
This document explains the Android native bridge that connects Kotlin code to the llama.cpp-based inference engine through a narrow C ABI and a thin JNI layer. It covers:
- JNI setup, initialization, function registration, and error handling in `llama_jni.cpp`.
- How the JNI layer wraps the `bonsai_*` C ABI defined in `bonsai_bridge.h`.
- Memory management across the Java/Kotlin boundary.
- Exception handling strategies, garbage collection coordination, and thread safety.
- Android build configuration with NDK, CMake integration, and architecture targeting.
- Debugging techniques for JNI issues, symbol resolution problems, and performance profiling approaches.
- Troubleshooting guides for library loading failures, memory leaks, and platform compatibility.
- Android-specific speech stack integration including microphone permissions, hardware feature declarations, package visibility queries, and activity lifecycle management for resource cleanup.

The stock llama.cpp submodule is treated as a third-party dependency; the public stability boundary is `bonsai_bridge.h`, which allows swapping stock for the PrismML fork without changing Kotlin or JNI code.

## Project Structure
The native bridge spans three layers:
- Kotlin API surface in `shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt`.
- Android-specific actual implementation in `shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt`.
- Native layer composed of:
  - JNI wrapper in `native/jni/llama_jni.cpp`.
  - Narrow C ABI in `native/bridge/bonsai_bridge.h` and its implementation in `native/bridge/bonsai_bridge.cpp`.
  - Build configuration in `native/CMakeLists.txt`, invoked from Gradle in `shared/build.gradle.kts` and packaged by `androidApp/build.gradle.kts`.
- Android application layer with manifest declarations and activity lifecycle management.

```mermaid
graph TB
subgraph "Kotlin"
LLM["LlamaNative.kt (expect)"]
LA["LlamaNative.android.kt (actual)"]
SC["SpeechController.kt"]
AG["AppGraph.kt"]
end
subgraph "JNI"
JNI["llama_jni.cpp"]
end
subgraph "Native Bridge"
H["bonsai_bridge.h"]
CPP["bonsai_bridge.cpp"]
end
subgraph "Android Platform"
AM["AndroidManifest.xml"]
MA["MainActivity.kt"]
SA["Speech.android.kt"]
PA["Platform.android.kt"]
end
subgraph "LLM Engine"
LLAMA["llama.cpp (vendored)"]
end
LLM --> LA
LA --> JNI
JNI --> H
H --> CPP
CPP --> LLAMA
MA --> AM
MA --> AG
AG --> SC
SC --> SA
SA --> PA
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [AndroidManifest.xml:1-46](file://androidApp/src/main/AndroidManifest.xml#L1-L46)
- [MainActivity.kt:1-45](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L45)
- [Speech.android.kt:1-350](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L1-L350)
- [SpeechController.kt:1-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L1-L147)
- [AppGraph.kt:1-210](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L210)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [AndroidManifest.xml:1-46](file://androidApp/src/main/AndroidManifest.xml#L1-L46)
- [MainActivity.kt:1-45](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L45)

## Core Components
- Kotlin expect/actual contract:
  - `LlamaNative.kt` defines the cross-platform API and callback shape.
  - `LlamaNative.android.kt` loads `libbonsai.so`, validates availability, converts Kotlin types to JNI signatures, and invokes native methods.
- JNI wrapper:
  - `llama_jni.cpp` registers native functions via `RegisterNatives`, caches method IDs, and bridges calls to `bonsai_*` functions.
- C ABI:
  - `bonsai_bridge.h` declares the stable interface between Kotlin and native code.
  - `bonsai_bridge.cpp` implements model loading, template rendering, generation, cancellation, and error reporting over llama.cpp.
- Android speech integration:
  - `Speech.android.kt` provides Text-to-Speech and Speech-to-Text engines using Android's native speech stack.
  - `SpeechController.kt` manages barge-in behavior, timeout handling, and resource lifecycle.
  - `AppGraph.kt` coordinates speech resources and integrates with the main application graph.
  - `MainActivity.kt` handles activity lifecycle events for speech resource cleanup.
  - `AndroidManifest.xml` declares required permissions, hardware features, and package visibility queries.

Key responsibilities:
- JNI: type marshalling, local reference management, thread attachment/detachment, callback invocation, and error propagation.
- Bridge: session lifecycle, KV cache reuse, sampler chain construction, batched UTF-8 emission, and thread-safe access.
- Kotlin: safe loading, parameter mapping, UTF-8 decoding, and exception guarding.
- Android platform: permission management, hardware capability detection, service discovery, and lifecycle-aware resource cleanup.

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [Speech.android.kt:1-350](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L1-L350)
- [SpeechController.kt:1-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L1-L147)
- [AppGraph.kt:1-210](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L210)
- [AndroidManifest.xml:1-46](file://androidApp/src/main/AndroidManifest.xml#L1-L46)
- [MainActivity.kt:1-45](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L45)

## Architecture Overview
The runtime flow is:
- Kotlin `LlamaNative` loads `libbonsai` and exposes typed APIs.
- JNI `llama_jni.cpp` receives calls, marshals parameters, and forwards to `bonsai_*`.
- `bonsai_bridge.cpp` manages sessions, tokenization, sampling, and streaming callbacks.
- Errors are reported via thread-local last-error messages and returned status codes.
- Android speech services integrate with the OS speech stack through platform-specific implementations.

```mermaid
sequenceDiagram
participant App as "Android App"
participant MainActivity as "MainActivity.kt"
participant Kotlin as "LlamaNative.android.kt"
participant JNI as "llama_jni.cpp"
participant Bridge as "bonsai_bridge.cpp"
participant Engine as "llama.cpp"
participant Speech as "Speech.android.kt"
App->>MainActivity : onCreate()
MainActivity->>MainActivity : enableEdgeToEdge()
MainActivity->>MainActivity : AndroidBootstrap.init()
MainActivity->>App : setContent(App())
App->>Kotlin : load(path, nCtx, nGpuLayers, flashAttn, kvQ8)
Kotlin->>JNI : nativeLoad(...)
JNI->>Bridge : bonsai_load(...)
Bridge->>Engine : llama_model_load_from_file(...)
Engine-->>Bridge : model handle
Bridge-->>JNI : session handle
JNI-->>Kotlin : handle
App->>Speech : platformTts()/platformStt()
Speech->>Speech : Initialize TTS/STT engines
App->>Kotlin : generate(handle, prompt, params, onBatch)
Kotlin->>JNI : nativeGenerate(...)
JNI->>Bridge : bonsai_generate(..., on_batch_cb, user)
Bridge->>Engine : tokenize + decode loop
Bridge-->>JNI : on_batch(utf8, len)
JNI-->>Kotlin : onBatch(bytes)
Kotlin-->>App : onBatch(String)
MainActivity->>AppGraph : releaseSpeech() on onStop()
```

**Diagram sources**
- [MainActivity.kt:17-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L17-L34)
- [LlamaNative.android.kt:23-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L53)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)
- [Speech.android.kt:44-46](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L44-L46)
- [AppGraph.kt:117-119](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L117-L119)

## Detailed Component Analysis

### JNI Layer: Initialization, Registration, Callbacks, and Error Handling
- Eager registration:
  - `JNI_OnLoad` stores the global `JavaVM`, resolves the target class and callback interface, caches the `onBatch` method ID, and registers all native methods via `RegisterNatives`.
- Method table:
  - Maps Kotlin names and signatures to C++ handlers: `nativeLoad`, `nativeApplyTemplate`, `nativeGenerate`, `nativeCancel`, `nativeUnload`, `nativeLastError`.
- Callback threading:
  - `batch_cb` obtains a `JNIEnv` for the current thread, attaches if needed, scopes local references with `PushLocalFrame`/`PopLocalFrame`, copies UTF-8 bytes into a `jbyteArray`, and invokes `onBatch`.
- Parameter marshalling:
  - Strings are converted using `GetStringUTFChars`/`ReleaseStringUTFChars`; arrays are copied into temporary vectors before calling the C ABI.
- Error propagation:
  - JNI returns status codes where applicable; string errors come from `bonsai_last_error()`.

```mermaid
flowchart TD
Start(["JNI_OnLoad"]) --> GetEnv["Get JNIEnv"]
GetEnv --> FindClass["Find 'com.bonsai.chat.bridge.LlamaNative'"]
FindClass --> FindCB["Find 'GenerateCallback'"]
FindCB --> CacheMid["Cache 'onBatch([B)V' method ID"]
CacheMid --> Register["RegisterNatives(g_methods)"]
Register --> Done(["Return JNI_VERSION_1_6"])
```

**Diagram sources**
- [llama_jni.cpp:165-190](file://native/jni/llama_jni.cpp#L165-L190)

**Section sources**
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

### C ABI Wrapper: bonsai_bridge.h and bonsai_bridge.cpp
- Contract:
  - `bonsai_gen_params` carries sampling options and stop tags.
  - `bonsai_batch_cb` emits complete UTF-8 batches.
  - Functions: `bonsai_load`, `bonsai_unload`, `bonsai_apply_template`, `bonsai_free_string`, `bonsai_generate`, `bonsai_cancel`, `bonsai_last_error`.
- Session management:
  - `Session` holds model, context, vocab, cancel flag, mutex, and KV tokens for prefix reuse.
  - Destructor frees context and model.
- Template rendering:
  - Attempts built-in chat template; falls back to ChatML-style assembly when unsupported.
- Generation pipeline:
  - Tokenizes prompt, enforces context window limits, performs prefill with chunked decoding, constructs sampler chain based on parameters, decodes tokens, checks stop tags, and flushes UTF-8 batches at ~25 ms or every 8 tokens.
- Thread safety:
  - Per-session mutex protects template rendering and generation state.
  - Cancel flag is atomic and checked during loops.
- Memory ownership:
  - `bonsai_apply_template` returns malloc’ed strings freed by `bonsai_free_string`.
  - JNI releases these after use.

```mermaid
classDiagram
class Session {
+model
+ctx
+vocab
+cancel : atomic<bool>
+mu : mutex
+kv_tokens : vector<llama_token>
+~Session()
}
class BonsaiBridge {
+bonsai_load(model_path, n_ctx, n_gpu_layers, flash_attn, kv_q8) int64_t
+bonsai_unload(handle) void
+bonsai_apply_template(handle, roles, contents, n, add_gen_prompt) char*
+bonsai_free_string(str) void
+bonsai_generate(handle, prompt, params, on_batch, user) int32_t
+bonsai_cancel(handle) void
+bonsai_last_error() const char*
}
Session <.. BonsaiBridge : "managed by"
```

**Diagram sources**
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

### Kotlin Bindings: LlamaNative.kt and LlamaNative.android.kt
- Common API:
  - `NativeGenParams` mirrors sampling knobs.
  - `GenerateCallback.onBatch(bytes)` receives raw UTF-8 batches.
  - `LlamaNative` exposes synchronous operations: `load`, `applyTemplate`, `generate`, `cancel`, `unload`, `lastError`.
- Android actual:
  - Loads `libbonsai` eagerly and guards subsequent calls with `ensureAvailable()`.
  - Converts lists to arrays, maps `NativeGenParams` fields to JNI arguments, and wraps `GenerateCallback` to decode UTF-8 bytes to Kotlin strings.
  - Declares `external` functions matching JNI signatures exactly.

```mermaid
sequenceDiagram
participant Kotlin as "LlamaNative.android.kt"
participant JNI as "llama_jni.cpp"
participant Bridge as "bonsai_bridge.cpp"
Kotlin->>JNI : nativeGenerate(handle, prompt, temp, topP, topK, minP, presence, repeatPen, repeatLastN, maxTokens, stopTags, callback)
JNI->>Bridge : bonsai_generate(handle, prompt, &params, batch_cb, &ctx)
Bridge-->>JNI : batch_cb(user, utf8, len)
JNI-->>Kotlin : GenerateCallback.onBatch(byte[])
Kotlin-->>Kotlin : String(bytes, UTF-8)
```

**Diagram sources**
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)

### Android Speech Integration: Permissions, Hardware Features, and Lifecycle Management
- Permission declarations:
  - `RECORD_AUDIO` permission enables microphone access for speech recognition.
  - `android.hardware.microphone` hardware feature declared as optional (`required="false"`).
- Package visibility queries:
  - `<queries>` section includes `android.intent.action.TTS_SERVICE` and `android.speech.RecognitionService` for Android 11+ package visibility requirements.
- Activity lifecycle management:
  - `MainActivity.onStop()` calls `AppGraph.releaseSpeech()` when not changing configurations to clean up speech resources.
  - `onTrimMemory()` forwards memory pressure signals to the platform layer.
- Speech engine initialization:
  - `Speech.android.kt` provides `AndroidTtsEngine` and `AndroidSttEngine` implementations.
  - TTS engine initializes `TextToSpeech` with English language support and media audio attributes.
  - STT engine uses `createOnDeviceSpeechRecognizer` for offline-only recognition on Android 12+.
- Resource cleanup:
  - `SpeechController.release()` stops listening and cancels speech playback.
  - `ForegroundActivity` tracks the resumed activity for permission requests and clears references on pause.

```mermaid
flowchart TD
Start(["App Launch"]) --> Manifest["AndroidManifest.xml<br/>Permissions & Queries"]
Manifest --> MainActivity["MainActivity.onCreate()"]
MainActivity --> Bootstrap["AndroidBootstrap.init()"]
Bootstrap --> AppGraph["AppGraph.init()"]
AppGraph --> Speech["SpeechController creation"]
Speech --> Engines["platformTts() & platformStt()"]
Engines --> TTS["AndroidTtsEngine"]
Engines --> STT["AndroidSttEngine"]
MainActivity --> Lifecycle["onStop() & onTrimMemory()"]
Lifecycle --> Cleanup["AppGraph.releaseSpeech()"]
Cleanup --> Release["SpeechController.release()"]
```

**Diagram sources**
- [AndroidManifest.xml:8-24](file://androidApp/src/main/AndroidManifest.xml#L8-L24)
- [MainActivity.kt:17-43](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L17-L43)
- [Speech.android.kt:68-173](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L68-L173)
- [Speech.android.kt:175-293](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L175-L293)
- [SpeechController.kt:134-145](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L134-L145)
- [AppGraph.kt:117-119](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L117-L119)

**Section sources**
- [AndroidManifest.xml:1-46](file://androidApp/src/main/AndroidManifest.xml#L1-L46)
- [MainActivity.kt:1-45](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L45)
- [Speech.android.kt:1-350](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L1-L350)
- [SpeechController.kt:1-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L1-L147)
- [AppGraph.kt:1-210](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L210)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)

### Android Build Configuration: NDK, CMake, and Architectures
- Gradle integration:
  - `shared/build.gradle.kts` configures `externalNativeBuild.cmake` with `-DANDROID_STL=c++_static`, `-DBONSAI_ANDROID=ON`, and ABI filters `"arm64-v8a", "x86_64"`.
  - Points to `native/CMakeLists.txt` with version `3.22.1`.
- CMake:
  - Requires llama.cpp submodule; disables unnecessary targets and enables GGML llamafile backend.
  - Builds static `bonsai-bridge` linked against `llama`.
  - On Android, builds shared `bonsai` linking `bonsai-bridge` and `log`, with hidden visibility.
- Packaging:
  - `androidApp/build.gradle.kts` sets compile/target SDK, disables minification for this MVP, and uses modern jniLibs packaging.

```mermaid
flowchart TD
Gradle["shared/build.gradle.kts<br/>externalNativeBuild.cmake"] --> CMake["native/CMakeLists.txt"]
CMake --> Submodule{"llama.cpp exists?"}
Submodule --> |No| Fail["FATAL_ERROR: submodule missing"]
Submodule --> |Yes| Static["build bonsai-bridge (static)"]
Static --> Shared["Android: build bonsai (shared)"]
Shared --> Link["link bonsai-bridge + log"]
Link --> Package["Gradle packages .so per ABI"]
```

**Diagram sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [androidApp/build.gradle.kts:27-40](file://androidApp/build.gradle.kts#L27-L40)

**Section sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)

## Dependency Analysis
- Kotlin depends on:
  - `LlamaNative.kt` (common API).
  - `LlamaNative.android.kt` (Android actual).
  - Speech interfaces and controllers for voice I/O.
- JNI depends on:
  - `bonsai_bridge.h` for the stable C ABI.
  - `bonsai_bridge.cpp` for implementation.
- Bridge depends on:
  - llama.cpp headers (`llama.h`, `ggml.h`) and symbols.
- Android platform depends on:
  - System speech services and permissions.
  - Activity lifecycle for resource management.
- Build-time dependencies:
  - CMake orchestrates building llama.cpp, `bonsai-bridge`, and `bonsai`.
  - Gradle drives CMake and packages `.so` files for specified ABIs.

```mermaid
graph LR
KotlinCommon["LlamaNative.kt"] --> KotlinAndroid["LlamaNative.android.kt"]
KotlinAndroid --> JNI["llama_jni.cpp"]
JNI --> Header["bonsai_bridge.h"]
Header --> Impl["bonsai_bridge.cpp"]
Impl --> Llama["llama.cpp (vendored)"]
KotlinAndroid --> Speech["Speech.android.kt"]
Speech --> Controller["SpeechController.kt"]
Controller --> Graph["AppGraph.kt"]
Graph --> Manifest["AndroidManifest.xml"]
Graph --> MainAct["MainActivity.kt"]
CMake["native/CMakeLists.txt"] --> JNI
CMake --> Impl
Gradle["shared/build.gradle.kts"] --> CMake
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [Speech.android.kt:1-350](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L1-L350)
- [SpeechController.kt:1-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L1-L147)
- [AppGraph.kt:1-210](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L210)
- [AndroidManifest.xml:1-46](file://androidApp/src/main/AndroidManifest.xml#L1-L46)
- [MainActivity.kt:1-45](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L45)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)

## Performance Considerations
- Batched streaming:
  - The bridge emits UTF-8 batches approximately every 25 ms or after 8 tokens, balancing latency and overhead.
- Context ladder:
  - `bonsai_load` tries `n_ctx`, then halves until 2048 to avoid allocation failures on constrained devices.
- Sampler chain:
  - Temperature gating switches between full sampling chain and greedy mode when temperature is zero.
- Prefix reuse:
  - Exact KV prefix comparison avoids re-decoding unchanged prefixes, reducing compute for follow-up prompts.
- JNI overhead:
  - Local frames are scoped tightly around callback invocations to prevent reference table exhaustion.
- Build tuning:
  - Hidden visibility reduces exported symbols; static STL avoids dynamic linking issues.
- Speech optimization:
  - TTS uses QUEUE_FLUSH for immediate playback interruption.
  - STT uses on-device recognition only to avoid network overhead.
  - Memory pressure signals trigger model unloading to free resources.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Library Loading Failures
- Symptom: `IllegalStateException("libbonsai not available on this ABI...")`.
- Causes:
  - Missing `.so` for the device ABI.
  - Emulator x86_64 build not included.
- Actions:
  - Verify ABI filters include your target (`arm64-v8a`, `x86_64`).
  - Confirm `System.loadLibrary("bonsai")` succeeds in the app’s process.
  - Check Gradle packaging settings for jniLibs.

**Section sources**
- [LlamaNative.android.kt:10-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L10-L21)
- [shared/build.gradle.kts:76-84](file://shared/build.gradle.kts#L76-L84)
- [androidApp/build.gradle.kts:33-40](file://androidApp/build.gradle.kts#L33-L40)

### Symbol Resolution Problems
- Symptom: UnsatisfiedLinkError or crash at startup.
- Causes:
  - Mismatch between Kotlin `external` signatures and `g_methods` in `llama_jni.cpp`.
  - Missing `JNI_OnLoad` registration.
- Actions:
  - Ensure method names and signatures match exactly.
  - Confirm `RegisterNatives` runs and returns success.
  - Validate that `bonsai-bridge` links correctly and exports expected symbols.

**Section sources**
- [llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [LlamaNative.android.kt:65-80](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L65-L80)
- [CMakeLists.txt:30-44](file://native/CMakeLists.txt#L30-L44)

### Memory Leaks and Ownership
- Symptom: Growing heap or native memory usage.
- Causes:
  - Not freeing strings returned by `bonsai_apply_template`.
  - Holding long-lived local references.
- Actions:
  - Always call `bonsai_free_string` after consuming results.
  - Keep JNI local frames short-lived; rely on `PushLocalFrame`/`PopLocalFrame` in callbacks.
  - Ensure `unload` is called to destroy sessions.

**Section sources**
- [llama_jni.cpp:87-98](file://native/jni/llama_jni.cpp#L87-L98)
- [bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [llama_jni.cpp:143-145](file://native/jni/llama_jni.cpp#L143-L145)

### Thread Safety and GC Coordination
- Symptom: Crashes or lost batches on background threads.
- Causes:
  - Using JNI from threads without attaching to VM.
  - Exceeding local reference capacity.
- Actions:
  - Use `AttachCurrentThread`/`DetachCurrentThread` as implemented in `batch_cb`.
  - Scope local refs with `PushLocalFrame`/`PopLocalFrame`.
  - Avoid holding `jobject` beyond the call scope; pass only handles and callbacks.

**Section sources**
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)

### Platform Compatibility Issues
- Symptom: Build fails or runtime crashes on certain ABIs.
- Causes:
  - Missing llama.cpp submodule.
  - ABI mismatch between compiled `.so` and device.
- Actions:
  - Initialize submodules before building.
  - Align `abiFilters` with device architectures.
  - Rebuild after switching stock vs fork per `PIN.md`.

**Section sources**
- [CMakeLists.txt:11-17](file://native/CMakeLists.txt#L11-L17)
- [shared/build.gradle.kts:76-84](file://shared/build.gradle.kts#L76-L84)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

### Android Speech Issues
- Symptom: Microphone not working, TTS initialization fails, or speech services unavailable.
- Causes:
  - Missing `RECORD_AUDIO` permission or hardware microphone.
  - Package visibility restrictions on Android 11+.
  - No on-device speech recognition available.
- Actions:
  - Verify `AndroidManifest.xml` contains proper permissions and queries.
  - Check device supports on-device recognition (API 31+).
  - Ensure TTS engine is installed and configured in system settings.
  - Handle `SpeechUnavailableException` gracefully in UI.

**Section sources**
- [AndroidManifest.xml:8-24](file://androidApp/src/main/AndroidManifest.xml#L8-L24)
- [Speech.android.kt:134-172](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L134-L172)
- [Speech.android.kt:186-198](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L186-L198)

### Activity Lifecycle and Resource Management
- Symptom: Speech resources not cleaned up, memory leaks, or mic stays open.
- Causes:
  - Missing activity lifecycle callbacks.
  - Improper resource cleanup on app backgrounding.
- Actions:
  - Ensure `MainActivity.onStop()` calls `AppGraph.releaseSpeech()`.
  - Verify `SpeechController.release()` properly stops listening and cancels speech.
  - Check `ForegroundActivity` properly clears activity references.

**Section sources**
- [MainActivity.kt:31-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L31-L34)
- [SpeechController.kt:134-145](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L134-L145)
- [Speech.android.kt:299-331](file://shared/src/androidMain/kotlin/com/bonsai/chat/speech/Speech.android.kt#L299-L331)

### Debugging Techniques
- Log output:
  - Use Android logcat to capture logs from native libraries linked with `log`.
- Symbol inspection:
  - Use `nm`/`objdump` on `.so` to verify exported symbols and visibility.
- Stack traces:
  - Enable native crash reports and analyze stack traces for JNI boundaries.
- Profiling:
  - Profile generation loops and tokenizer calls to identify hotspots.
  - Monitor batch timing (~25 ms) and token throughput.
- Speech debugging:
  - Check system speech service availability and permissions.
  - Monitor TTS initialization timeouts and STT error codes.

[No sources needed since this section provides general guidance]

## Conclusion
The Android JNI implementation provides a clean, stable boundary between Kotlin and the llama.cpp engine via `bonsai_bridge.h`. The JNI layer handles initialization, registration, threading, and memory safely, while the bridge encapsulates session lifecycle, KV reuse, and streaming. Build configuration ties Gradle and CMake together to produce architecture-targeted binaries. The Android speech integration adds comprehensive voice I/O capabilities with proper permission handling, hardware feature detection, package visibility queries, and activity lifecycle management for resource cleanup. Following the troubleshooting steps ensures reliable deployment across Android devices and simplifies future upgrades to alternative forks by preserving the C ABI contract.