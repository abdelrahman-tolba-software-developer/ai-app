# Profiling and Monitoring

<cite>
**Referenced Files in This Document**
- [PIN.md](file://native/PIN.md)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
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
This document explains how to profile and monitor Bonsai Chat performance across Kotlin and native layers. It covers the built-in logging surface, Android Studio Profiler and Xcode Instruments usage for CPU/memory analysis, custom metrics collection for key performance indicators (time-to-first-token, tokens-per-second, memory peaks, battery drain), crash reporting and error tracking, benchmarking inference speed across model quantizations and device configurations, debugging techniques for native code issues (including llama.cpp integration), and setting up continuous performance monitoring in CI/CD pipelines.

The app uses a narrow C ABI over llama.cpp exposed by bonsai_bridge, with an Android JNI wrapper and a Kotlin expect/actual bridge. The stock llama.cpp is pinned; a PrismML fork can be enabled later without changing this layer.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)

## Project Structure
At the boundary between Kotlin and native code, profiling and monitoring touch these areas:
- Native bridge: C ABI over llama.cpp that owns session state, tokenization, sampling, KV cache reuse, and streaming batch callbacks.
- Android JNI: thin wrapper registering native methods and bridging UTF-8 batches into Kotlin lambdas.
- Kotlin expect/actual: platform-neutral interface for loading models, applying templates, generating text, canceling, and retrieving last errors.
- App graph: orchestrates model loading, GPU/KV settings, and memory pressure handling.

```mermaid
graph TB
subgraph "Kotlin"
A["AppGraph<br/>orchestration"]
B["LlamaNative (expect)<br/>platform-neutral API"]
C["LlamaNative.android (actual)<br/>JNI shell"]
end
subgraph "Native"
D["llama_jni.cpp<br/>JNI registration + batch callback"]
E["bonsai_bridge.cpp<br/>session, tokenize, decode, sample"]
F["bonsai_bridge.h<br/>C ABI contract"]
G["llama.cpp (vendored)<br/>third-party engine"]
end
A --> B
B --> C
C --> D
D --> E
E --> F
E --> G
```

**Diagram sources**
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Core Components
- Native C ABI (bonsai_bridge): Defines generation parameters, streaming batch callback, load/unload, template application, generate/cancel, and thread-local last error. This is the stability boundary between Kotlin and native.
- Session management (bonsai_bridge.cpp): Holds model/context/vocab, cancellation flag, mutex, and exact KV prefix tokens for reuse. Implements context-size ladder fallback on allocation failure.
- Generation loop (bonsai_bridge.cpp): Tokenizes prompt, prefill, sampler chain, streaming flush logic (~8 tokens or ~25 ms), stop-tag detection, and KV cache updates.
- Android JNI (llama_jni.cpp): Registers native methods, converts arrays, builds params, invokes generate, and bridges UTF-8 batches via a Java callback.
- Kotlin bridge (LlamaNative.*): Exposes synchronous load/template/generate/cancel/unload/lastError to shared code; Android actual loads libbonsai and maps types.

Key profiling hooks available today:
- Thread-local last error string surfaced through lastError().
- Streaming batch callback boundaries where time-to-first-token and per-batch timing can be measured.
- Context-size ladder and KV reuse paths that affect memory and latency.

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [llama_jni.cpp:15-50](file://native/jni/llama_jni.cpp#L15-L50)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)

## Architecture Overview
The runtime path for a generation call spans Kotlin to native and back with streaming batches.

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant AG as "AppGraph"
participant KN as "LlamaNative (Kotlin)"
participant JNI as "llama_jni.cpp"
participant BR as "bonsai_bridge.cpp"
participant LL as "llama.cpp"
UI->>AG : "ensureModelLoaded()"
AG->>KN : "loadModel(path, config)"
KN->>JNI : "nativeLoad(...)"
JNI->>BR : "bonsai_load(...)"
BR->>LL : "llama_model_load_from_file / llama_init_from_model"
LL-->>BR : "model + context handles"
BR-->>JNI : "handle > 0"
JNI-->>KN : "handle"
UI->>AG : "chat turn"
AG->>KN : "generate(handle, prompt, params, onBatch)"
KN->>JNI : "nativeGenerate(..., callback)"
JNI->>BR : "bonsai_generate(..., batch_cb)"
BR->>LL : "tokenize/prefill/decode/sampler"
loop streaming
BR-->>JNI : "batch_cb(utf8 bytes)"
JNI-->>KN : "onBatch(bytes)"
KN-->>UI : "append partial text"
end
BR-->>JNI : "generated count"
JNI-->>KN : "count"
```

**Diagram sources**
- [AppGraph.kt:119-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L119-L133)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:23-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L63)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

## Detailed Component Analysis

### Native Bridge and Generation Loop
The native bridge encapsulates session state, tokenization, prefill, sampling, and streaming. It exposes a stable C ABI so the same Kotlin layer works on Android and iOS.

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
+bonsai_load(...)
+bonsai_unload(...)
+bonsai_apply_template(...)
+bonsai_free_string(...)
+bonsai_generate(...)
+bonsai_cancel(...)
+bonsai_last_error()
}
class LlamaJNI {
+nativeLoad(...)
+nativeApplyTemplate(...)
+nativeGenerate(...)
+nativeCancel(...)
+nativeUnload(...)
+nativeLastError()
}
class LlamaNative_KT {
+load(...)
+applyTemplate(...)
+generate(...)
+cancel(...)
+unload(...)
+lastError()
}
LlamaNative_KT --> LlamaJNI : "calls"
LlamaJNI --> BonsaiBridge : "delegates"
BonsaiBridge --> Session : "manages"
```

**Diagram sources**
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)

