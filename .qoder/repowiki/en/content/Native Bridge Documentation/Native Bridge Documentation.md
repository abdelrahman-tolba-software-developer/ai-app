# Native Bridge Documentation

<cite>
**Referenced Files in This Document**
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [CMakeLists.txt](file://native/CMakeLists.txt)
- [build.gradle.kts](file://shared/build.gradle.kts)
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
This document describes the native bridge layer that connects Kotlin to llama.cpp. The stable C ABI is defined by `bonsai_bridge.h` and implemented in `bonsai_bridge.cpp`. Android uses a JNI wrapper (`llama_jni.cpp`) while iOS uses Kotlin/Native cinterop bindings generated from `bonsai.def`. The bridge exposes model loading, chat template rendering, synchronous token generation with streaming callbacks, cancellation, error reporting, and resource management. It also documents parameter mapping across languages, thread-safety guarantees, lifecycle rules, debugging techniques, and the upgrade path between stock llama.cpp and the PrismML fork through the same ABI boundary.

## Project Structure
The native bridge is organized into three layers:
- Stable C ABI header and implementation under `native/bridge`.
- Platform-specific bindings:
  - Android: JNI entry points in `native/jni/llama_jni.cpp`.
  - iOS: Kotlin/Native cinterop definition in `shared/src/nativeInterop/cinterop/bonsai.def`, with actuals in `shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt`.
- Kotlin abstraction layer:
  - Common interface and types in `shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt`.
  - Android actual in `shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt`.
  - iOS actual in `shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt`.

```mermaid
graph TB
subgraph "Kotlin Layer"
KCommon["LlamaNative.kt<br/>common interface + NativeGenParams"]
KAndroid["LlamaNative.android.kt<br/>JNI shell"]
KIos["LlamaNative.ios.kt<br/>cinterop shell"]
end
subgraph "Stable C ABI"
H["bonsai_bridge.h<br/>exported functions + types"]
CPP["bonsai_bridge.cpp<br/>Session, KV reuse, sampling, batching"]
end
subgraph "Platform Bindings"
JNI["llama_jni.cpp<br/>JNI_OnLoad + RegisterNatives"]
DEF["bonsai.def<br/>cinterop def"]
end
subgraph "Native Engine"
LLAMA["llama.cpp / ggml<br/>vendored dependency"]
end
KCommon --> KAndroid
KCommon --> KIos
KAndroid --> JNI
KIos --> DEF
JNI --> H
DEF --> H
H --> CPP
CPP --> LLAMA
```

**Diagram sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L126)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-406](file://native/bridge/bonsai_bridge.cpp#L1-L406)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build.gradle.kts:1-107](file://shared/build.gradle.kts#L1-L107)

## Core Components
- Stable C ABI:
  - Types: `bonsai_gen_params`, `bonsai_batch_cb`.
  - Functions: `bonsai_load`, `bonsai_unload`, `bonsai_apply_template`, `bonsai_free_string`, `bonsai_generate`, `bonsai_cancel`, `bonsai_last_error`.
- Session and state:
  - `Session` holds `llama_model`, `llama_context`, vocabulary, cancel flag, mutex, and exact KV prefix tokens for reuse.
- Generation pipeline:
  - Tokenization with proper sizing convention handling, prompt prefill, KV prefix reuse, sampler chain construction, decoding loop, UTF-8 batch emission, stop-tag detection, and graceful flush on cancel or completion.
- Platform bindings:
  - Android JNI registers methods eagerly and bridges Java arrays, strings, and callback objects to C.
  - iOS cinterop maps Kotlin types to C structs and uses `memScoped` and native heap boxing for callbacks.

Key responsibilities:
- Load GGUF models with context ladder fallback.
- Render chat templates using embedded template with buffer sizing retry logic or ChatML-style fallback.
- Synchronous generation with streaming batches and heap allocation fallback for long tokens.
- Thread-local error messages.
- Deterministic memory ownership across boundaries.

**Section sources**
- [bonsai_bridge.h:14-63](file://native/bridge/bonsai_bridge.h#L14-L63)
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:82-130](file://native/bridge/bonsai_bridge.cpp#L82-L130)
- [bonsai_bridge.cpp:191-207](file://native/bridge/bonsai_bridge.cpp#L191-L207)
- [bonsai_bridge.cpp:223-403](file://native/bridge/bonsai_bridge.cpp#L223-L403)
- [llama_jni.cpp:15-50](file://native/jni/llama_jni.cpp#L15-L50)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)
- [LlamaNative.ios.kt:30-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L30-L126)

## Architecture Overview
The architecture separates concerns across four layers:
- Kotlin common API defines the contract and platform-agnostic types.
- Platform actuals translate Kotlin types to C types and manage platform-specific lifecycles.
- Stable C ABI provides a narrow, version-stable surface over llama.cpp.
- Native engine (llama.cpp/ggml) performs inference; the bridge composes its public C API.

```mermaid
sequenceDiagram
participant App as "Kotlin App"
participant Common as "LlamaNative.kt"
participant Android as "LlamaNative.android.kt"
participant IOS as "LlamaNative.ios.kt"
participant JNI as "llama_jni.cpp"
participant ABI as "bonsai_bridge.h/.cpp"
participant Engine as "llama.cpp"
App->>Common : load(path, nCtx, nGpuLayers, flashAttn, kvQ8)
alt Android
Common->>Android : load(...)
Android->>JNI : nativeLoad(...)
JNI->>ABI : bonsai_load(...)
ABI->>Engine : llama_model_load_from_file(...)
Engine-->>ABI : model handle
ABI-->>JNI : session handle
JNI-->>Android : Long handle
Android-->>App : Long handle
else iOS
Common->>IOS : load(...)
IOS->>ABI : bonsai_load(...)
ABI->>Engine : llama_model_load_from_file(...)
Engine-->>ABI : model handle
ABI-->>IOS : session handle
IOS-->>App : Long handle
end
```

**Diagram sources**
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:23-26](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L23-L26)
- [LlamaNative.ios.kt:53-54](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L53-L54)
- [llama_jni.cpp:52-60](file://native/jni/llama_jni.cpp#L52-L60)
- [bonsai_bridge.cpp:146-183](file://native/bridge/bonsai_bridge.cpp#L146-L183)

## Detailed Component Analysis

### Stable C ABI Specification
The ABI defines:
- `bonsai_gen_params`: temperature, top-p, top-k, min-p, presence penalty, repeat penalty, repeat-last-n, max-tokens, stop tags array and count.
- `bonsai_batch_cb`: callback signature invoked with user pointer, UTF-8 bytes, and length.
- Lifecycle:
  - `bonsai_load`: returns session handle > 0 or 0 on failure; implements context ladder fallback.
  - `bonsai_unload`: deletes session and frees resources.
- Template:
  - `bonsai_apply_template`: renders roles and contents with enhanced buffer sizing retry logic; returns malloc'ed string freed via `bonsai_free_string`.
- Generation:
  - `bonsai_generate`: synchronous decode with KV reuse, sampler chain, stop-tag detection, UTF-8 batch flushing, and heap allocation fallback for long tokens.
  - `bonsai_cancel`: sets atomic cancel flag checked during decode loops.
- Diagnostics:
  - `bonsai_last_error`: returns thread-local last error message.

Memory ownership rules:
- Strings returned by `bonsai_apply_template` must be freed by caller via `bonsai_free_string`.
- Callback buffers are owned by the bridge and valid only within the callback invocation.
- Session handles are opaque pointers cast to `int64_t`; lifetime managed by `bonsai_load`/`bonsai_unload`.

Thread safety:
- Each `Session` has an internal mutex protecting template application and generation state.
- Cancel flag is atomic and checked before prefill chunks and each decode step.
- Last error is thread-local.

Parameter mapping:
- Kotlin `Float` → C `float`.
- Kotlin `Int` → C `int32_t`.
- Kotlin `Boolean` → C `int32_t` (0/1).
- Kotlin `List<String>` → C `const char *const *` with count.
- Kotlin `(String) -> Unit` → C `bonsai_batch_cb` with user pointer.

Error handling:
- On invalid arguments or failures, `set_error` updates thread-local message; callers should inspect `bonsai_last_error`.
- `bonsai_generate` returns `-1` on error; positive value is number of generated tokens.

Upgrade path:
- Stock llama.cpp and PrismML fork share the same public C API; switching requires submodule pin change and rebuild only.

**Updated** Enhanced error handling for tokenization sizing conventions and improved buffer management for template rendering.

**Section sources**
- [bonsai_bridge.h:14-63](file://native/bridge/bonsai_bridge.h#L14-L63)
- [bonsai_bridge.cpp:31-35](file://native/bridge/bonsai_bridge.cpp#L31-L35)
- [bonsai_bridge.cpp:82-130](file://native/bridge/bonsai_bridge.cpp#L82-L130)
- [bonsai_bridge.cpp:191-207](file://native/bridge/bonsai_bridge.cpp#L191-L207)
- [bonsai_bridge.cpp:223-403](file://native/bridge/bonsai_bridge.cpp#L223-L403)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

### Session and Resource Management
- `Session` encapsulates model, context, vocabulary, cancel flag, mutex, and exact KV token list.
- Destructor frees context and model.
- Context allocation uses a ladder: requested `n_ctx`, then halved until at least 2048.
- Prompt prefill respects chunk size and checks cancel flag between chunks.
- KV prefix reuse compares current tokens against stored `kv_tokens`; if equal prefix, only suffix is decoded; otherwise clears memory and resets prefix.

```mermaid
flowchart TD
Start(["bonsai_generate Entry"]) --> Validate["Validate handle, params, callback"]
Validate --> Tokenize["Tokenize full prompt with sizing convention handling"]
Tokenize --> CheckCtx{"Prompt fits ctx?"}
CheckCtx --> |No| ErrorCtx["Set error: prompt too long"]
CheckCtx --> |Yes| Reuse["Compare kv_tokens with tokens"]
Reuse --> PrefixMatch{"Prefix matches?"}
PrefixMatch --> |Yes| SkipPrefill["Compute skip = kv_tokens.size()"]
PrefixMatch --> |No| ClearKV["Clear memory seq and reset kv_tokens"]
SkipPrefill --> Prefill["Prefill remaining tokens in chunks"]
ClearKV --> Prefill
Prefill --> Sampler["Build sampler chain"]
Sampler --> Loop{"Generate loop"}
Loop --> Sample["Sample next token"]
Sample --> Decode["llama_decode(batch=1)"]
Decode --> Append["Append token piece with heap fallback"]
Append --> StopCheck{"Stop tag found or EOG?"}
StopCheck --> |Yes| Flush["Flush pending bytes"]
StopCheck --> |No| BatchCheck{"Batch threshold or time due?"}
BatchCheck --> |Yes| Emit["Emit batch via callback"]
BatchCheck --> |No| Loop
Emit --> Loop
Flush --> Return(["Return generated count or -1"])
ErrorCtx --> Return
```

**Diagram sources**
- [bonsai_bridge.cpp:223-403](file://native/bridge/bonsai_bridge.cpp#L223-L403)

**Section sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:159-170](file://native/bridge/bonsai_bridge.cpp#L159-L170)
- [bonsai_bridge.cpp:273-297](file://native/bridge/bonsai_bridge.cpp#L273-L297)
- [bonsai_bridge.cpp:299-318](file://native/bridge/bonsai_bridge.cpp#L299-L318)
- [bonsai_bridge.cpp:320-403](file://native/bridge/bonsai_bridge.cpp#L320-L403)

### Template Rendering with Buffer Sizing Improvements
The template rendering function now includes robust buffer sizing logic to handle llama.cpp's specific behavior where `llama_chat_apply_template` returns the full rendered length even when the buffer was too small. The implementation:

- Uses initial buffer size of `2 * total_chars + 512` to accommodate most cases
- Implements retry logic with up to 2 attempts to resize buffers when needed
- Handles negative return values indicating unsupported built-in templates
- Falls back to manual ChatML-style rendering when built-in templates fail

This fix prevents truncated prompts that were missing trailing generation markers, which previously caused silent failures in model processing.

**Section sources**
- [bonsai_bridge.cpp:82-130](file://native/bridge/bonsai_bridge.cpp#L82-L130)

### Tokenization with Enhanced Error Handling
The tokenization process now properly handles llama.cpp's sizing convention where negative values indicate required capacity rather than errors:

- Distinguishes between `std::numeric_limits<int32_t>::min()` (actual error) and negative capacity values
- Provides specific error messages for different failure modes: "prompt too large to tokenize", "tokenization produced no tokens", "tokenization failed"
- Properly converts negative capacity values to positive sizes for buffer allocation
- Validates that tokenization produces at least one token

These improvements prevent false error reports and provide more accurate diagnostics for users.

**Section sources**
- [bonsai_bridge.cpp:236-266](file://native/bridge/bonsai_bridge.cpp#L236-L266)

### Heap Allocation Fallback for Long Tokens
The token-to-text conversion now includes heap allocation fallback for handling long special tokens:

- Uses stack buffer of 256 bytes for common cases
- Automatically falls back to heap allocation when stack buffer is insufficient
- Properly handles negative return values indicating required buffer size
- Prevents silent dropping of multi-byte/long special tokens from responses

This ensures complete text output even for tokens that exceed typical stack buffer sizes.

**Section sources**
- [bonsai_bridge.cpp:359-386](file://native/bridge/bonsai_bridge.cpp#L359-L386)

### Android JNI Wrapper
Responsibilities:
- Eager registration of native methods in `JNI_OnLoad`.
- Conversion of Kotlin strings and arrays to C-compatible buffers.
- Invocation of `bonsai_*` functions and propagation of results/errors.
- Callback bridging:
  - Captures `JNIEnv` and callback object in `GenCtx`.
  - Attaches/detaches threads when necessary.
  - Uses local frames to avoid leaks.
  - Converts byte arrays to Kotlin strings via UTF-8.

Lifecycle:
- `System.loadLibrary("bonsai")` loads shared library.
- `ensureAvailable()` guards calls when library is missing.
- `nativeCancel` and `nativeUnload` call corresponding C functions.

```mermaid
sequenceDiagram
participant Kotlin as "LlamaNative.android.kt"
participant JNI as "llama_jni.cpp"
participant CABI as "bonsai_bridge.cpp"
participant JVM as "JavaVM/JNIEnv"
Kotlin->>JNI : nativeGenerate(handle, prompt, params..., callback)
JNI->>JNI : Convert arrays + build bonsai_gen_params
JNI->>CABI : bonsai_generate(handle, prompt, &params, batch_cb, &ctx)
CABI-->>JNI : batch_cb(user, utf8, len)
JNI->>JVM : AttachCurrentThread if needed
JNI->>JVM : PushLocalFrame + NewByteArray + SetByteArrayRegion
JNI->>Kotlin : CallVoidMethod(callback.onBatch(byte[]))
JNI->>JVM : PopLocalFrame + DetachCurrentThread
CABI-->>JNI : return generated count or -1
JNI-->>Kotlin : Int result
```

**Diagram sources**
- [llama_jni.cpp:15-50](file://native/jni/llama_jni.cpp#L15-L50)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)

**Section sources**
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)

### iOS cinterop Bindings
Responsibilities:
- Map Kotlin types to C structs and arrays using `memScoped`.
- Allocate `bonsai_gen_params` and optional stop-tags arrays.
- Box Kotlin lambda into `BatchBoxHolder` on native heap and pass pointer to C callback.
- Free boxed holder after synchronous call completes.

Memory management:
- `memScoped` ensures stack-allocated C variables are released.
- `nativeHeap.alloc` and `nativeHeap.free` manage the callback box.
- `bonsai_free_string` releases strings allocated by `bonsai_apply_template`.

```mermaid
classDiagram
class LlamaNative_ios {
+load(path, nCtx, nGpuLayers, flashAttn, kvQ8) Long
+applyTemplate(handle, roles, contents, addGenPrompt) String
+generate(handle, prompt, params, onBatch) Int
+cancel(handle) void
+unload(handle) void
+lastError() String
}
class BatchBoxHolder {
+rawPointer NativePtr
+onBatch ((String) -> Unit)?
}
LlamaNative_ios --> BatchBoxHolder : "boxes Kotlin callback"
```

**Diagram sources**
- [LlamaNative.ios.kt:30-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L30-L126)

**Section sources**
- [LlamaNative.ios.kt:1-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L126)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

### Kotlin Abstraction Layer
- `NativeGenParams` mirrors reference sampling values documented in the model card.
- `GenerateCallback` defines the shape of the JNI callback used by Android.
- `LlamaNative` is an `expect object` exposing load, applyTemplate, generate, cancel, unload, and lastError.
- Android actual wraps JNI calls and converts byte arrays to strings.
- iOS actual calls cinterop-generated bindings directly.

Thread model:
- All calls are synchronous; the engine invokes them on one dedicated inference thread.

**Section sources**
- [LlamaNative.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L1-L52)
- [LlamaNative.android.kt:1-82](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L1-L82)
- [LlamaNative.ios.kt:1-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L126)

## Dependency Analysis
Build configuration ties together the components:
- `native/CMakeLists.txt` builds `bonsai-bridge` static library linked against `llama`, and optionally `bonsai` shared library for Android.
- `shared/build.gradle.kts` configures Kotlin multiplatform targets, links the iOS static library via `-force_load`, and sets up cinterop for iOS.
- Android externalNativeBuild uses CMake path and ABI filters.

```mermaid
graph LR
Gradle["shared/build.gradle.kts"] --> CMake["native/CMakeLists.txt"]
CMake --> Bridge["bonsai-bridge (static)"]
CMake --> JNI["bonsai (shared, Android)"]
Gradle --> IOS["iOS framework linkerOpts"]
Gradle --> CInterOp["cinterop bonsai.def"]
Bridge --> Llama["llama (vendored)"]
JNI --> Bridge
CInterOp --> Bridge
```

**Diagram sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build.gradle.kts:1-107](file://shared/build.gradle.kts#L1-L107)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build.gradle.kts:1-107](file://shared/build.gradle.kts#L1-L107)

## Performance Considerations
- Context ladder fallback reduces OOM risk by trying smaller contexts automatically.
- Prompt prefill chunks limit memory spikes and allow cancellation between chunks.
- Sampler chain is built per generation call; greedy mode is selected when temperature is zero.
- Batching strategy emits UTF-8 batches every ~8 tokens or ~25 ms, whichever comes first, balancing latency and throughput.
- KV prefix reuse avoids re-decoding unchanged prefixes across turns.
- Flash attention and KV quantization flags can reduce memory usage and improve speed where supported.
- Stack-based token conversion with heap fallback optimizes memory usage for common cases while supporting longer tokens.

## Troubleshooting Guide
Common issues and remedies:
- Model load failure:
  - Inspect `bonsai_last_error` after `bonsai_load`.
  - Verify model path and file integrity.
  - Reduce `n_ctx` or disable GPU layers if context allocation fails.
- Prompt too long:
  - Ensure prompt length is below context window; check error message from `bonsai_generate`.
  - New error messages distinguish between tokenization failures and context overflow.
- No output or early termination:
  - Confirm stop tags do not match partial text prematurely; Kotlin trims accumulated text at delimiters.
  - Check temperature settings; zero temperature forces greedy decoding.
  - Template rendering now includes retry logic for buffer sizing issues.
- JNI crashes on Android:
  - Ensure `System.loadLibrary("bonsai")` succeeds; guard with `ensureAvailable()`.
  - Verify ABI filters include target architectures.
  - Use `PushLocalFrame`/`PopLocalFrame` around JNI calls to prevent local ref overflow.
- iOS memory leaks:
  - Always free boxed holders in `finally` blocks after `bonsai_generate`.
  - Release strings returned by `bonsai_apply_template` via `bonsai_free_string`.
- Debugging native errors:
  - Read `bonsai_last_error` immediately after failing calls.
  - Enable logging in native code paths for tokenization, prefill, and decode steps.
  - New error messages provide more specific diagnostic information.
- Profiling:
  - Measure time between batches to tune flush thresholds.
  - Profile memory usage across context ladder attempts.
  - Monitor heap allocation fallback usage for long tokens.

**Section sources**
- [bonsai_bridge.cpp:146-183](file://native/bridge/bonsai_bridge.cpp#L146-L183)
- [bonsai_bridge.cpp:223-403](file://native/bridge/bonsai_bridge.cpp#L223-L403)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [LlamaNative.android.kt:17-21](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L17-L21)
- [LlamaNative.ios.kt:82-114](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L82-L114)

## Conclusion
The native bridge provides a stable, minimal C ABI that cleanly separates Kotlin from llama.cpp internals. It supports model loading, template rendering with enhanced buffer management, synchronous generation with streaming, cancellation, and robust error reporting. Platform-specific implementations ensure correct memory ownership and thread safety. The recent improvements in tokenization error handling, template rendering buffer sizing, and heap allocation fallback for long tokens make the bridge more resilient and reliable. The ABI enables a straightforward upgrade path from stock llama.cpp to the PrismML fork without Kotlin changes, gated by smoke tests on both platforms.

## Appendices

### Parameter Mapping Summary
- Kotlin `Float` ↔ C `float`
- Kotlin `Int` ↔ C `int32_t`
- Kotlin `Boolean` ↔ C `int32_t` (0/1)
- Kotlin `List<String>` ↔ C `const char *const *` + count
- Kotlin `(String) -> Unit` ↔ C `bonsai_batch_cb` with user pointer
- Kotlin `Long` handle ↔ C `int64_t` session pointer

**Section sources**
- [bonsai_bridge.h:14-63](file://native/bridge/bonsai_bridge.h#L14-L63)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [LlamaNative.ios.kt:56-114](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L114)

### Upgrade Path Notes
- Stock llama.cpp commit pinned for MVP compatibility.
- PrismML fork branch `prism` required for PQ2_0/PTQ1_0 packings and MTP speculative decoding.
- Same public C API allows submodule pointer swap plus rebuild only.
- Two-stage gate: stock-path smoke test green, then fork build plus same smoke test on Android and iOS before flipping catalog.

**Section sources**
- [PIN.md:1-11](file://native/PIN.md#L1-L11)
- [CMakeLists.txt:1-8](file://native/CMakeLists.txt#L1-L8)