# iOS xcFramework Build Process

<cite>
**Referenced Files in This Document**
- [build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [CMakeLists.txt](file://native/CMakeLists.txt)
- [PIN.md](file://native/PIN.md)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
- [build.gradle.kts (shared)](file://shared/build.gradle.kts)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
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
This document explains how the project builds an iOS xcFramework that bundles llama.cpp and a small native bridge for use by the Kotlin/Native shared module and the iOS app. It covers:
- The shell script automation that compiles device and simulator slices and combines them into an xcFramework.
- CMake configuration used to build only what is needed, including Metal backend selection.
- How the resulting artifacts are linked into the Kotlin/Native framework consumed by iosApp.
- Customization points for architectures, deployment targets, and build flags.
- Integration options via Swift Package Manager or manual linking.
- Code signing and App Store submission considerations.

## Project Structure
The iOS native build lives under `native/`, with the primary entry point being a shell script that orchestrates CMake and Xcode toolchains. The Kotlin/Native side consumes the produced static libraries through cinterop and linker options.

```mermaid
graph TB
A["native/ios/build-llama-xcframework.sh"] --> B["native/CMakeLists.txt"]
B --> C["native/llama.cpp (submodule)"]
B --> D["native/bridge/bonsai_bridge.cpp"]
A --> E["native/ios/prebuilt/libbonsai-bridge.a"]
A --> F["native/ios/BonsaiNative.xcframework"]
G["shared/build.gradle.kts"] --> E
G --> H["shared/src/nativeInterop/cinterop/bonsai.def"]
H --> D
```

**Diagram sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [build.gradle.kts (shared):1-93](file://shared/build.gradle.kts#L1-L93)

**Section sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build.gradle.kts (shared):1-93](file://shared/build.gradle.kts#L1-L93)

## Core Components
- Shell script: Builds per-architecture slices for device and simulator, then creates an xcFramework and a single-device fat archive for Kotlin/Native development.
- CMake configuration: Defines the minimal llama.cpp/ggml build graph, enables Metal, and adds the bridge target.
- Bridge header: Stable C ABI boundary between Kotlin/Native and native code.
- Kotlin/Native integration: cinterop definition and force-load of the static library into the Shared framework.

Key responsibilities:
- Architecture selection and sysroot handling for device vs simulator.
- Deployment target control via environment variables.
- Static library combination using libtool.
- xcFramework creation with headers included.
- Strict validation of required archives and slice presence to prevent partial bundles.

**Section sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [build.gradle.kts (shared):1-93](file://shared/build.gradle.kts#L1-L93)

## Architecture Overview
The build pipeline produces two outputs:
- A fat static archive for the device slice used during Kotlin/Native development.
- An xcFramework containing both device and simulator slices plus headers for distribution and App Store builds.

```mermaid
flowchart TD
Start(["Run build-llama-xcframework.sh"]) --> Env["Read ARCHS and DEPLOYMENT_TARGET from env"]
Env --> LoopArch{"For each architecture"}
LoopArch --> |arm64| Device["Configure + build device slice<br/>iOS arm64"]
LoopArch --> |os-x86_64-sim| Sim["Configure + build simulator slice<br/>x86_64 iphonesimulator"]
Device --> CollectLibs["Discover required .a files"]
Sim --> CollectLibs
CollectLibs --> Validate["Validate required archives"]
Validate --> Combine["libtool -static to combine per platform"]
Combine --> SkipEmpty{"Skip empty slices?"}
SkipEmpty --> |Yes| NextSlice["Proceed to next slice"]
SkipEmpty --> |No| XCF["xcodebuild -create-xcframework"]
NextSlice --> XCF
XCF --> CheckOS{"iPhoneOS slice exists?"}
CheckOS --> |No| Fail["Fail: no iphoneos slice"]
CheckOS --> |Yes| Output["BonsaiNative.xcframework"]
Combine --> DevCopy["Copy device slice to prebuilt/libbonsai-bridge.a"]
DevCopy --> Size["Report artifact size"]
Size --> End(["Done"])
```

**Diagram sources**
- [build-llama-xcframework.sh:19-113](file://native/ios/build-llama-xcframework.sh#L19-L113)

## Detailed Component Analysis

### Shell Script Automation
Responsibilities:
- Accepts environment variables to customize architectures and minimum deployment target.
- Iterates over architectures, configuring and building device and simulator slices separately.
- Uses CMake with Xcode generator to compile llama.cpp and the bridge.
- Combines per-platform static archives into a single fat archive.
- Creates an xcFramework with headers and libraries.
- Copies the device slice for Kotlin/Native development convenience.
- Enforces strict validation to prevent partial bundles and reports generated artifact sizes.

Customization points:
- BONSAI_IOS_ARCHS: space-separated list of supported architectures.
- BONSAI_IOS_MIN: minimum iOS deployment target.

Build flags:
- Disables examples, tests, server, curl, and OpenMP.
- Enables Metal backend for GPU acceleration on Apple platforms.
- Forces `-DBUILD_SHARED_LIBS=OFF` to ensure static archives are produced.
- Disables code signing via `-DCMAKE_XCODE_ATTRIBUTE_CODE_SIGNING_ALLOWED=NO`.

Validation and safety:
- Dynamically discovers all `lib*.a` archives under the bridge build tree instead of hardcoding paths.
- Verifies presence of required archives: `libbonsai-bridge.a`, `libllama.a`, `libggml.a`, `libggml-base.a`, `libggml-cpu.a`, and `libggml-metal.a`.
- Skips empty slices when combining per platform to avoid xcodebuild failures.
- Ensures the iPhoneOS slice exists before creating the xcFramework.
- Reports the final artifact size for quick verification.

```mermaid
sequenceDiagram
participant Dev as "Developer"
participant Script as "build-llama-xcframework.sh"
participant CMake as "CMake/Xcode"
participant Libtool as "libtool"
participant XCB as "xcodebuild"
Dev->>Script : Run script with env vars
Script->>CMake : Configure per arch (device/sim)<br/>with BUILD_SHARED_LIBS=OFF<br/>and CODE_SIGNING_ALLOWED=NO
CMake-->>Script : Build .a files
Script->>Script : Discover and validate required archives
Script->>Libtool : Combine per platform (skip empty slices)
Libtool-->>Script : combined-*.a
Script->>XCB : Create xcframework (ensure iPhoneOS slice)
XCB-->>Script : BonsaiNative.xcframework
Script-->>Dev : Outputs ready with size report
```

**Diagram sources**
- [build-llama-xcframework.sh:19-113](file://native/ios/build-llama-xcframework.sh#L19-L113)

**Section sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)

### CMake Configuration
Responsibilities:
- Validates presence of the llama.cpp submodule.
- Forces minimal feature set for llama.cpp and ggml.
- Adds the bridge target and links it against llama.
- Exposes include directories for cinterop.

Notes:
- Android-specific JNI target is conditionally added; iOS uses the same file but only the bridge and static libs.
- Fork upgrade path is documented in PIN.md and requires no changes here.

```mermaid
classDiagram
class CMakeConfig {
+LLAMA_DIR
+add_subdirectory(llama-build)
+add_library(bonsai-bridge STATIC)
+target_include_directories()
+target_link_libraries()
}
class LlamaCpp {
+llama
+ggml backends
}
class Bridge {
+bonsai_bridge.cpp
+C API surface
}
CMakeConfig --> LlamaCpp : "adds subdirectory"
CMakeConfig --> Bridge : "compiles and links"
```

**Diagram sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

### Bridge Header and Kotlin/Native Interop
Responsibilities:
- Provides a narrow C ABI for loading models, applying templates, generating text, and error reporting.
- Used by both Android JNI and iOS cinterop.
- Kotlin/Native cinterop reads the header to generate bindings; the actual static library is force-loaded into the Shared framework.

```mermaid
flowchart LR
H["bonsai_bridge.h"] --> K["Kotlin cinterop (bonsai.def)"]
K --> S["Shared.framework (Kotlin/Native)"]
S --> App["iosApp"]
L["libbonsai-bridge.a"] -.force_load.-> S
```

**Diagram sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [build.gradle.kts (shared):22-35](file://shared/build.gradle.kts#L22-L35)

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [build.gradle.kts (shared):1-93](file://shared/build.gradle.kts#L1-L93)

### Framework Bundling and Metadata
- Per-architecture static archives are discovered dynamically and validated before bundling.
- Required archives (`libbonsai-bridge.a`, `libllama.a`, `libggml.a`, `libggml-base.a`, `libggml-cpu.a`, `libggml-metal.a`) must be present; otherwise the build fails early.
- Per-platform static archives are combined into a single fat archive using libtool, skipping empty slices to avoid xcodebuild rejections.
- The xcFramework is created with xcodebuild, bundling headers from the bridge directory.
- The iPhoneOS slice is mandatory; its absence causes an immediate failure.
- The device slice is copied to a known location for Kotlin/Native development workflows.
- Final artifact size is reported for quick verification.

```mermaid
flowchart TD
A["Discovered per-arch .a files"] --> B["Validate required archives"]
B --> C["Combine per platform (skip empty slices)"]
C --> D["Ensure iPhoneOS slice exists"]
D --> E["Create xcframework with headers"]
E --> F["BonsaiNative.xcframework"]
C --> G["Device slice copy for dev"]
G --> H["Report artifact size"]
```

**Diagram sources**
- [build-llama-xcframework.sh:61-113](file://native/ios/build-llama-xcframework.sh#L61-L113)

**Section sources**
- [build-llama-xcframework.sh:61-113](file://native/ios/build-llama-xcframework.sh#L61-L113)

## Dependency Analysis
- The shell script depends on CMake, Xcode tools, and libtool.
- CMake depends on the llama.cpp submodule and the bridge source.
- Kotlin/Native depends on the generated cinterop bindings and the static library.

```mermaid
graph TB
Script["build-llama-xcframework.sh"] --> CMake["CMakeLists.txt"]
CMake --> Sub["llama.cpp submodule"]
CMake --> BridgeSrc["bonsai_bridge.cpp"]
Gradle["shared/build.gradle.kts"] --> Static["prebuilt/libbonsai-bridge.a"]
Gradle --> Def["bonsai.def"]
Def --> BridgeHdr["bonsai_bridge.h"]
```

**Diagram sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build.gradle.kts (shared):1-93](file://shared/build.gradle.kts#L1-L93)
- [bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)

**Section sources**
- [build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [build.gradle.kts (shared):1-93](file://shared/build.gradle.kts#L1-L93)

## Performance Considerations
- Metal backend is enabled for GPU acceleration on Apple platforms.
- Examples, tests, server, curl, and OpenMP are disabled to reduce binary size and build time.
- Using static archives avoids dynamic linking overhead and simplifies distribution.
- Strict validation prevents partial bundles that could cause runtime failures.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Architecture mismatch: Ensure BONSAI_IOS_ARCHS includes the correct values for your target (e.g., arm64 for device, os-x86_64-sim for simulator). Verify that the xcFramework contains slices for both device and simulator.
- Deployment target errors: Set BONSAI_IOS_MIN to match your app’s minimum deployment target.
- Missing submodule: If CMake reports missing llama.cpp, initialize and update the submodule before building.
- Linker errors in Kotlin/Native: Confirm that the static library exists at the expected path and that force_load is configured in the Shared framework settings.
- Signing problems: Ensure the xcFramework is signed consistently with the app bundle. For App Store submissions, verify that all embedded frameworks are properly signed and entitlements are correct.
- Missing required archives: The build now validates `libbonsai-bridge.a`, `libllama.a`, `libggml.a`, `libggml-base.a`, `libggml-cpu.a`, and `libggml-metal.a`. If any are missing, fix the CMake configuration or rebuild the affected target.
- Empty slices: If a platform slice has no archives, the script skips it. Ensure BONSAI_IOS_ARCHS includes architectures that produce valid slices.
- No iPhoneOS slice: The build fails if the iPhoneOS slice is not built. Include arm64 in BONSAI_IOS_ARCHS to guarantee a device slice.
- Artifact size verification: Use the printed size output to confirm the expected binary size after building.

**Section sources**
- [build-llama-xcframework.sh:19-113](file://native/ios/build-llama-xcframework.sh#L19-L113)
- [CMakeLists.txt:13-17](file://native/CMakeLists.txt#L13-L17)
- [build.gradle.kts (shared):22-35](file://shared/build.gradle.kts#L22-L35)

## Conclusion
The iOS xcFramework build process is driven by a concise shell script that configures and builds per-architecture slices, validates required archives, combines them into fat archives, and packages everything into an xcFramework. CMake centralizes the native build graph, while the bridge header defines a stable ABI for Kotlin/Native interop. With stricter validation, disabled code signing during build, and clear artifact size reporting, teams can integrate the framework into their iOS apps and submit to the App Store with confidence.

[No sources needed since this section summarizes without analyzing specific files]