#### Generation Flowchart
```mermaid
flowchart TD
Start(["Entry: bonsai_generate"]) --> Validate["Validate handle, params, callback"]
Validate --> Tokenize["Tokenize full prompt"]
Tokenize --> CheckCtx{"Prompt fits n_ctx?"}
CheckCtx --> |No| ErrCtx["Set error: prompt too long"] --> ReturnErr(["Return -1"])
CheckCtx --> |Yes| Prefill["Prefill tokens (with KV reuse if possible)"]
Prefill --> SamplerInit["Build sampler chain"]
SamplerInit --> LoopStart{"More tokens & not cancelled?"}
LoopStart --> |No| FlushAll["Flush pending"] --> ReturnCount(["Return generated count"])
LoopStart --> Sample["Sample next token"]
Sample --> Decode["llama_decode(batch=1)"]
Decode --> Append["Append piece to pending/response"]
Append --> StopCheck{"Stop tag reached or EOG?"}
StopCheck --> |Yes| Done["Mark done"]
StopCheck --> |No| BatchCheck{"8 tokens or >=25ms?"}
BatchCheck --> |Yes| Flush["Flush complete UTF-8 chunk"]
BatchCheck --> |No| LoopStart
Flush --> LoopStart
Done --> FlushAll
```

**Diagram sources**
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

**Section sources**
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

### Android JNI Wrapper
The JNI layer registers native methods eagerly, constructs parameter structs, and bridges UTF-8 batches into Kotlin lambdas using a local-frame-safe callback.

```mermaid
sequenceDiagram
participant KT as "LlamaNative.android"
participant JNI as "llama_jni.cpp"
participant BR as "bonsai_bridge.cpp"
KT->>JNI : "nativeGenerate(prompt, params, callback)"
JNI->>JNI : "build bonsai_gen_params"
JNI->>BR : "bonsai_generate(..., batch_cb, user)"
loop streaming
BR-->>JNI : "batch_cb(utf8 bytes)"
JNI->>JNI : "attach thread if needed, PushLocalFrame"
JNI-->>KT : "callback.onBatch(bytes)"
end
BR-->>JNI : "generated count"
JNI-->>KT : "return count"
```

**Diagram sources**
- [llama_jni.cpp:15-50](file://native/jni/llama_jni.cpp#L15-L50)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [LlamaNative.android.kt:38-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L63)

**Section sources**
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)

### Kotlin Expect/Actual Bridge
The expect object defines the platform-neutral API used by shared code. The Android actual loads libbonsai and forwards calls to JNI natives.

