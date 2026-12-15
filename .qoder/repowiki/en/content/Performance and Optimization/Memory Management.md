# Memory Management

<cite>
**Referenced Files in This Document**
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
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
This document explains how Bonsai Chat manages memory across Kotlin and native layers, focusing on model loading/unloading lifecycle, caching behavior, low-memory handling, resource cleanup through the C ABI bridge, platform-specific memory monitoring, and best practices for large GGUF files and safe model switching. It also covers common memory-related issues such as OutOfMemoryError handling, native memory leak detection, and debugging techniques using platform tools.

## Project Structure
The memory-critical path spans three layers:
- Kotlin engine layer: orchestrates load/stream/cancel/unload with a single-threaded inference dispatcher.
- Native C ABI bridge: owns llama.cpp contexts and models, implements context-size fallback ladder, KV prefix reuse, and batched streaming.
- Platform layer: registers OS-level memory pressure callbacks and exposes device facts used by higher layers.

```mermaid
graph TB
subgraph "Kotlin Engine"
LLM["LlmEngine / LlamaLlmEngine"]
NATIVE_KT["LlamaNative (expect/actual)"]
end
subgraph "Native Bridge"
JNI["llama_jni.cpp"]
BRIDGE["bonsai_bridge.cpp / bonsai_bridge.h"]
LLAMA["llama.cpp (vendored)"]
end
subgraph "Platform"
ANDROID["Platform.android.kt"]
IOS["Platform.ios.kt"]
end
LLM --> NATIVE_KT
NATIVE_KT --> JNI
JNI --> BRIDGE
BRIDGE --> LLAMA
LLM --> ANDROID
LLM --> IOS
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L130)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

**Section sources**
- [LlamaLlmEngine.kt:26-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L130)
- [LlmEngine.kt:12-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L12-L46)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

## Core Components
- LlmEngine interface defines the contract for loading, streaming turns, cancellation, and unloading without exposing native types to app code.
- LlamaLlmEngine serializes all inference work onto one coroutine dispatcher permit, ensuring llama contexts are never decoded concurrently. It holds a single native handle and releases it on unload or when swapping models.
- The C ABI bridge encapsulates Session ownership over llama_model and llama_context, provides a context-size ladder on allocation failure, and ensures deterministic destruction via RAII.
- Platform implementations register OS memory-pressure callbacks and expose device facts (RAM, storage) that can inform policy decisions at higher layers.

Key responsibilities:
- Lifecycle: loadModel → streamTurn → cancel/unload.
- Caching: KV prefix reuse within a session; no cross-session cache is implemented.
- Pressure handling: Android onLowMemory/onTrimMemory and iOS didReceiveMemoryWarning notifications propagate to registered handlers.
- Cleanup: native_session destructor frees llama_context and llama_model; JNI forwards to bonsai_unload.

**Section sources**
- [LlmEngine.kt:12-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L12-L46)
- [LlamaLlmEngine.kt:26-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L130)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

## Architecture Overview
The memory management architecture enforces strict ownership and serialization:
- One inference dispatcher serializes all llama calls.
- A single native handle represents one loaded model and its context.
- Context creation uses a size ladder to avoid OOM during initialization.
- Generation reuses KV tokens when the prompt extends the previous sequence, avoiding redundant prefill.
- OS memory pressure events trigger registered handlers so higher layers can react (e.g., reduce context or unload).

```mermaid
sequenceDiagram
participant App as "App Layer"
participant Engine as "LlamaLlmEngine"
participant Native as "LlamaNative (expect/actual)"
participant JNI as "llama_jni.cpp"
participant Bridge as "bonsai_bridge.cpp"
participant OS as "OS Memory APIs"
App->>Engine : loadModel(modelPath, config)
Engine->>Native : load(path, nCtx, gpuLayers, flashAttn, kvQ8)
Native->>JNI : nativeLoad(...)
JNI->>Bridge : bonsai_load(...)
Bridge->>Bridge : context-size ladder (n_ctx, n_ctx/2, n_ctx/4)
Bridge-->>JNI : handle (>0) or 0
JNI-->>Native : handle
Native-->>Engine : handle
Engine-->>App : loaded
App->>Engine : streamTurn(history, params)
Engine->>Native : generate(handle, prompt, params)
Native->>JNI : nativeGenerate(...)
JNI->>Bridge : bonsai_generate(...)
Bridge-->>JNI : batch callback (~8 tokens / 25 ms)
JNI-->>Native : onBatch(byte[])
Native-->>Engine : GenEvent.Chunk
Engine-->>App : Flow<GenEvent>
OS-->>Engine : onLowMemory / didReceiveMemoryWarning
Engine->>Engine : run registered pressure handlers
```

**Diagram sources**
- [LlamaLlmEngine.kt:39-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L130)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

## Detailed Component Analysis

### Model Loading and Unloading Lifecycle
- Load:
  - Kotlin side validates handle state, then calls into native via LlamaNative.
  - JNI forwards to bonsai_load, which loads the GGUF model and creates a llama_context.
  - If context creation fails, the bridge retries with smaller n_ctx values (ladder), then returns 0 on exhaustion.
  - Kotlin throws an exception if handle is 0.
- Stream:
  - Prompt tokenization occurs; if longer than current context window, generation aborts early.
  - KV prefix reuse avoids re-prefilling unchanged prefixes.
  - Batches are emitted back to Kotlin via callback.
- Cancel:
  - Kotlin sets a cancellation flag; native loop checks it and flushes pending output before returning.
- Unload:
  - Kotlin cancels any running generation, calls native unload, and clears the handle.
  - Native Session destructor frees llama_context and llama_model deterministically.

```mermaid
flowchart TD
Start(["loadModel"]) --> CheckHandle{"handle == 0?"}
CheckHandle --> |Yes| CallNative["Call LlamaNative.load(...)"]
CheckHandle --> |No| UnloadOld["Unload existing handle"]
UnloadOld --> CallNative
CallNative --> CreateCtx{"Context created?"}
CreateCtx --> |No| Ladder["Retry with n_ctx/2, n_ctx/4"]
Ladder --> CreateCtx
CreateCtx --> |Yes| SetHandle["Set handle"]
CreateCtx --> |Exhausted| ThrowErr["Throw LlmException"]
SetHandle --> Ready(["Ready"])
```

**Diagram sources**
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)

**Section sources**
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:120-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L130)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [llama_jni.cpp:52-60](file://native/jni/llama_jni.cpp#L52-L60)

### Caching and KV Prefix Reuse
- Within a Session, the exact token list resident in the KV cache is tracked.
- If the new prompt’s token sequence starts with the cached prefix, only the suffix is decoded.
- Otherwise, the KV cache is cleared and rebuilt from scratch.
- No cross-session cache exists; each load creates a fresh Session.

```mermaid
flowchart TD
Enter(["generate()"]) --> Tokenize["Tokenize full prompt"]
Tokenize --> Compare{"Prompt starts with cached kv_tokens?"}
Compare --> |Yes| SkipPrefill["Skip prefill for matched prefix"]
Compare --> |No| ClearKV["Clear KV cache and reset kv_tokens"]
SkipPrefill --> Prefill["Prefill remaining tokens"]
ClearKV --> Prefill
Prefill --> Decode["Decode loop with sampler chain"]
Decode --> UpdateKV["Append generated tokens to kv_tokens"]
UpdateKV --> Emit["Emit batches (~8 tokens / 25 ms)"]
Emit --> Done{"EOG or max_tokens?"}
Done --> |No| Decode
Done --> |Yes| Flush["Flush pending text"]
Flush --> Exit(["Return generated count"])
```

**Diagram sources**
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

**Section sources**
- [bonsai_bridge.cpp:44-47](file://native/bridge/bonsai_bridge.cpp#L44-L47)
- [bonsai_bridge.cpp:247-271](file://native/bridge/bonsai_bridge.cpp#L247-L271)
- [bonsai_bridge.cpp:312-359](file://native/bridge/bonsai_bridge.cpp#L312-L359)

### Resource Cleanup and Native Deallocation
- Session destructor frees llama_context first, then llama_model.
- bonsai_unload deletes the Session object.
- JNI native_unload delegates to bonsai_unload.
- Kotlin unload cancels any active generation, then unloads and resets the handle.

```mermaid
classDiagram
class Session {
+llama_model* model
+llama_context* ctx
+const llama_vocab* vocab
+atomic<bool> cancel
+mutex mu
+vector<llama_token> kv_tokens
+~Session()
}
class LlamaLlmEngine {
-CoroutineDispatcher inferenceDispatcher
-Mutex loadMutex
-Long handle
+loadModel(...)
+streamTurn(...)
+cancel()
+unload()
}
class LlamaNative {
<<expect/actual>>
+load(...)
+unload(...)
+generate(...)
+cancel(...)
+lastError()
}
class JNIWrapper {
+nativeLoad(...)
+nativeUnload(...)
+nativeGenerate(...)
+nativeCancel(...)
}
LlamaLlmEngine --> LlamaNative : "calls"
LlamaNative --> JNIWrapper : "delegates"
JNIWrapper --> Session : "owns via handle"
```

**Diagram sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:172-176](file://native/bridge/bonsai_bridge.cpp#L172-L176)
- [llama_jni.cpp:143-145](file://native/jni/llama_jni.cpp#L143-L145)
- [LlamaLlmEngine.kt:120-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L130)

**Section sources**
- [bonsai_bridge.cpp:49-56](file://native/bridge/bonsai_bridge.cpp#L49-L56)
- [bonsai_bridge.cpp:172-176](file://native/bridge/bonsai_bridge.cpp#L172-L176)
- [llama_jni.cpp:143-145](file://native/jni/llama_jni.cpp#L143-L145)
- [LlamaLlmEngine.kt:120-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L130)

### Memory Pressure Handling Mechanisms
- Android:
  - Registers ComponentCallbacks2 to receive onLowMemory and onTrimMemory(TRIM_MEMORY_COMPLETE).
  - Exposes addPressureHandler and raisePressure to notify registered handlers.
- iOS:
  - Observes NSApplicationDidReceiveMemoryWarningNotification and invokes registered handlers.
- Higher layers can register handlers to reduce context size or unload models when pressure arrives.

```mermaid
flowchart TD
OSAndroid["Android onLowMemory / onTrimMemory"] --> Bootstrap["AndroidBootstrap.fire()"]
OSiOS["iOS didReceiveMemoryWarning"] --> Notif["NSNotificationCenter observer"]
Bootstrap --> Handlers["Registered pressure handlers"]
Notif --> Handlers
Handlers --> Policy["Reduce context / unload model / free buffers"]
```

**Diagram sources**
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

**Section sources**
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

### Platform-Specific Memory Monitoring
- Android:
  - deviceRamGb reads ActivityManager.MemoryInfo.totalMem.
  - storageInfo uses StatFs for free/total bytes.
  - onMemoryPressure wires into ComponentCallbacks2.
- iOS:
  - deviceRamGb reads NSProcessInfo.physicalMemory.
  - storageInfo uses NSURL volume capacity keys.
  - onMemoryPressure observes NSApplicationDidReceiveMemoryWarningNotification.

These primitives allow higher layers to adapt model configuration (e.g., contextTokens, quantizedKvCache) based on available RAM and storage.

**Section sources**
- [Platform.android.kt:60-76](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L60-L76)
- [Platform.android.kt:99-101](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L99-L101)
- [Platform.ios.kt:48-72](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L48-L72)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

### Best Practices for Large GGUF Files and Efficient I/O
- Store models outside iCloud backup on iOS to avoid bloat and ensure multi-GB weights remain local.
- Use app-private external directories on Android to avoid permission overhead and keep models durable across updates.
- Prefer streaming downloads and verify integrity with SHA-256 before loading.
- Choose quantized KV cache (q8_0) where supported to halve KV memory usage.
- Tune contextTokens conservatively; rely on the context-size ladder to recover from allocation failures.
- Avoid frequent model swaps while holding many handles; always call unload before load to prevent leaks.

[No sources needed since this section provides general guidance]

### Avoiding Memory Fragmentation During Model Switching
- Always cancel any active generation before unload to release decoder resources promptly.
- Ensure exactly one inference dispatcher serializes access to the native context.
- Keep a single handle per process lifetime unless switching models; on switch, unload the old handle immediately.
- Prefer reducing contextTokens rather than allocating multiple large contexts simultaneously.

**Section sources**
- [LlamaLlmEngine.kt:28-32](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L28-L32)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:120-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L130)

## Dependency Analysis
The memory-critical dependency chain is short and explicit:
- Kotlin engine depends on expect/actual LlamaNative.
- Android actual depends on JNI wrapper.
- JNI wrapper depends on the stable C ABI defined by bonsai_bridge.h.
- Bridge depends on vendored llama.cpp (third-party).

```mermaid
graph LR
LLM["LlamaLlmEngine.kt"] --> LN["LlamaNative.kt"]
LN --> LNA["LlamaNative.android.kt"]
LNA --> JNI["llama_jni.cpp"]
JNI --> BRH["bonsai_bridge.h"]
JNI --> BRC["bonsai_bridge.cpp"]
BRC --> LLAMA["llama.cpp (vendored)"]
```

**Diagram sources**
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Performance Considerations
- Serialization: All llama calls run on a single-permit dispatcher to avoid concurrent decode and undefined behavior.
- Batch emission: Native batching (~8 tokens or ~25 ms) reduces UI churn; Kotlin further conflates for smooth frames.
- KV reuse: Exact prefix matching avoids unnecessary prefill and saves both time and memory.
- Context ladder: Automatic fallback on allocation failure prevents crashes under tight memory conditions.
- Quantized KV cache: q8_0 halves KV memory footprint on platforms where it is safe.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and remedies:
- OutOfMemoryError during load:
  - Verify contextTokens and GPU layers; rely on the context-size ladder.
  - Enable quantized KV cache where supported.
  - On Android, check onLowMemory/onTrimMemory paths; on iOS, observe didReceiveMemoryWarning.
- Native memory leaks:
  - Ensure every load has a corresponding unload; always cancel before unload.
  - Confirm Session destructor runs (handles non-zero).
  - Validate JNI string and array lifetimes around template and stop tags.
- Debugging techniques:
  - Android: use adb shell dumpsys meminfo and systrace/perfetto to correlate load/unload with heap spikes.
  - iOS: Instruments Allocations/Memory Graph to inspect native allocations and UIKit warnings.
  - Inspect last error messages returned from the native bridge after failed operations.

**Section sources**
- [LlamaLlmEngine.kt:53-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L53-L55)
- [LlamaLlmEngine.kt:120-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L120-L130)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [llama_jni.cpp:147-149](file://native/jni/llama_jni.cpp#L147-L149)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

## Conclusion
Bonsai Chat’s memory management centers on strict ownership, single-threaded inference, and robust fallbacks. The native bridge guarantees deterministic cleanup of llama.cpp resources, while the Kotlin engine coordinates lifecycle and reacts to OS memory pressure. By tuning context size, leveraging KV reuse, and following the unload-before-load discipline, the app minimizes fragmentation and avoids leaks even under heavy model-switching workloads.

[No sources needed since this section summarizes without analyzing specific files]