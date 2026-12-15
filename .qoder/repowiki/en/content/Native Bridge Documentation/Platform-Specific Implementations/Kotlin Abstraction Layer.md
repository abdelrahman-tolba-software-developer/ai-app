# Kotlin Abstraction Layer

<cite>
**Referenced Files in This Document**
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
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
10. [Appendices](#appendices)

## Introduction
This document explains the Kotlin abstraction layer that provides platform-independent access to native inference functionality. The layer uses Kotlin’s expect/actual mechanism so that shared code calls a single, stable API while Android and iOS supply their own implementations. At the core is a narrow C ABI defined by the bridge header; both platforms call into the same functions, which makes swapping the underlying llama.cpp implementation possible without changing Kotlin.

The documentation covers:
- How the expect/actual pattern isolates platform differences
- The interface design, method signatures, parameter types, and return value handling
- Error propagation from native code through JNI/cinterop back to Kotlin
- How higher-level components use the abstraction
- Testing strategies for platform-agnostic code and mocking approaches for native dependencies

## Project Structure
The abstraction spans three layers:
- Shared Kotlin contract: common definitions used by all platforms
- Platform-specific Kotlin actuals: Android JNI wrapper and iOS cinterop wrapper
- Native C/C++ bridge: the stability boundary over llama.cpp

```mermaid
graph TB
subgraph "Shared Kotlin"
LLM["LlmEngine.kt"]
ENGINE["LlamaLlmEngine.kt"]
BRIDGE_API["LlamaNative.kt<br/>expect object + data classes"]
end
subgraph "Android"
AND_ACTUAL["LlamaNative.android.kt<br/>JNI shell"]
JNI["llama_jni.cpp<br/>RegisterNatives"]
end
subgraph "iOS"
IOS_ACTUAL["LlamaNative.ios.kt<br/>cinterop shell"]
end
subgraph "Native Bridge"
HEADER["bonsai_bridge.h<br/>C ABI"]
IMPL["bonsai_bridge.cpp<br/>llama.cpp session"]
end
LLM --> ENGINE
ENGINE --> BRIDGE_API
BRIDGE_API --> AND_ACTUAL
BRIDGE_API --> IOS_ACTUAL
AND_ACTUAL --> JNI
IOS_ACTUAL --> HEADER
JNI --> HEADER
HEADER --> IMPL
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)

## Core Components
- Expect/actual contract:
  - Common interface and data types are declared once in shared code.
  - Android and iOS provide actual implementations that call into their respective native bindings.
- Native bridge:
  - A minimal C ABI defines the exact surface between Kotlin and native code.
  - Both JNI (Android) and cinterop (iOS) implement this ABI.
- Engine layer:
  - Higher-level engine wraps the native bridge with coroutines, flow, cancellation, and error mapping.

Key responsibilities:
- LlamaNative: declare the unified API and platform-specific loading details
- bonsai_* C ABI: define the stable contract across platforms
- JNI and cinterop: translate Kotlin types to C types and back
- LlmEngine/LlamaLlmEngine: orchestrate lifecycle, threading, streaming, and errors

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)

## Architecture Overview
The abstraction isolates platform differences behind a small Kotlin interface. The rest of the application interacts only with the engine interface. Native behavior is reached via a stable C ABI.

```mermaid
sequenceDiagram
participant App as "App Code"
participant Engine as "LlamaLlmEngine"
participant Bridge as "LlamaNative (expect)"
participant Actual as "Platform Actual"
participant Native as "bonsai_* C ABI"
participant Model as "llama.cpp Session"
App->>Engine : loadModel(path, config)
Engine->>Bridge : load(...)
Bridge->>Actual : load(...)
Actual->>Native : bonsai_load(...)
Native-->>Actual : handle or 0
Actual-->>Bridge : handle or 0
Bridge-->>Engine : handle or 0
Engine->>Engine : map 0 -> LlmException(lastError)
App->>Engine : streamTurn(history, params)
Engine->>Bridge : applyTemplate(...)
Bridge->>Actual : applyTemplate(...)
Actual->>Native : bonsai_apply_template(...)
Native-->>Actual : template string
Actual-->>Bridge : template string
Bridge-->>Engine : template string
Engine->>Bridge : generate(handle, prompt, params, onBatch)
Bridge->>Actual : generate(...)
Actual->>Native : bonsai_generate(..., batch_cb)
loop Batches
Native-->>Actual : UTF-8 bytes
Actual-->>Bridge : String chunk
Bridge-->>Engine : Chunk event
end
Native-->>Actual : generated count or -1
Actual-->>Bridge : int
Bridge-->>Engine : int
Engine->>Engine : Done or Error(lastError)
```

**Diagram sources**
- [LlamaLlmEngine.kt:39-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L130)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:23-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L63)
- [LlamaNative.ios.kt:34-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L109)
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)

## Detailed Component Analysis

### Expect/Actual Contract: LlamaNative
The shared file declares:
- NativeGenParams: sampling parameters passed directly to the native bridge
- GenerateCallback: the callback shape invoked by JNI with raw UTF-8 batches
- LlamaNative: an expect object exposing load, applyTemplate, generate, cancel, unload, lastError

Design notes:
- All methods are synchronous; the engine runs them on a dedicated inference dispatcher.
- Return values encode success/failure explicitly where needed (e.g., handle > 0, negative generation result).
- Errors are surfaced via lastError() and mapped to Kotlin exceptions at the engine layer.

```mermaid
classDiagram
class NativeGenParams {
+Float temp
+Float topP
+Int topK
+Float minP
+Float presencePenalty
+Float repeatPenalty
+Int repeatLastN
+Int maxTokens
+String[] stopTags
}
class GenerateCallback {
+onBatch(bytes : ByteArray)
}
class LlamaNative {
<<expect>>
+load(path, nCtx, nGpuLayers, flashAttn, kvQ8) : Long
+applyTemplate(handle, roles, contents, addGenPrompt) : String
+generate(handle, prompt, params, onBatch) : Int
+cancel(handle) : void
+unload(handle) : void
+lastError() : String
}
class LlamaNativeAndroid {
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
class LlamaNativeIOS {
<<actual>>
+load(...)
+applyTemplate(...)
+generate(...)
+cancel(...)
+unload(...)
+lastError()
}
LlamaNative <|.. LlamaNativeAndroid : "actual"
LlamaNative <|.. LlamaNativeIOS : "actual"
LlamaNativeAndroid --> GenerateCallback : "invokes"
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)

### Android Implementation: JNI Shell
Responsibilities:
- Load libbonsai eagerly and guard against missing ABI builds
- Map Kotlin arrays and strings to C-compatible buffers
- Implement GenerateCallback and forward UTF-8 byte arrays to Kotlin lambdas
- Register native methods statically at load time

Key behaviors:
- ensureAvailable() throws if the library is not present
- generate() constructs a callback object and forwards each batch as a UTF-8 string
- lastError() returns a user-friendly message when unavailable

```mermaid
flowchart TD
Start(["Android LlamaNative.load"]) --> CheckLib["Check libbonsai available"]
CheckLib --> |No| ThrowErr["Throw IllegalStateException"]
CheckLib --> |Yes| CallJNI["Call nativeLoad(...)"]
CallJNI --> ReturnHandle["Return handle or 0"]
ReturnHandle --> End(["Exit"])
ThrowErr --> End
```

**Diagram sources**
- [LlamaNative.android.kt:8-26](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L8-L26)
- [llama_jni.cpp:52-60](file://native/jni/llama_jni.cpp#L52-L60)

**Section sources**
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

### iOS Implementation: cinterop Shell
Responsibilities:
- Allocate and populate C structures for generation parameters
- Pass a heap-boxed Kotlin lambda across the C boundary
- Free allocated memory after the synchronous call returns
- Convert C strings to Kotlin strings and free native allocations

Key behaviors:
- applyTemplate() allocates arrays of C strings, calls the bridge, then frees the returned buffer
- generate() boxes the Kotlin lambda, sets up params, invokes the native function, and ensures cleanup
- lastError() converts optional C pointer to Kotlin string with a fallback

```mermaid
flowchart TD
Start(["iOS LlamaNative.generate"]) --> Alloc["Allocate params and tag arrays"]
Alloc --> Box["Box Kotlin lambda"]
Box --> CallNative["Call bonsai_generate(...)"]
CallNative --> Flush["Flush pending batches"]
Flush --> Cleanup["Free boxed holder"]
Cleanup --> ReturnCount["Return token count"]
ReturnCount --> End(["Exit"])
```

**Diagram sources**
- [LlamaNative.ios.kt:56-109](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L109)

**Section sources**
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)

### Native Bridge: Stability Boundary
The C ABI defines:
- Generation parameters struct
- Batch callback signature
- Functions for load/unload, template rendering, generation, cancellation, and last error

Implementation highlights:
- Session holds model, context, vocabulary, cancel flag, mutex, and KV prefix tokens
- Context allocation falls back to smaller contexts on failure
- Template rendering tries the model’s embedded template and falls back to ChatML-style text
- Generation performs prefill, sampler chain setup, token decoding, batching, stop-tag detection, and KV reuse
- Thread-local last error is set on failures and read by callers

```mermaid
flowchart TD
Enter(["bonsai_generate"]) --> Validate["Validate handle, params, callback"]
Validate --> ResetCancel["Reset cancel flag"]
ResetCancel --> Tokenize["Tokenize full prompt"]
Tokenize --> SizeOK{"Fits context?"}
SizeOK --> |No| SetErr["Set error 'prompt longer than context window'"]
SizeOK --> |Yes| PrefixReuse["Compute skip based on KV prefix"]
PrefixReuse --> Prefill["Prefill tokens in chunks"]
Prefill --> Sampler["Build sampler chain"]
Sampler --> Loop{"More tokens and not cancelled"}
Loop --> |Sample| Decode["Decode one token"]
Decode --> Append["Append piece to pending/response"]
Append --> StopCheck{"Stop tag found?"}
StopCheck --> |Yes| FlushDone["Flush final pending"]
StopCheck --> |No| BatchCheck{"Batch threshold met?"}
BatchCheck --> |Yes| FlushPartial["Flush partial UTF-8"]
BatchCheck --> |No| Loop
FlushDone --> Exit(["Return generated count"])
FlushPartial --> Loop
SetErr --> Exit
```

**Diagram sources**
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

### Engine Layer: Threading, Streaming, and Errors
Responsibilities:
- Serialize access to the native context using a single-permit dispatcher
- Map native failures to Kotlin exceptions and Flow events
- Stream token batches as GenEvent.Chunk and terminate with Done or Error
- Expose cancel() safe from any thread

Key behaviors:
- loadModel() unloads previous handle, loads new model, and throws LlmException on failure
- streamTurn() applies template, maps TurnParams to NativeGenParams, launches generation on the inference dispatcher, and sends events
- cancel() flips the native abort flag; awaitClose cancels the job and calls native cancel
- conflate() coalesces UI updates per collector tick

```mermaid
sequenceDiagram
participant Caller as "Caller"
participant Engine as "LlamaLlmEngine"
participant Bridge as "LlamaNative"
participant Native as "bonsai_*"
Caller->>Engine : streamTurn(history, params)
Engine->>Bridge : applyTemplate(handle, roles, contents, true)
Bridge-->>Engine : prompt
Engine->>Bridge : generate(handle, prompt, NativeGenParams, onBatch)
loop Batches
Bridge-->>Engine : GenEvent.Chunk(text)
end
Bridge-->>Engine : count >= 0 ?
alt Success
Engine-->>Caller : GenEvent.Done
else Failure
Engine-->>Caller : GenEvent.Error(lastError)
end
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L130)
- [LlmEngine.kt:28-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L28-L46)

**Section sources**
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)

## Dependency Analysis
- Shared Kotlin depends on the expect object LlamaNative
- Android actual depends on JNI registration and libbonsai
- iOS actual depends on cinterop-generated bindings for the same C ABI
- Both platform actuals depend on the stable C ABI defined by the bridge header
- The native bridge depends on llama.cpp internals but exposes a stable surface

```mermaid
graph LR
Shared["shared: LlamaNative.kt"] --> And["android: LlamaNative.android.kt"]
Shared --> Ios["ios: LlamaNative.ios.kt"]
And --> JNI["jni: llama_jni.cpp"]
Ios --> CT["cinterop bindings"]
JNI --> H["bridge: bonsai_bridge.h"]
CT --> H
H --> Impl["bridge: bonsai_bridge.cpp"]
Impl --> LLAMA["llama.cpp (vendored)"]
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-119](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L119)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

