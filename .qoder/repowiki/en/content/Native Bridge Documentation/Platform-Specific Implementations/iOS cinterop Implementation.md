# iOS cinterop Implementation

<cite>
**Referenced Files in This Document**
- [bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [build.gradle.kts](file://shared/build.gradle.kts)
- [CMakeLists.txt](file://native/CMakeLists.txt)
- [build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [PIN.md](file://native/PIN.md)
- [iOSApp.swift](file://iosApp/iosApp/iOSApp.swift)
- [Info.plist](file://iosApp/iosApp/Info.plist)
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
This document explains the iOS implementation of the native bridge that connects Kotlin Multiplatform code to llama.cpp through a narrow C ABI. It covers:
- The cinterop binding definition and how it maps headers, types, and functions.
- How Swift integrates with the generated Kotlin/Native framework.
- Memory management across ARC, Kotlin/Native interop, and native C++.
- iOS build configuration for dynamic linking, xcframework creation, signing, and deployment targets.
- Debugging strategies for symbol resolution, framework loading, and memory issues on iOS.

The stability boundary between Kotlin and native code is the header file defining the `bonsai_*` C API. Upgrading from stock llama.cpp to the PrismML fork requires only a rebuild because both expose the same public C surface.

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

## Project Structure
The iOS integration spans three layers:
- Native layer: a narrow C++ bridge over llama.cpp.
- Interop layer: Kotlin/Native cinterop bindings generated from a `.def` file.
- App layer: an Xcode project consuming the shared Kotlin/Native framework.

```mermaid
graph TB
subgraph "iOS App"
Swift["Swift UI Layer"]
InfoPlist["Info.plist"]
end
subgraph "Kotlin Multiplatform Shared"
KtBridge["LlamaNative.ios.kt"]
Def["bonsai.def"]
Gradle["shared/build.gradle.kts"]
end
subgraph "Native Layer"
Header["bonsai_bridge.h"]
Impl["bonsai_bridge.cpp"]
CMake["native/CMakeLists.txt"]
Script["native/ios/build-llama-xcframework.sh"]
end
Swift --> KtBridge
KtBridge --> Def
KtBridge --> Header
Def --> Header
Gradle --> Def
Gradle --> Script
Script --> CMake
CMake --> Impl
Impl --> Header
```

**Diagram sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [LlamaNative.ios.kt:1-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L1-L126)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)
- [Info.plist:1-56](file://iosApp/iosApp/Info.plist#L1-L56)

**Section sources**
- [build.gradle.kts:18-44](file://shared/build.gradle.kts#L18-L44)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)

## Core Components
- Narrow C ABI header: defines the stable contract between Kotlin and native code.
- C++ bridge implementation: manages sessions, tokenization, sampling, KV cache reuse, stop tags, and error reporting.
- Kotlin cinterop binding: declares package, headers, and includes; generates Kotlin declarations.
- Kotlin iOS actual: marshals parameters, allocates native memory, invokes C functions, and frees strings using modern kotlinx.cinterop types.
- Build scripts: compile llama.cpp + bridge into static archives and an xcframework for iOS.
- Gradle configuration: wires cinterop, links dynamic frameworks, and builds a dynamic framework for iOS targets.

Key responsibilities:
- `bonsai_load/unload`: session lifecycle and context ladder fallback.
- `bonsai_apply_template`: chat template rendering with fallback logic.
- `bonsai_generate`: synchronous generation with batching, callbacks, and cancellation.
- `bonsai_cancel`, `bonsai_last_error`: control and diagnostics.

**Section sources**
- [bonsai_bridge.h:14-57](file://native/bridge/bonsai_bridge.h#L14-L57)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [LlamaNative.ios.kt:30-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L30-L126)
- [build.gradle.kts:18-44](file://shared/build.gradle.kts#L18-L44)

## Architecture Overview
The iOS runtime path flows from Swift to Kotlin to cinterop-generated bindings, then into the native bridge. Dynamic frameworks are linked at link time so the cinterop klib can access all symbols directly without force-loading static archives.

```mermaid
sequenceDiagram
participant Swift as "Swift UI"
participant Kt as "LlamaNative.ios.kt"
participant CInterop as "Generated cinterop bindings"
participant Bridge as "bonsai_bridge.cpp"
participant Llama as "llama.cpp"
Swift->>Kt : load(path, nCtx, nGpuLayers, flashAttn, kvQ8)
Kt->>CInterop : bonsai_load(...)
CInterop->>Bridge : extern "C" bonsai_load(...)
Bridge->>Llama : llama_model_load_from_file(...)
Llama-->>Bridge : model handle
Bridge-->>CInterop : int64_t session handle
CInterop-->>Kt : Long handle
Kt-->>Swift : handle
Swift->>Kt : generate(handle, prompt, params, onBatch)
Kt->>CInterop : bonsai_generate(...)
CInterop->>Bridge : extern "C" bonsai_generate(...)
Bridge->>Llama : tokenize, prefill, sample, decode
Bridge-->>Kt : batch callback(utf8, len)
Kt-->>Swift : onBatch(text)
Bridge-->>CInterop : tokens generated or -1
CInterop-->>Kt : Int result
Kt-->>Swift : Int result
```

**Diagram sources**
- [LlamaNative.ios.kt:34-114](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L114)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)

## Detailed Component Analysis

### cinterop Binding Definition
The `.def` file declares the Kotlin package and the single header to bind. It also documents that static libraries are force-linked via Gradle after the xcframework script produces them.

- Package mapping: `com.bonsai.chat.cinterop`.
- Header mapping: `bonsai_bridge.h`.
- Include directories: configured in Gradle to point at `native/bridge`.
- Linking strategy: `-force_load` of the device slice during development; App Store uses the xcframework.

```mermaid
flowchart TD
Start(["Gradle iosTarget"]) --> CreateInterop["Create cinterop 'bonsai'"]
CreateInterop --> DefFile["Use bonsai.def"]
DefFile --> Headers["Map headers = bonsai_bridge.h"]
Headers --> IncludeDirs["IncludeDirs = native/bridge"]
IncludeDirs --> GenBindings["Generate Kotlin declarations"]
GenBindings --> LinkStatic["Linker opts: -force_load libbonsai-bridge.a"]
LinkStatic --> Framework["Build dynamic framework 'Shared'"]
```

**Diagram sources**
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [build.gradle.kts:18-44](file://shared/build.gradle.kts#L18-L44)

**Section sources**
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [build.gradle.kts:18-44](file://shared/build.gradle.kts#L18-L44)

### Header Contract and Type Conversions
The header defines:
- A parameter struct for generation options.
- A C function pointer type for streaming batches.
- Functions for loading/unloading models, applying templates, generating text, canceling, and retrieving last errors.

Type conversions handled by cinterop/Kotlin:
- `const char *` → Kotlin `String` via `.cstr` and `toKString()`.
- `char *` returned by `bonsai_apply_template` → Kotlin `String`, then freed via `bonsai_free_string`.
- Structs like `bonsai_gen_params` → Kotlin object fields mapped 1:1.
- Function pointers (`bonsai_batch_cb`) → Kotlin lambda wrapped with `staticCFunction`.

```mermaid
classDiagram
class BonsaiGenParams {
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
class SessionHandle {
+int64_t value
}
class BatchCallback {
+void* user
+void(*on_batch)(void* user, const char* utf8, int32_t len)
}
class BridgeAPI {
+int64_t bonsai_load(model_path, n_ctx, n_gpu_layers, flash_attn, kv_q8)
+void bonsai_unload(handle)
+char* bonsai_apply_template(handle, roles, contents, n, add_gen_prompt)
+void bonsai_free_string(s)
+int32_t bonsai_generate(handle, prompt, params, on_batch, user)
+void bonsai_cancel(handle)
+const char* bonsai_last_error()
}
BridgeAPI --> BonsaiGenParams : "uses"
BridgeAPI --> SessionHandle : "returns/accepts"
BridgeAPI --> BatchCallback : "invokes"
```

**Diagram sources**
- [bonsai_bridge.h:14-57](file://native/bridge/bonsai_bridge.h#L14-L57)

**Section sources**
- [bonsai_bridge.h:14-57](file://native/bridge/bonsai_bridge.h#L14-L57)

### Kotlin iOS Actual Implementation
The iOS actual bridges Kotlin types to cinterop calls using modern kotlinx.cinterop patterns:
- Uses a global `batchCallbacks` map keyed by raw pointer values instead of heap-allocated holders.
- Marshals `bonsai_gen_params` fields directly without intermediate boxing.
- Wraps the Kotlin lambda in a native heap box passed as the `user` pointer.
- Removes callback entries in a `finally` block after the synchronous call returns.
- Reads exactly `len` bytes using `readBytes(len).decodeToString()` for UTF-8 safety.
- Provides helper functions for safe `const char *const *` array construction within MemScope.

```mermaid
sequenceDiagram
participant Kt as "LlamaNative.ios.kt"
participant CInterop as "cinterop"
participant Bridge as "bonsai_bridge.cpp"
Kt->>Kt : memScoped { ... }
Kt->>Kt : batchCallbacks[box.ptr.rawValue] = onBatch
Kt->>CInterop : applyTemplate(handle, roles, contents, addGenPrompt)
CInterop->>Bridge : bonsai_apply_template(...)
Bridge-->>CInterop : malloc'ed string or NULL
CInterop-->>Kt : CPointer<char>
Kt->>Kt : toKString() + free if non-null
Kt-->>Caller : String
Kt->>CInterop : generate(handle, prompt, params, onBatch, userBox)
CInterop->>Bridge : bonsai_generate(...)
Bridge-->>Kt : onBatch(user, utf8, len)
Kt->>Kt : batchCallbacks[user.rawValue]?.invoke(utf8.readBytes(len).decodeToString())
Bridge-->>CInterop : generated count or -1
CInterop-->>Kt : Int
Kt->>Kt : batchCallbacks.remove(box.ptr.rawValue)
Kt-->>Caller : Int
```

**Diagram sources**
- [LlamaNative.ios.kt:34-114](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L114)
- [bonsai_bridge.cpp:178-208](file://native/bridge/bonsai_bridge.cpp#L178-L208)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

**Section sources**
- [LlamaNative.ios.kt:30-126](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L30-L126)

### Native Bridge Implementation
The C++ bridge implements:
- Session lifecycle with RAII cleanup.
- Context allocation ladder to reduce OOM risk.
- Chat template rendering with llama.cpp support and a ChatML fallback.
- Tokenization sizing pass followed by fill pass.
- Exact KV prefix reuse to avoid re-evaluating common prefixes.
- Sampler chain configuration for reference sampling or greedy decoding.
- Streaming output in UTF-8-safe chunks with stop tag detection.
- Thread-local error messages.

```mermaid
flowchart TD
Start(["bonsai_generate(handle, prompt, params, on_batch, user)"]) --> Validate["Validate handle, params, callback"]
Validate --> Tokenize["Tokenize full prompt (size pass, fill pass)"]
Tokenize --> CheckCtx{"Tokens >= ctx_size?"}
CheckCtx --> |Yes| ErrorCtx["Set error: prompt too long"]
CheckCtx --> |No| ReuseKV["Check KV prefix match"]
ReuseKV --> Prefill["Prefill remaining tokens in chunks"]
Prefill --> InitSampler["Init sampler chain"]
InitSampler --> Loop{"Loop until done or max_tokens"}
Loop --> Sample["Sample next token"]
Sample --> Decode["Decode one token"]
Decode --> Append["Append piece to pending buffer"]
Append --> StopCheck{"Stop tag present?"}
StopCheck --> |Yes| FlushFinal["Flush final pending bytes"]
StopCheck --> |No| TimeOrCount{"Time or token threshold?"}
TimeOrCount --> |Yes| FlushPartial["Flush partial UTF-8 safe chunk"]
TimeOrCount --> |No| Loop
FlushFinal --> End(["Return generated count"])
FlushPartial --> Loop
ErrorCtx --> End
```

**Diagram sources**
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

**Section sources**
- [bonsai_bridge.cpp:37-57](file://native/bridge/bonsai_bridge.cpp#L37-L57)
- [bonsai_bridge.cpp:133-176](file://native/bridge/bonsai_bridge.cpp#L133-L176)
- [bonsai_bridge.cpp:178-208](file://native/bridge/bonsai_bridge.cpp#L178-L208)
- [bonsai_bridge.cpp:210-359](file://native/bridge/bonsai_bridge.cpp#L210-L359)

### iOS Build Configuration
- Static library production: the shell script compiles llama.cpp and the bridge per architecture, combines slices, and creates an xcframework plus a single-device fat archive.
- Deployment target: configurable via environment variable; defaults to a modern iOS version.
- Gradle wiring: cinterop created per iOS target, include directories set, and `-force_load` used to link the static archive into the **dynamic** framework.
- Framework is built as dynamic (`isStatic = false`) to ensure linker options take effect and resolve undefined symbols.
- Signing and entitlements: handled by Xcode; the app bundle declares required capabilities and minimum OS.

```mermaid
flowchart TD
Env["Environment variables<br/>ARCHS, DEPLOYMENT_TARGET"] --> Script["build-llama-xcframework.sh"]
Script --> CMakeLLama["cmake configure llama.cpp"]
CMakeLLama --> CMakeBridge["cmake configure bonsai-bridge"]
CMakeBridge --> BuildArch["Build per arch (arm64, x86_64-sim)"]
BuildArch --> Combine["Combine slices per platform"]
Combine --> XCFramework["Create BonsaiNative.xcframework"]
Combine --> FatArchive["Copy device slice to libbonsai-bridge.a"]
FatArchive --> Gradle["Gradle: linkerOpts -force_load"]
Gradle --> Framework["Build dynamic framework Shared"]
```

**Diagram sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build.gradle.kts:18-44](file://shared/build.gradle.kts#L18-L44)

**Section sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [build.gradle.kts:18-44](file://shared/build.gradle.kts#L18-L44)
- [Info.plist:1-56](file://iosApp/iosApp/Info.plist#L1-L56)

### Memory Management Approach
- Native ownership:
  - Sessions are heap-allocated and destroyed via `bonsai_unload`.
  - Strings returned by `bonsai_apply_template` are allocated with `malloc` and must be freed via `bonsai_free_string`.
  - Thread-local error string is managed internally.
- Kotlin/Native interop:
  - `memScoped` ensures temporary allocations are valid for the duration of the block.
  - Global `batchCallbacks` map stores Kotlin lambdas keyed by raw pointer values; entries removed in `finally` blocks.
  - Uses `IntVar` boxes instead of custom heap-allocated holders for better memory safety.
  - C strings are converted using `.cstr` and `toKString()`; no manual lifetime management beyond explicit free.
  - Modern kotlinx.cinterop types provide safer memory handling.
- ARC coordination:
  - ARC applies to Objective-C/Swift objects.
  - Native C/C++ memory is not ARC-managed; it follows explicit ownership rules defined above.
  - The Kotlin layer owns the lifetime of the callback map entries and the C string returned by the bridge.
- Background and memory-pressure handling:
  - The app observes `didEnterBackgroundNotification` to release voice resources before the app moves to the background.
  - The app observes `.didReceiveMemoryWarningNotification` to notify the shared bridge when memory pressure occurs.

```mermaid
stateDiagram-v2
[*] --> Allocated
Allocated --> Valid : "memScoped active"
Valid --> Freed : "block exits / finally"
Allocated --> Invalid : "premature free"
Invalid --> Crash : "use-after-free"
```

**Section sources**
- [LlamaNative.ios.kt:34-114](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L114)
- [bonsai_bridge.cpp:178-208](file://native/bridge/bonsai_bridge.cpp#L178-L208)
- [iOSApp.swift:6-23](file://iosApp/iosApp/iOSApp.swift#L6-L23)

### iOS Application Integration
The Swift entry point registers lifecycle observers and embeds the Kotlin view controller through SwiftUI:
- `iOSApp` subscribes to memory warnings and background transitions.
- Memory warnings call `SharedSwiftBridge.shared.onMemoryWarning()`.
- Background transitions call `SharedSwiftBridge.shared.onBackground()` to release microphone and speech resources.
- `ContentView` wraps the Kotlin `MainViewController` using `UIViewControllerRepresentable`.

```mermaid
flowchart TD
App["iOSApp.init"] --> MemoryObserver["Observe didReceiveMemoryWarning"]
App --> BackgroundObserver["Observe didEnterBackground"]
MemoryObserver --> BridgeMemoryWarning["SharedSwiftBridge.shared.onMemoryWarning()"]
BackgroundObserver --> BridgeOnBackground["SharedSwiftBridge.shared.onBackground()"]
ContentView["ContentView UIViewControllerRepresentable"] --> MainVC["MainViewControllerKt.MainViewController()"]
```

**Diagram sources**
- [iOSApp.swift:4-39](file://iosApp/iosApp/iOSApp.swift#L4-L39)

**Section sources**
- [iOSApp.swift:4-39](file://iosApp/iosApp/iOSApp.swift#L4-L39)

### Privacy Descriptions for Voice Features
The application declares privacy usage descriptions for microphone and speech recognition:
- `NSMicrophoneUsageDescription` explains that voice input is transcribed on-device and nothing is recorded or uploaded.
- `NSSpeechRecognitionUsageDescription` clarifies that dictation runs locally and replaces typing.
- These keys are required for iOS permission prompts and should remain accurate when voice features change.

**Section sources**
- [Info.plist:46-51](file://iosApp/iosApp/Info.plist#L46-L51)

## Dependency Analysis
The iOS build depends on:
- The narrow C ABI header for Kotlin bindings.
- The C++ bridge implementation linked against llama.cpp and ggml backends.
- The xcframework containing static archives for device and simulator architectures.
- Gradle configuration to create cinterop and link dynamic frameworks.

```mermaid
graph LR
Def["bonsai.def"] --> Kt["LlamaNative.ios.kt"]
Header["bonsai_bridge.h"] --> Kt
Header --> Bridge["bonsai_bridge.cpp"]
Bridge --> Llama["llama.cpp"]
Script["build-llama-xcframework.sh"] --> Bridge
Script --> Llama
Gradle["shared/build.gradle.kts"] --> Kt
Gradle --> Script
```

**Diagram sources**
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [build.gradle.kts:18-44](file://shared/build.gradle.kts#L18-L44)

**Section sources**
- [build.gradle.kts:18-44](file://shared/build.gradle.kts#L18-L44)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)

## Performance Considerations
- Context ladder fallback reduces OOM risk by trying smaller contexts automatically.
- KV prefix reuse avoids re-decoding common prompts across turns.
- Batching and time-based flushing emit UTF-8-safe chunks efficiently.
- Sampler chain supports deterministic greedy mode when temperature is zero.
- Metal backend enabled for iOS acceleration.
- Dynamic framework linking improves symbol resolution and eliminates force-load overhead.
- Background and memory-pressure notifications help release expensive resources promptly.

## Troubleshooting Guide

### Symbol Linking Problems
Symptoms:
- Undefined symbols for architecture arm64 or x86_64.
- Missing symbols from llama.cpp or ggml.

Checks:
- Ensure the xcframework contains both device and simulator slices.
- Verify `-force_load` points to the correct static archive path.
- Confirm include directories for cinterop point at `native/bridge`.
- Verify framework is built as dynamic (`isStatic = false`) to ensure linker options take effect.

Actions:
- Re-run the xcframework script to regenerate combined archives.
- Clean and rebuild the Gradle task for iOS targets.
- Validate that the CMake configuration enables the Metal backend for iOS.
- Check that `isStatic = false` is set in build.gradle.kts to enable proper symbol resolution.

**Section sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [build.gradle.kts:18-44](file://shared/build.gradle.kts#L18-L44)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

### Framework Loading Errors
Symptoms:
- App fails to launch due to missing frameworks or wrong deployment target.
- Simulator vs device mismatch.

Checks:
- Confirm deployment target matches the device/simulator SDK.
- Ensure Info.plist declares required device capabilities.
- Verify the app imports the generated `Shared` framework.

Actions:
- Update `BONSAI_IOS_MIN` to match your deployment target.
- Rebuild the xcframework with both architectures.
- Inspect the app bundle and embedded frameworks for correct slices.

**Section sources**
- [build-llama-xcframework.sh:19-21](file://native/ios/build-llama-xcframework.sh#L19-L21)
- [Info.plist:23-32](file://iosApp/iosApp/Info.plist#L23-L32)
- [iOSApp.swift:1-31](file://iosApp/iosApp/iOSApp.swift#L1-L31)

### Memory Management Issues
Symptoms:
- Crashes on string conversion or callback invocation.
- Leaks from unfreed strings or holders.

Checks:
- Ensure every `bonsai_apply_template` return value is freed via `bonsai_free_string`.
- Confirm callback entries are removed from the global `batchCallbacks` map in `finally` blocks.
- Validate that `memScoped` blocks enclose all temporary allocations.
- Verify use of `IntVar` boxes instead of custom heap-allocated holders.

Actions:
- Add logging around `bonsai_last_error` to catch early failures.
- Use Address Sanitizer and Leak Detector in Xcode for iOS builds.
- Keep callback map entries alive only for the duration of the synchronous call.
- Use modern kotlinx.cinterop types for safer memory management.
- Ensure background and memory-pressure observers call the shared bridge cleanup methods.

**Section sources**
- [LlamaNative.ios.kt:34-114](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L34-L114)
- [bonsai_bridge.cpp:178-208](file://native/bridge/bonsai_bridge.cpp#L178-L208)
- [iOSApp.swift:6-23](file://iosApp/iosApp/iOSApp.swift#L6-L23)

### Simulator vs Device Differences
Symptoms:
- Works on simulator but crashes on device, or vice versa.

Checks:
- Confirm both `arm64` and `x86_64-sim` slices are built.
- Verify deployment target consistency across Xcode and script variables.
- Ensure the app targets the correct architecture in run schemes.

Actions:
- Rebuild the xcframework with updated `BONSAI_IOS_ARCHS`.
- Clean derived data and rebuild the app.
- Test on both device and simulator before shipping.

**Section sources**
- [build-llama-xcframework.sh:19-34](file://native/ios/build-llama-xcframework.sh#L19-L34)
- [build-llama-xcframework.sh:82-113](file://native/ios/build-llama-xcframework.sh#L82-L113)

### Architecture-Specific Compilation Issues
Symptoms:
- Build fails for specific architectures or toolchain versions.

Checks:
- Ensure CMake version matches the project requirement.
- Confirm Xcode command-line tools and SDK paths are correct.
- Validate that llama.cpp submodule is initialized.

Actions:
- Set `PATH` to use Android SDK CMake if necessary.
- Run `git submodule update --init --recursive`.
- Reconfigure and rebuild per architecture.

**Section sources**
- [CMakeLists.txt:8-17](file://native/CMakeLists.txt#L8-L17)
- [build-llama-xcframework.sh:9-11](file://native/ios/build-llama-xcframework.sh#L9-L11)

### Privacy Permission Prompts
Symptoms:
- Microphone or speech recognition prompts do not appear.
- App rejects audio input due to missing usage descriptions.

Checks:
- Confirm `NSMicrophoneUsageDescription` and `NSSpeechRecognitionUsageDescription` exist in `Info.plist`.
- Ensure the description strings accurately reflect on-device processing.

Actions:
- Add or update the two keys in `Info.plist`.
- Resign and reinstall the app to refresh permissions.
- Test microphone capture and dictation on both simulator and device.

**Section sources**
- [Info.plist:46-51](file://iosApp/iosApp/Info.plist#L46-L51)

## Conclusion
The iOS cinterop implementation centers on a stable narrow C ABI that isolates Kotlin from llama.cpp internals. The Kotlin/Native cinterop binding maps headers and types cleanly, while the iOS actual handles memory lifetimes explicitly using modern kotlinx.cinterop patterns. The build pipeline produces static archives and an xcframework for both device and simulator, with Gradle wiring everything together using dynamic framework linking. For reliable operation, ensure proper symbol linking, correct deployment targets, and strict adherence to ownership rules for native memory. When issues arise, focus on architecture slices, framework embedding, and explicit freeing of native resources. The switch to dynamic linking resolves symbol resolution issues and improves overall build reliability. Lifecycle observers and privacy descriptions complete the integration by releasing voice resources on background transitions and declaring required microphone and speech recognition usage.