# Troubleshooting and FAQ

<cite>
**Referenced Files in This Document**
- [native/PIN.md](file://native/PIN.md)
- [native/CMakeLists.txt](file://native/CMakeLists.txt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [native/bridge/bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [native/jni/llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)
- [native/tools/fetch-sha256sums.sh](file://native/tools/fetch-sha256sums.sh)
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
This document provides comprehensive troubleshooting guidance for Bonsai Chat development and deployment. It focuses on native build issues, runtime model loading failures, memory exhaustion, inference timeouts, native crashes, memory leaks, performance bottlenecks, model compatibility and quantization formats, hardware requirements, the native dependency pinning system, upgrade procedures for llama.cpp versions, diagnostic tools, log analysis techniques, reporting procedures, and network-related issues during model downloads and web search functionality.

## Project Structure
Bonsai Chat is a Kotlin Multiplatform project with:
- A shared Kotlin layer that orchestrates model selection, downloading, chat UI, and engine usage.
- A narrow C ABI bridge over llama.cpp that both Android JNI and iOS cinterop consume.
- Native build configuration via CMake (Android) and an iOS script producing an xcframework.
- A pinned llama.cpp submodule (stock) and a gated fork path for advanced quantizations.

```mermaid
graph TB
subgraph "Kotlin Shared"
MC["ModelCatalog.kt"]
ENG["LlamaLlmEngine.kt"]
end
subgraph "Native Bridge"
H["bonsai_bridge.h"]
CPP["bonsai_bridge.cpp"]
JNI["llama_jni.cpp"]
end
subgraph "Native Build"
CMAKE["CMakeLists.txt"]
GRADLE["shared/build.gradle.kts"]
TOML["libs.versions.toml"]
PIN["PIN.md"]
end
MC --> ENG
ENG --> JNI
JNI --> CPP
CPP --> H
CMAKE --> CPP
GRADLE --> CMAKE
TOML --> GRADLE
PIN --> CMAKE
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

## Core Components
- Model catalog defines downloadable GGUF files, sizes, and SHA256 checksums; it also encodes minimum RAM requirements and experimental flags.
- The LLM engine serializes access to the native context, handles streaming generation, cancellation, and error propagation.
- The native bridge exposes a stable C ABI for load/unload, template application, generate/cancel, and last-error retrieval.
- The Android JNI wrapper registers native methods and bridges callbacks from native to Kotlin.

Key responsibilities:
- Model selection and file resolution: [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- Engine lifecycle and streaming: [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- C ABI contract: [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- Bridge implementation: [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- JNI registration and callback handling: [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

## Architecture Overview
The runtime flow connects Kotlin to native through a narrow C ABI. The engine ensures single-threaded inference, while the bridge manages session state, KV cache reuse, tokenization, sampling, batching, and streaming.

```mermaid
sequenceDiagram
participant App as "App Layer"
participant Engine as "LlamaLlmEngine.kt"
participant JNI as "llama_jni.cpp"
participant Bridge as "bonsai_bridge.cpp"
participant Llama as "llama.cpp"
App->>Engine : loadModel(modelPath, config)
Engine->>JNI : nativeLoad(path, n_ctx, n_gpu_layers, flash_attn, kv_q8)
JNI->>Bridge : bonsai_load(...)
Bridge->>Llama : llama_model_load_from_file(...)
Llama-->>Bridge : model handle
Bridge-->>JNI : session handle
JNI-->>Engine : handle
App->>Engine : streamTurn(history, params)
Engine->>JNI : nativeApplyTemplate(...)
JNI->>Bridge : bonsai_apply_template(...)
Bridge-->>JNI : prompt string
JNI-->>Engine : prompt
Engine->>JNI : nativeGenerate(handle, prompt, params, callback)
JNI->>Bridge : bonsai_generate(handle, prompt, params, batch_cb, user)
Bridge->>Llama : tokenize + prefill + decode loop
Bridge-->>JNI : batch_cb(utf8, len)
JNI-->>Engine : onBatch(bytes)
Bridge-->>JNI : tokens generated or -1
JNI-->>Engine : result
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

## Detailed Component Analysis

### Native Build and Submodule Pinning
- CMake enforces llama.cpp presence and builds only required components. It links the static bridge against llama and sets platform-specific options.
- Android uses externalNativeBuild with specific ABIs and STL settings; iOS uses a separate script to produce a framework containing the static bridge.
- The fork upgrade path is documented: swap the submodule pointer to the PrismML fork branch and rebuild; no Kotlin changes are needed because the public C API remains stable.

Common build issues and fixes:
- Missing llama.cpp submodule: ensure initialization before building.
- Incorrect CMake version or missing variables: align with the configured minimum version and required flags.
- iOS linking errors: verify the prebuilt static library exists and is linked via force_load.
- Android ABI mismatches: confirm abiFilters include arm64-v8a and x86_64.

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

### Model Catalog and Quantization Compatibility
- The catalog maps model IDs to Hugging Face repos, stock Q2_0 files (mainline-compatible), and optional fork-only PQ2_0/MTP files.
- Minimum RAM per model is enforced; experimental models require explicit opt-in.
- SHA256 checksums are maintained centrally; a helper script fetches published sums for manual review and insertion.

Compatibility notes:
- Stock build loads Q2_0 GGUF files via mainline llama.cpp.
- Fork-only PQ2_0 and PTQ1_0 packings plus MTP speculative decoding require enabling the fork and flipping the catalog accordingly after passing the two-stage gate.

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [native/tools/fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

### Engine Lifecycle and Streaming
- The engine serializes all inference operations using a limited parallelism dispatcher to guarantee thread-safety of the native context.
- Loading unloads any existing handle, then calls into JNI to create a new session; errors propagate via exceptions carrying the last native error message.
- Streaming batches tokens at ~8 tokens or 25 ms intervals; cancellation flips a native flag and closes the flow safely.

Runtime pitfalls:
- Concurrent decode attempts will deadlock due to limitedParallelism(1).
- Prompt exceeding context window triggers an error; the native layer implements a context-size ladder fallback during allocation.

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [native/bridge/bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

### Native Bridge Contract and Implementation
- The C ABI defines generation parameters, batch callback, load/unload, template application, cancel, and last-error retrieval.
- Session management includes model/context pointers, vocabulary, cancellation flag, mutex, and exact KV prefix tracking for reuse.
- Generation performs tokenization, prefill, sampler chain construction, decode loop, stop-tag detection, and UTF-8 safe batching.

Error handling:
- Thread-local last error messages are set on failures such as invalid arguments, tokenization errors, context creation failure, and decode errors.
- The Kotlin layer surfaces these via exception messages or GenEvent.Error payloads.

**Section sources**
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

### JNI Wrapper and Callback Handling
- Eagerly registers native methods against the expected Kotlin class and callback interface.
- Manages JNIEnv attachment/detachment and local frames when invoking Kotlin callbacks from native threads.
- Converts arrays of roles/contents and stop tags into C strings, constructs generation parameters, and invokes the bridge.

Common JNI issues:
- Method ID lookup failures during JNI_OnLoad indicate mismatched signatures or missing classes.
- Local frame overflow or missing DetachCurrentThread can cause crashes; the code guards against these by pushing/popping local frames and detaching when attached.

**Section sources**
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

## Dependency Analysis
The build depends on:
- Kotlin Multiplatform toolchain and Compose Multiplatform artifacts.
- Ktor client implementations per platform (OkHttp for Android, Darwin for iOS).
- Coroutines and serialization libraries.
- Native llama.cpp submodule and ggml backends built via CMake.

Version constraints:
- Kotlin must be compatible with Compose Multiplatform’s klib ABI.
- AGP and Android compile SDK minors are split; ensure the correct platform is installed.

```mermaid
graph LR
TOML["libs.versions.toml"] --> GRADLE["shared/build.gradle.kts"]
GRADLE --> ANDROID["Android Build"]
GRADLE --> IOS["iOS Build"]
ANDROID --> CMAKE["native/CMakeLists.txt"]
IOS --> XCFRAMEWORK["ios/build-llama-xcframework.sh"]
CMAKE --> LLAMA["llama.cpp (submodule)"]
XCFRAMEWORK --> LLAMA
```

**Diagram sources**
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

**Section sources**
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)

## Performance Considerations
- Inference is serialized to a single dispatcher to avoid concurrent decode on the same native context.
- Batching emits complete UTF-8 batches approximately every 8 tokens or 25 ms; this balances responsiveness and throughput.
- Context size ladder reduces allocation failures by trying n_ctx, n_ctx/2, n_ctx/4 down to a minimum.
- KV cache prefix reuse avoids re-evaluating unchanged prefixes across turns.
- Sampler chain supports temperature, top-k, top-p, min-p, penalties, and greedy mode when temperature is zero.

Optimization tips:
- Tune context window and GPU layers according to device capabilities.
- Use quantized KV cache where appropriate to reduce memory pressure.
- Avoid excessively large prompts; they exceed context windows and trigger errors.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Build Problems

#### Native Compilation Errors
Symptoms:
- CMake fails to find llama.cpp or reports missing submodule.
- Linker errors for missing symbols in the bridge or JNI.
- iOS framework linking fails due to missing static library.

Diagnosis and fixes:
- Initialize and update submodules before building.
- Verify CMake minimum version and required flags match the configuration.
- Ensure the prebuilt static library exists for iOS and is linked via force_load.
- Confirm Android abiFilters include arm64-v8a and x86_64.

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)

#### Dependency Conflicts
Symptoms:
- Kotlin/Native compiler refuses to read Compose klibs due to ABI mismatch.
- AGP/SDK minor version incompatibilities.

Diagnosis and fixes:
- Align Kotlin version with Compose Multiplatform’s klib ABI requirements.
- Install the required Android platform minor version via sdkmanager.

**Section sources**
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)

#### Platform-Specific Issues
Symptoms:
- Android build fails with STL or ABI errors.
- iOS build cannot locate the bridge static library.

Diagnosis and fixes:
- Set c++_static STL and enable BONSAI_ANDROID as configured.
- Rebuild the iOS xcframework and ensure the static archive path matches the linker option.

**Section sources**
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

### Runtime Errors

#### Model Loading Failures
Symptoms:
- Exception indicating model load failed with last error message.
- Context creation failure even after ladder fallback.

Diagnosis and fixes:
- Check the model path and file integrity (size and SHA256 if available).
- Reduce context size or disable GPU layers to fit device memory.
- Verify the model quantization matches the build (stock Q2_0 vs fork PQ2_0/MTP).

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [native/bridge/bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

#### Memory Exhaustion
Symptoms:
- Out-of-memory during context allocation or decode.
- Frequent GC pressure or app crashes under heavy conversation history.

Diagnosis and fixes:
- Lower n_ctx and n_gpu_layers; enable quantized KV cache.
- Keep conversation history concise; trim long prompts.
- Unload models promptly when switching contexts.

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [native/bridge/bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)

#### Inference Timeouts
Symptoms:
- Long delays before first token or slow streaming.
- Stalls during prefill or decode loops.

Diagnosis and fixes:
- Reduce max_tokens and prompt length.
- Disable unnecessary features like flash attention if not beneficial on your device.
- Monitor stop tags to prevent runaway generation.

**Section sources**
- [native/bridge/bonsai_bridge.cpp:210-362](file://native/bridge/bonsai_bridge.cpp#L210-L362)

### Debugging Native Crashes, Memory Leaks, and Performance Bottlenecks

#### Native Crashes
Likely causes:
- Invalid handle passed to bridge functions.
- JNI method ID lookup failures.
- Local frame overflow or missing DetachCurrentThread.

Mitigations:
- Validate handles before calling bridge functions.
- Inspect JNI_OnLoad logs for missing classes or method IDs.
- Ensure local frames are pushed/popped around JNI calls.

**Section sources**
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

#### Memory Leaks
Potential sources:
- Strings allocated by bridge not freed.
- Sessions not unloaded properly.

Mitigations:
- Always call unload after use.
- Free strings returned by apply_template via the provided free function.

**Section sources**
- [native/bridge/bonsai_bridge.cpp:178-198](file://native/bridge/bonsai_bridge.cpp#L178-L198)
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt:120-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L130)

#### Performance Bottlenecks
Indicators:
- Slow first-token latency.
- Low tokens-per-second during streaming.

Mitigations:
- Adjust batch size and context ladder.
- Use quantized KV cache and appropriate GPU layers.
- Avoid excessive prompt lengths; leverage KV prefix reuse.

**Section sources**
- [native/bridge/bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [native/bridge/bonsai_bridge.cpp:210-362](file://native/bridge/bonsai_bridge.cpp#L210-L362)

### Model Compatibility, Quantization Formats, and Hardware Requirements

- Stock build loads Q2_0 GGUF files compatible with mainline llama.cpp.
- Fork-only PQ2_0 and PTQ1_0 packings plus MTP speculative decoding require enabling the fork and flipping the catalog after passing the two-stage gate.
- Minimum RAM per model is defined in the catalog; choose models appropriate for device capability.

Upgrade procedure:
- Ensure stock-path smoke test passes.
- Build with the fork and run the same smoke test on Android and iOS.
- Only then flip the catalog to PQ2_0 files.

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

### Native Dependency Pinning and Upgrade Procedures

- The stock llama.cpp submodule is pinned to a specific commit for MVP compatibility.
- The fork is not yet enabled; its branch and upgrade gate are documented.
- Upgrading requires swapping the submodule pointer and rebuilding; no Kotlin changes are necessary due to the stable C ABI.

Steps:
- Update the submodule pointer to the desired commit.
- Rebuild Android and iOS targets.
- Run smoke tests on both platforms before flipping the catalog.

**Section sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

### Diagnostic Tools and Log Analysis

Tools:
- Last error retrieval from the bridge returns a non-null message describing the failure.
- Kotlin engine wraps native errors in exceptions or events for UI display.

Log analysis techniques:
- Capture last error immediately after load/generate failures.
- Inspect JNI registration logs for method ID issues.
- Monitor streaming events for partial outputs and termination conditions.

Reporting procedures:
- Include device OS version, model ID, quantization type, context size, GPU layers, and full last error message.
- Attach stack traces from Kotlin exceptions and any native crash logs.

**Section sources**
- [native/bridge/bonsai_bridge.h:55-56](file://native/bridge/bonsai_bridge.h#L55-L56)
- [shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)

### Network-Related Issues During Model Downloads and Web Search

Download diagnostics:
- Verify repository URLs and filenames in the catalog.
- Use the SHA256 helper script to refresh checksums and validate downloaded files.
- Check HTTP status codes and response bodies for metadata parsing failures.

Web search considerations:
- Ensure platform-specific Ktor clients are correctly configured (OkHttp for Android, Darwin for iOS).
- Validate network permissions and proxy settings on the device.

**Section sources**
- [native/tools/fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)

## Conclusion
This guide consolidates common build, runtime, and networking issues for Bonsai Chat, along with diagnostic strategies and upgrade procedures. By following the structured checks and leveraging the stable C ABI and pinned dependencies, most problems can be resolved efficiently. For persistent issues, collect detailed logs and environment information to facilitate effective bug reporting.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Quick Reference: Key Paths and Responsibilities
- Model catalog and quantization mapping: [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)
- Engine lifecycle and streaming: [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- C ABI contract: [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- Bridge implementation: [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- JNI wrapper: [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- Native build configuration: [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- Gradle and version pins: [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93), [libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- Dependency pin and upgrade gate: [PIN.md:1-11](file://native/PIN.md#L1-L11)
- SHA256 helper script: [fetch-sha256sums.sh:1-34](file://native/tools/fetch-sha256sums.sh#L1-L34)

[No sources needed since this section aggregates previously referenced paths]