## Performance Considerations
- Single-threaded inference: the engine uses a limited parallelism(1) dispatcher to serialize access to the native context.
- Native batching: the bridge emits complete UTF-8 batches roughly every ~8 tokens or 25 ms.
- UI coalescing: the engine conflates Flow emissions to reduce UI churn.
- Context ladder: native load falls back to smaller contexts on allocation failure.
- Memory: iOS implementation frees allocated C strings and boxed holders after synchronous calls.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and how they are surfaced:
- Missing native library on Android:
  - The Android actual checks availability and throws an exception if libbonsai is not loaded.
  - lastError() returns a descriptive message when unavailable.
- Model load failure:
  - Native returns handle 0; the engine throws LlmException with lastError().
- Prompt too long:
  - Native sets an error and returns -1; the engine emits GenEvent.Error with the last error message.
- Generation errors:
  - Negative return codes trigger error events; cancellation short-circuits and flushes pending output.
- Template rendering:
  - If the model template fails, the bridge falls back to a ChatML-style string; empty results are normalized to empty strings on the JNI side.

Operational tips:
- Always check isLoaded before streaming.
- Use cancel() from any thread to abort ongoing generation.
- Unload models when no longer needed to release native resources.

**Section sources**
- [LlamaNative.android.kt:8-26](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L8-L26)
- [LlamaNative.android.kt:55-63](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L55-L63)
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:61-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L130)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)
- [llama_jni.cpp:62-98](file://native/jni/llama_jni.cpp#L62-L98)

## Conclusion
The abstraction layer cleanly separates platform-specific native integration from shared application logic. The expect/actual pattern centralizes the public Kotlin API, while the narrow C ABI guarantees compatibility across Android and iOS. The engine layer adds coroutine-based streaming, serialization, and consistent error handling. Because the C ABI is stable, swapping the underlying llama.cpp implementation requires only a rebuild, not Kotlin changes.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Interface Design Summary
- NativeGenParams: mirrors sampling knobs passed to the native bridge
- LlamaNative methods:
  - load(path, nCtx, nGpuLayers, flashAttn, kvQ8): Long — returns handle > 0 or 0
  - applyTemplate(handle, roles, contents, addGenPrompt): String — renders chat template
  - generate(handle, prompt, params, onBatch): Int — blocks; returns token count or -1
  - cancel(handle): void — signals cancellation
  - unload(handle): void — releases native resources
  - lastError(): String — thread-local error message

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

### Error Handling Strategy
- Native layer sets a thread-local error string on failures
- JNI and cinterop expose lastError() to Kotlin
- Engine maps 0 handles and negative generation results to LlmException or GenEvent.Error
- Cancellation is cooperative via atomic flag checked during prefill and decode loops

**Section sources**
- [bonsai_bridge.cpp:31-35](file://native/bridge/bonsai_bridge.cpp#L31-L35)
- [bonsai_bridge.cpp:206-208](file://native/bridge/bonsai_bridge.cpp#L206-L208)
- [LlamaLlmEngine.kt:53-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L53-L55)
- [LlamaLlmEngine.kt:96-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L103)

### Extending the Interface
Guidelines:
- Add new capabilities to the expect object in shared code first
- Implement corresponding actuals in Android and iOS
- Keep the C ABI stable; avoid changing existing symbols unless necessary
- Update JNI method registration and cinterop bindings accordingly
- Preserve backward compatibility for existing callers

**Section sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:65-80](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L65-L80)
- [llama_jni.cpp:151-163](file://native/jni/llama_jni.cpp#L151-L163)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

### Testing Strategies and Mocking
- Unit test platform-agnostic logic in commonTest using mock implementations of LlamaNative
- For Android, consider instrumented tests that verify JNI binding availability and error paths
- For iOS, validate cinterop bindings and memory management in unit tests
- Mock GenerateCallback and LlamaNative to exercise streaming, cancellation, and error flows without native code

[No sources needed since this section provides general guidance]

### Fork Upgrade Gate
- Stock llama.cpp is pinned and must pass smoke tests before enabling the fork
- Enabling the fork requires a submodule pointer swap and rebuild only, because the public C API remains unchanged
- After passing stock and fork smoke tests on both platforms, flip the catalog to PQ2_0 files

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [bonsai_bridge.h:1-4](file://native/bridge/bonsai_bridge.h#L1-L4)