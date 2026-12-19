# Cross-Platform Considerations

<cite>
**Referenced Files in This Document**
- [Platform.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [CMakeLists.txt](file://native/CMakeLists.txt)
- [build.gradle.kts (shared)](file://shared/build.gradle.kts)
- [build.gradle.kts (androidApp)](file://androidApp/build.gradle.kts)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [ModelCatalogTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt)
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
This document explains how Kotlin Multiplatform is used to share business logic while delegating platform-specific behaviors to Android and iOS. It focuses on the expect/actual pattern for platform abstractions such as GPU offloading, memory pressure handling, battery awareness, and timezone offset calculation; the native bridge layer that provides a stable C ABI across Android JNI and iOS cinterop; Gradle build configuration for different targets; examples of adding platform features without changing shared logic; testing strategies for cross-platform code; and limitations and trade-offs including file system differences and platform-specific optimizations.

## Project Structure
The project separates shared business logic from platform implementations:
- shared module contains commonMain (business logic), androidMain and iosMain (expect/actuals), and commonTest (cross-platform tests).
- native module contains the C ABI bridge and platform-native glue (Android JNI and iOS static library packaging).
- androidApp is a thin Android application shell depending on shared.

```mermaid
graph TB
subgraph "Shared"
A["commonMain<br/>Business logic"]
B["androidMain<br/>Expect/Actuals + Android bootstrap"]
C["iosMain<br/>Expect/Actuals + iOS bootstrap"]
D["commonTest<br/>Cross-platform tests"]
end
subgraph "Native"
E["bonsai_bridge.h/.cpp<br/>Stable C ABI over llama.cpp"]
F["JNI wrapper<br/>Android JNI -> bonsai_*"]
G["CMakeLists.txt<br/>Build script"]
end
subgraph "Apps"
H["androidApp<br/>AGP app module"]
end
A --> B
A --> C
A --> D
B --> E
C --> E
F --> E
H --> A
G --> E
G --> F
```

**Diagram sources**
- [build.gradle.kts (shared):11-36](file://shared/build.gradle.kts#L11-L36)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [build.gradle.kts (shared):11-36](file://shared/build.gradle.kts#L11-L36)
- [build.gradle.kts (androidApp):1-60](file://androidApp/build.gradle.kts#L1-L60)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

## Core Components
- Platform abstraction layer: declares expect functions/classes for storage roots, device RAM, network metering, SHA-256 streaming, memory pressure callbacks, time, local timezone offset, and battery info. Implementations live in androidMain and iosMain.
- Native bridge: a narrow C ABI (bonsai_*) over llama.cpp, compiled once per platform and consumed via Android JNI and iOS cinterop.
- Engine and graph: LlamaLlmEngine orchestrates loading, generation, cancellation, and unloading through the bridge; AppGraph wires repositories and uses expect/actuals for GPU/KV cache tuning and memory pressure handling.

Key responsibilities:
- Shared code remains free of Android/iOS specifics.
- Platform-specific behavior is isolated in small actuals.
- The C ABI isolates native changes from Kotlin.

**Section sources**
- [Platform.kt:1-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L55)
- [Platform.android.kt:1-115](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L115)
- [Platform.ios.kt:1-216](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L216)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [LlamaLlmEngine.kt:1-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L1-L134)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

## Architecture Overview
Kotlin Multiplatform enables sharing business logic while using expect/actual for platform primitives. The native bridge exposes a stable C ABI consumed by both Android JNI and iOS cinterop. Gradle configures compilation targets and links the native artifacts.

```mermaid
sequenceDiagram
participant UI as "UI / AppGraph"
participant Eng as "LlamaLlmEngine"
participant Bridge as "bonsai_* C ABI"
participant JNI as "JNI Wrapper (Android)"
participant CInterop as "cinterop (iOS)"
participant LLAMA as "llama.cpp"
UI->>Eng : loadModel(path, config)
Eng->>Bridge : bonsai_load(...)
Bridge-->>Eng : handle or 0
UI->>Eng : streamTurn(history, params)
Eng->>Bridge : bonsai_generate(..., batch_cb)
Bridge->>LLAMA : decode loop
LLAMA-->>Bridge : tokens
Bridge-->>Eng : batch callback
Eng-->>UI : GenEvent.Chunk
UI->>Eng : cancel()
Eng->>Bridge : bonsai_cancel(handle)
```

**Diagram sources**
- [LlamaLlmEngine.kt:39-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L130)
- [bonsai_bridge.h:30-56](file://native/bridge/bonsai_bridge.h#L30-L56)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)

## Detailed Component Analysis

### Expect/Actual Platform Abstractions
The platform abstraction defines minimal primitives needed by shared code:
- Storage root and free/total bytes
- Device RAM in GB
- Network unmetered check
- Streaming SHA-256
- Memory pressure registration
- Current time
- Local timezone offset in minutes at an epoch timestamp
- Battery state

Android and iOS provide actuals tailored to each OS. Android registers component callbacks for low-memory events and reads battery/storage/network via Android APIs. iOS observes memory-pressure notifications and uses CoreCrypto and Foundation APIs.

```mermaid
classDiagram
class PlatformCommon {
<<expect>>
+modelRootDir() String
+storageInfo() StorageInfo
+deviceRamGb() Int
+isNetworkUnmetered() Boolean
+onMemoryPressure(handler) void
+currentTimeMillis() Long
+localTimezoneOffsetMinutes(epochMs) Int
+batteryInfo() BatteryInfo
}
class Sha256Common {
<<expect>>
+update(bytes, offset, length) void
+digestHex() String
}
class PlatformAndroid {
<<actual>>
+modelRootDir() String
+storageInfo() StorageInfo
+deviceRamGb() Int
+isNetworkUnmetered() Boolean
+onMemoryPressure(handler) void
+currentTimeMillis() Long
+localTimezoneOffsetMinutes(epochMs) Int
+batteryInfo() BatteryInfo
}
class PlatformIOS {
<<actual>>
+modelRootDir() String
+storageInfo() StorageInfo
+deviceRamGb() Int
+isNetworkUnmetered() Boolean
+onMemoryPressure(handler) void
+currentTimeMillis() Long
+localTimezoneOffsetMinutes(epochMs) Int
+batteryInfo() BatteryInfo
}
class Sha256Android {
<<actual>>
+update(bytes, offset, length) void
+digestHex() String
}
class Sha256IOS {
<<actual>>
+update(bytes, offset, length) void
+digestHex() String
}
PlatformCommon <|.. PlatformAndroid : "actual"
PlatformCommon <|.. PlatformIOS : "actual"
Sha256Common <|.. Sha256Android : "actual"
Sha256Common <|.. Sha256IOS : "actual"
```

**Diagram sources**
- [Platform.kt:1-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L55)
- [Platform.android.kt:1-115](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L115)
- [Platform.ios.kt:1-216](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L216)

**Section sources**
- [Platform.kt:1-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L55)
- [Platform.android.kt:1-115](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L115)
- [Platform.ios.kt:1-216](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L216)

### Timezone Offset Handling Across Platforms
To keep timestamps consistent across platforms, the platform abstraction exposes `localTimezoneOffsetMinutes(epochMs)` returning the UTC offset in minutes for any given epoch timestamp. This avoids relying on platform-specific formatters and ensures deterministic behavior when formatting or comparing times.

- Android implementation uses `java.util.TimeZone.getDefault().getOffset(epochMs)` and divides milliseconds by 60,000 to obtain minutes.
- iOS implementation uses `NSTimeZone.localTimeZone.secondsFromGMTForDate(...)` with the epoch converted to seconds, then divides by 60.

```mermaid
flowchart TD
Start(["Call localTimezoneOffsetMinutes(epochMs)"]) --> Android{"Target: Android?"}
Android --> |Yes| TZAndroid["java.util.TimeZone.getDefault().getOffset(epochMs) / 60_000"]
Android --> |No| TZIOS["NSTimeZone.localTimeZone.secondsFromGMTForDate(epochMs/1000) / 60"]
TZAndroid --> Return(["Return offset in minutes"])
TZIOS --> Return
```

**Diagram sources**
- [Platform.kt:45-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L46)
- [Platform.android.kt:105-106](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L106)
- [Platform.ios.kt:198-202](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L198-L202)

**Section sources**
- [Platform.kt:45-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L46)
- [Platform.android.kt:105-106](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L106)
- [Platform.ios.kt:198-202](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L198-L202)

### GPU Offloading and KV Cache Tuning via Expect/Actual
GPU offloading and quantized KV cache are exposed as internal expect functions in AppGraph with platform-specific actuals:
- Android: CPU-only inference path (no GPU layers), f16 KV cache.
- iOS: Metal offloads all layers, q8_0 KV cache halves memory footprint for long contexts.

These values flow into ModelConfig when loading models.

```mermaid
flowchart TD
Start(["AppGraph.ensureModelLoaded"]) --> ReadRAM["Read deviceRamGb()"]
ReadRAM --> DecideCtx{"RAM >= 8GB?"}
DecideCtx --> |Yes| Ctx8k["contextTokens = 8192"]
DecideCtx --> |No| Ctx4k["contextTokens = 4096"]
Ctx8k --> GPULayers["Call platformGpuLayers()"]
Ctx4k --> GPULayers
GPULayers --> KVCache["Call platformQuantizedKv()"]
KVCache --> BuildCfg["Build ModelConfig"]
BuildCfg --> Load["engine.loadModel(path, config)"]
```

**Diagram sources**
- [AppGraph.kt:119-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L119-L133)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

**Section sources**
- [AppGraph.kt:151-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L151-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

### Native Bridge Layer: Stable C ABI Across Platforms
The native bridge defines a narrow C ABI over llama.cpp. Both Android JNI and iOS cinterop consume this contract, enabling stock-to-fork upgrades without Kotlin changes.

- Header declares types and functions for model loading, template rendering, generation, cancellation, and error reporting.
- Implementation manages sessions, tokenization, sampler chain, KV prefix reuse, stop tags, and batching.
- Android JNI wraps the C ABI and bridges callbacks to Kotlin.
- iOS consumes the same header via cinterop.

```mermaid
sequenceDiagram
participant K as "Kotlin (Android)"
participant J as "JNI Wrapper"
participant B as "bonsai_bridge.cpp"
participant L as "llama.cpp"
K->>J : nativeLoad(path, n_ctx, n_gpu_layers, flash_attn, kv_q8)
J->>B : bonsai_load(...)
B->>L : llama_model_load_from_file(...)
L-->>B : model
B-->>J : handle
J-->>K : handle
K->>J : nativeGenerate(handle, prompt, params, callback)
J->>B : bonsai_generate(...)
B->>L : tokenize + prefill + decode loop
L-->>B : tokens
B-->>J : batch callback
J-->>K : onBatch(byte[])
```

**Diagram sources**
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)
- [llama_jni.cpp:52-149](file://native/jni/llama_jni.cpp#L52-L149)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)

### Platform-Specific Build Configurations and Gradle Targets
Gradle configures:
- Kotlin multiplatform targets: Android and iOS (arm64 + simulator arm64).
- iOS framework packaging and cinterop binding to the native bridge.
- Android externalNativeBuild using CMake to build the JNI wrapper and link the static bridge.

```mermaid
graph LR
subgraph "Gradle"
S["shared/build.gradle.kts"]
A["androidApp/build.gradle.kts"]
end
subgraph "Kotlin Targets"
T1["androidTarget"]
T2["iosArm64"]
T3["iosSimulatorArm64"]
end
subgraph "Native"
N1["CMakeLists.txt"]
N2["bonsai-bridge (static)"]
N3["JNI lib (Android)"]
end
S --> T1
S --> T2
S --> T3
S --> N1
N1 --> N2
N1 --> N3
A --> S
```

**Diagram sources**
- [build.gradle.kts (shared):11-36](file://shared/build.gradle.kts#L11-L36)
- [build.gradle.kts (shared):66-93](file://shared/build.gradle.kts#L66-L93)
- [build.gradle.kts (androidApp):1-60](file://androidApp/build.gradle.kts#L1-L60)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

**Section sources**
- [build.gradle.kts (shared):11-36](file://shared/build.gradle.kts#L11-L36)
- [build.gradle.kts (shared):66-93](file://shared/build.gradle.kts#L66-L93)
- [build.gradle.kts (androidApp):1-60](file://androidApp/build.gradle.kts#L1-L60)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

### Example: Adding a Platform Feature Without Changing Shared Logic
To add a new platform capability:
- Declare an expect function in commonMain (e.g., a new platform feature flag).
- Provide actual implementations in androidMain and iosMain.
- Use the expect call in shared business logic.
- If it affects native behavior, extend the C ABI and update both JNI and cinterop bindings.

This keeps shared code unchanged and localizes platform differences.

[No sources needed since this section describes a general pattern]

### Testing Strategies for Cross-Platform Code
- Write tests in commonTest to run on both platforms.
- Use Okio fake filesystem and Kotlin test utilities to avoid platform dependencies.
- Validate catalog invariants (names, sizes, hashes) and visibility rules.

```mermaid
flowchart TD
TStart(["Run commonTest"]) --> Catalog["ModelCatalogTest"]
Catalog --> WellFormed["Validate entries well-formed"]
Catalog --> Mapping["Check mapping matches plan"]
Catalog --> Sizes["Verify sizes and hashes"]
Catalog --> Visibility["Ensure experimental hidden by default"]
Catalog --> RoundTrip["IDs round-trip by name"]
WellFormed --> TEnd(["Pass/Fail"])
Mapping --> TEnd
Sizes --> TEnd
Visibility --> TEnd
RoundTrip --> TEnd
```

**Diagram sources**
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

**Section sources**
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)
- [ModelCatalog.kt:1-161](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt#L1-L161)

## Dependency Analysis
The dependency relationships center around the C ABI boundary and Gradle target wiring:
- Shared Kotlin depends on platform expect/actuals and the engine.
- Engine depends on the native bridge via platform-specific bindings (JNI for Android, cinterop for iOS).
- CMake builds the static bridge and Android JNI wrapper.
- Gradle ties everything together and links the static bridge into the iOS framework.

```mermaid
graph TB
SH["shared/commonMain"]
SA["shared/androidMain"]
SI["shared/iosMain"]
ENG["LlamaLlmEngine"]
BRH["bonsai_bridge.h"]
BRC["bonsai_bridge.cpp"]
JNI["llama_jni.cpp"]
GRADLE["shared/build.gradle.kts"]
CMAKE["native/CMakeLists.txt"]
SH --> SA
SH --> SI
SH --> ENG
ENG --> BRH
SA --> JNI
SI --> BRH
JNI --> BRC
CMAKE --> BRC
CMAKE --> JNI
GRADLE --> CMAKE
GRADLE --> BRH
```

**Diagram sources**
- [build.gradle.kts (shared):11-36](file://shared/build.gradle.kts#L11-L36)
- [build.gradle.kts (shared):66-93](file://shared/build.gradle.kts#L66-L93)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [build.gradle.kts (shared):11-36](file://shared/build.gradle.kts#L11-L36)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

## Performance Considerations
- Inference serialization: LlamaLlmEngine limits parallelism to one to ensure thread-safety of llama contexts.
- Context sizing ladder: native load falls back to smaller context sizes if allocation fails.
- KV prefix reuse: avoids re-evaluating common prefixes across turns.
- Batch flushing: batches ~8 tokens or every 25 ms to balance latency and throughput.
- Platform tuning: iOS offloads all layers and uses q8_0 KV cache; Android runs CPU with f16 KV cache until fork upgrade.
- Timezone calculations: `localTimezoneOffsetMinutes` performs lightweight arithmetic on epoch timestamps and should be called sparingly in hot paths.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and where to look:
- Model load failures: check last error from the native bridge and ensure correct paths and parameters.
- Generation errors: verify prompt length vs context window and sampler parameters.
- Memory pressure: ensure handlers are registered and invoked on both platforms.
- Build issues: confirm CMake variables, ABI filters, and cinterop def files.
- Timezone inconsistencies: verify that callers pass explicit epoch timestamps when formatting or comparing times across regions.

**Section sources**
- [LlamaLlmEngine.kt:39-130](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L130)
- [bonsai_bridge.cpp:133-359](file://native/bridge/bonsai_bridge.cpp#L133-L359)
- [Platform.android.kt:17-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L17-L43)
- [Platform.ios.kt:174-189](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L174-L189)
- [Platform.android.kt:105-106](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L106)
- [Platform.ios.kt:198-202](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L198-L202)
- [build.gradle.kts (shared):66-93](file://shared/build.gradle.kts#L66-L93)

## Conclusion
Kotlin Multiplatform enables robust sharing of business logic while cleanly isolating platform-specific behavior through expect/actual declarations. The narrow C ABI at the native boundary ensures consistent behavior across Android JNI and iOS cinterop, simplifying upgrades and reducing risk. Gradle and CMake coordinate target-specific builds, and tests in commonTest validate critical invariants across platforms. While there are trade-offs—such as file system differences and platform-specific optimizations—the design keeps shared code portable and maintainable. Timezone handling is now consistently abstracted via `localTimezoneOffsetMinutes`, ensuring deterministic cross-platform behavior without relying on platform-specific formatters.