```mermaid
classDiagram
class LlamaNative_Expect {
+load(path, nCtx, nGpuLayers, flashAttn, kvQ8) Long
+applyTemplate(handle, roles, contents, addGenPrompt) String
+generate(handle, prompt, params, onBatch) Int
+cancel(handle) void
+unload(handle) void
+lastError() String
}
class LlamaNative_Actual_Android {
-available : Boolean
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
LlamaNative_Expect <|.. LlamaNative_Actual_Android : "actual"
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)

### App Graph Integration and Memory Pressure
AppGraph initializes components, decides model configuration based on device RAM, and reacts to memory pressure by canceling and unloading the engine.

```mermaid
flowchart TD
Init["AppGraph.init()"] --> Build["Create SettingsStore, Downloader, Repos, Engine, ChatViewModel"]
Build --> Reconcile["downloadRepo.reconcile(deviceRamGb)"]
Reconcile --> PressureHook["Register onMemoryPressure handler"]
PressureHook --> Ready["ensureModelLoaded() on first turn"]
Ready --> Config["Select n_ctx, gpuLayers, flashAttn, kvQ8"]
Config --> Load["engine.loadModel(path, config)"]
```

**Diagram sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [AppGraph.kt:119-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L119-L133)

**Section sources**
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)

## Dependency Analysis
- Stock vs Fork: The native dependency pin documents the stock llama.cpp commit and the future PrismML fork. Enabling the fork requires only a submodule swap and rebuild because the public C API remains unchanged.
- Stability Boundary: bonsai_bridge.h defines the contract; Kotlin and JNI depend on it, not on internal llama.cpp headers.

```mermaid
graph LR
K["Kotlin LlamaNative"] --> J["llama_jni.cpp"]
J --> H["bonsai_bridge.h"]
H --> Cpp["bonsai_bridge.cpp"]
Cpp --> Lc["llama.cpp (stock or fork)"]
```

**Diagram sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [llama_jni.cpp:1-10](file://native/jni/llama_jni.cpp#L1-L10)

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Performance Considerations
- Time-to-first-token (TTFT): Measure from when generate starts until the first onBatch callback returns. Use the streaming boundary at ~8 tokens or ~25 ms as your measurement window.
- Tokens-per-second (TPS): Count tokens generated and divide by total generation time. Track both prefill and decode phases separately to identify bottlenecks.
- Memory usage peaks: Monitor peak RSS during load and generation. The context-size ladder may reduce n_ctx on failure; observe which rung succeeds.
- Battery drain: Correlate TPS and TTFT with power draw. Prefer lower n_ctx and quantized KV cache where acceptable.
- GPU offload: On iOS Metal, all layers are offloaded; on Android CPU, keep f16 KV until the fork lands. Tune n_gpu_layers accordingly.
- KV reuse: Exact prefix reuse avoids re-decoding common prompts; verify that kv_tokens matches the prompt prefix to maximize reuse.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Built-in Logging and Error Tracking
- Last error: Access thread-local last error via lastError() after any native call. Errors include model load failures, tokenization sizing/failure, prompt exceeding context window, and decode failures.
- Streaming boundaries: Each onBatch callback represents a complete UTF-8 chunk; use these to detect partial outputs and stop-tag trimming behavior.

Practical steps:
- After load/template/generate, always check lastError() before proceeding.
- Log the handle, prompt length, n_ctx, and whether KV reuse was applied.
- For crashes, capture stack traces around JNI entry points and native callbacks.

**Section sources**
- [bonsai_bridge.cpp:133-170](file://native/bridge/bonsai_bridge.cpp#L133-L170)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)
- [llama_jni.cpp:147-149](file://native/jni/llama_jni.cpp#L147-L149)
- [LlamaNative.android.kt:63-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L63-L63)

### Android Studio Profiler
- CPU hotspots: Profile the generation loop and JNI transitions. Look for heavy work in llama_decode and tokenizer calls.
- Memory allocations: Inspect allocations in JNI string conversions and batch callbacks. Ensure local frames are properly managed.
- Network and I/O: If downloading models, correlate download progress with memory spikes.

### Xcode Instruments
- CPU/Sampling: Identify hotspots in native code during generation.
- Allocations/Memory Leaks: Watch for leaks in native sessions or JNI references.
- Energy: Correlate energy impact with n_gpu_layers and n_ctx choices.

### Debugging Native Code (GDB/LLDB)
- Breakpoints: Set breakpoints at bonsai_load, bonsai_generate, and batch_cb to inspect handles and parameters.
- Threads: Verify thread attachment/detachment in the JNI callback path.
- Memory corruption: Use AddressSanitizer or LeakSanitizer in native builds to catch buffer overruns and invalid frees.

### Continuous Performance Monitoring in CI/CD
- Baseline metrics: Record TTFT, TPS, peak memory, and load time for each model quantization and device configuration.
- Regression gates: Fail builds if TPS drops beyond a threshold or if TTFT increases beyond a limit compared to baseline.
- Device matrix: Run on representative Android and iOS devices with varying RAM and GPU capabilities.

[No sources needed since this section provides general guidance]

## Conclusion
Bonsai Chat’s performance instrumentation centers on the stable C ABI over llama.cpp, the Android JNI wrapper, and the Kotlin expect/actual bridge. Today, you can measure streaming boundaries, track last errors, and tune model configuration via AppGraph. Extend the bridge to emit richer telemetry (TTFT, TPS, memory peaks, battery rate) and integrate those metrics into CI/CD to catch regressions early. When enabling the PrismML fork, rely on the unchanged public C API to minimize changes while unlocking new quantizations and speculative decoding features.

[No sources needed since this section summarizes without analyzing specific files]