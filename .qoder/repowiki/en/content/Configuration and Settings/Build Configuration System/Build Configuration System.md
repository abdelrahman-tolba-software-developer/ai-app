# Build Configuration System

<cite>
**Referenced Files in This Document**
- [build.gradle.kts](file://build.gradle.kts)
- [settings.gradle.kts](file://settings.gradle.kts)
- [gradle.properties](file://gradle.properties)
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
- [androidApp/build.gradle.kts](file://androidApp/build.gradle.kts)
- [native/CMakeLists.txt](file://native/CMakeLists.txt)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [shared/src/nativeInterop/cinterop/bonsai.def](file://shared/src/nativeInterop/cinterop/bonsai.def)
- [native/ios/build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [native/PIN.md](file://native/PIN.md)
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
This document explains the Gradle build configuration system for Bonsai Chat, focusing on:
- Root and settings configuration for a multi-module Kotlin Multiplatform project
- Shared module setup with native interop and platform-specific compilation
- Version catalog usage for centralized dependency management
- Android and iOS platform-specific build configurations
- How to add modules, configure variants, and customize tasks
- The native bridge contract that isolates app code from upstream llama.cpp changes

The build is designed so that the public C ABI exposed by `bonsai_bridge.h` remains stable across stock and fork upgrades of llama.cpp.

## Project Structure
Bonsai Chat uses a small multi-module Gradle project:
- `shared`: Kotlin Multiplatform library containing shared logic, Compose UI, networking, and native interop definitions
- `androidApp`: Android application shell depending on `shared`
- `native`: Native sources (C/C++), CMake configuration, and iOS build helper script
- `gradle/libs.versions.toml`: Centralized versions and libraries
- `gradle.properties`: Global Gradle and Android flags

```mermaid
graph TB
A["Root build.gradle.kts"] --> B["settings.gradle.kts"]
B --> C[":shared"]
B --> D[":androidApp"]
C --> E["native/CMakeLists.txt"]
C --> F["shared/src/nativeInterop/cinterop/bonsai.def"]
C --> G["native/bridge/bonsai_bridge.h"]
C --> H["native/ios/build-llama-xcframework.sh"]
I["gradle/libs.versions.toml"] --> A
I --> C
I --> D
J["gradle.properties"] --> A
J --> C
J --> D
```

**Diagram sources**
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)

**Section sources**
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)

## Core Components
- Root build file declares plugins centrally via version catalogs and applies them lazily to avoid classloader duplication
- Settings configures plugin and dependency repositories, enables type-safe project accessors, and includes modules
- Shared module applies Kotlin Multiplatform, Android Library, Compose Multiplatform, and serialization plugins; defines Android and iOS targets; configures cinterop and static linking; integrates CMake for JNI
- Android app module depends on `shared`, sets application metadata, packaging options, and Java/Kotlin JVM targets
- Version catalog centralizes all third-party versions and plugin IDs
- Native layer uses CMake as the single source of truth for building the bridge and optional JNI wrapper; iOS build script produces prebuilt static archives and an xcframework

**Section sources**
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

## Architecture Overview
The build orchestrates three layers:
- Gradle and Kotlin Multiplatform compile shared Kotlin code into Android classes and iOS frameworks
- CMake builds native artifacts: a static bridge library and, on Android, a JNI shared library
- iOS build script compiles llama.cpp and the bridge into fat static archives and an xcframework consumed by the iOS target

```mermaid
graph TB
subgraph "Gradle"
S["settings.gradle.kts"]
R["root build.gradle.kts"]
V["gradle/libs.versions.toml"]
P["gradle.properties"]
SH["shared/build.gradle.kts"]
AA["androidApp/build.gradle.kts"]
end
subgraph "Kotlin Multiplatform"
KAndroid["Android target"]
KIos["iOS targets"]
end
subgraph "Native"
CM["native/CMakeLists.txt"]
BR["native/bridge/bonsai_bridge.h"]
IOS["native/ios/build-llama-xcframework.sh"]
CI["shared/src/nativeInterop/cinterop/bonsai.def"]
end
S --> R
R --> SH
R --> AA
V --> R
V --> SH
V --> AA
P --> R
P --> SH
P --> AA
SH --> KAndroid
SH --> KIos
SH --> CM
SH --> CI
SH --> BR
AA --> SH
IOS --> BR
IOS --> CM
```

**Diagram sources**
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

## Detailed Component Analysis

### Root Build Configuration
- Declares Android, Compose, Kotlin Multiplatform, and serialization plugins using aliases from the version catalog
- Applies plugins with `apply false` to prevent duplicate loading in subprojects
- Keeps root build minimal; actual configuration lives in modules

Key responsibilities:
- Centralize plugin availability
- Avoid classloader duplication across modules

**Section sources**
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)

### Settings and Module Organization
- Sets project name and enables type-safe project accessors
- Configures plugin and dependency repositories for Google, Maven Central, and Gradle Plugin Portal
- Includes `:shared` and `:androidApp` modules

Notes:
- iOS is not included here because it consumes the shared framework produced by the shared module; the iOS app is configured outside Gradle or via Xcode integration

**Section sources**
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)

### Shared Module Build Configuration
- Applies Kotlin Multiplatform, Android Library, Compose Multiplatform, Compose Compiler, and Serialization plugins
- Configures:
  - Android target with JVM 17
  - iOS targets: device arm64 and simulator arm64
  - Static framework output named `Shared`
  - Force-load of prebuilt static archive for the native bridge
  - cinterop definition for `bonsai` binding to `bonsai_bridge.h`
- Source sets:
  - commonMain: Compose runtime, foundation, UI, Material3, resources, coroutines core, serialization JSON, datetime, Okio, Ktor client core
  - androidMain: Ktor client OkHttp and coroutines Android
  - iosMain: Ktor client Darwin
- Android block:
  - Uses classic AGP DSL due to `android.newDsl=false`
  - Sets namespace, compile SDK, min SDK
  - Configures externalNativeBuild with CMake path, arguments, and ABI filters
  - Links CMake at `native/CMakeLists.txt`

Important details:
- Static linking of `libbonsai-bridge.a` is required for iOS targets
- cinterop package is `com.bonsai.chat.cinterop`
- ABI filters include `arm64-v8a` and `x86_64`

**Section sources**
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)

### Android App Module Build Configuration
- Applies Kotlin Android, Android Application, and Compose Compiler plugins
- Classic AGP DSL used for consistency with shared module
- Application ID, SDK levels, versioning set in defaultConfig
- Release build disables minification temporarily due to JNI and large data classes
- Packaging excludes certain META-INF licenses and disables legacy JNI packaging
- Java and Kotlin JVM targets set to 17
- Depends on `projects.shared`

**Section sources**
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)

### Version Catalog System
Centralizes:
- Versions for Kotlin, Compose Multiplatform, AGP, Android SDKs, Coroutines, Serialization, Ktor, Okio, Lifecycle, Activity Compose, and test libraries
- Library coordinates grouped by feature area
- Plugin IDs mapped to their versions

Usage:
- Root and modules reference versions via `libs.versions.*`
- Plugins are referenced via `alias(libs.plugins.*)`

Version constraints:
- Kotlin must be compatible with Compose Multiplatform’s klib ABI
- AGP 9 requires specific minor SDK version installed

**Section sources**
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)

### Native Interop and CMake Integration
- CMake is the single source of truth for native builds
- Checks for llama.cpp submodule presence and fails fast if missing
- Builds only necessary components: llama library and ggml backends
- Creates static `bonsai-bridge` library linked against `llama`
- On Android, creates shared `bonsai` JNI library linked against `bonsai-bridge` and logs
- Excludes OpenMP and server/examples/tests to reduce binary size

Integration points:
- Android: driven by `externalNativeBuild { cmake }` in shared module
- iOS: driven by `native/ios/build-llama-xcframework.sh` which reuses the same variables and outputs static archives consumed by Kotlin/Native

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

### cinterop Definition and Bridge Contract
- cinterop definition binds Kotlin to `bonsai_bridge.h`
- Package generated under `com.bonsai.chat.cinterop`
- Include directories point to `native/bridge`
- Comment notes that static libraries are force-loaded via framework linker options after the iOS build script runs

Bridge contract:
- Stable C ABI over llama.cpp
- Functions for model load/unload, template rendering, synchronous generation, cancellation, and error reporting
- Callback-based streaming of UTF-8 batches

Upgrade path:
- Fork upgrade is a submodule pointer swap plus rebuild; no Kotlin changes required

**Section sources**
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

### iOS Build Script and Prebuilt Artifacts
- Compiles llama.cpp and the bridge per architecture
- Produces:
  - Fat static archive `libbonsai-bridge.a` for device slice
  - `BonsaiNative.xcframework` combining device and simulator slices
- Uses CMake with Xcode generator and Metal backend enabled
- Copies device slice into `native/ios/prebuilt/` for Kotlin/Native linking

Environment:
- Architectures configurable via `BONSAI_IOS_ARCHS`
- Deployment target configurable via `BONSAI_IOS_MIN`

**Section sources**
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

### Global Gradle Properties
- Enables AndroidX and official Kotlin code style
- Configures Kotlin/Native debug info type and incremental builds
- Sets JVM heap and metaspace limits
- Enables Gradle build cache
- Disables configuration cache
- Android flags:
  - Non-transitive R class
  - Classic AGP pairing restored via `android.builtInKotlin=false` and `android.newDsl=false` to keep `externalNativeBuild { cmake }` available

**Section sources**
- [gradle.properties:1-22](file://gradle.properties#L1-L22)

## Dependency Analysis
The build has clear separation between Kotlin and native layers:
- Gradle manages Kotlin and Android dependencies through the version catalog
- CMake manages native dependencies (llama.cpp and ggml)
- iOS build script bridges CMake outputs into static archives consumed by Kotlin/Native

```mermaid
graph LR
VC["gradle/libs.versions.toml"] --> SH["shared/build.gradle.kts"]
VC --> AA["androidApp/build.gradle.kts"]
SH --> CM["native/CMakeLists.txt"]
SH --> CI["shared/src/nativeInterop/cinterop/bonsai.def"]
SH --> BR["native/bridge/bonsai_bridge.h"]
AA --> SH
IOS["native/ios/build-llama-xcframework.sh"] --> BR
IOS --> CM
```

**Diagram sources**
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [shared/src/nativeInterop/cinterop/bonsai.def:1-7](file://shared/src/nativeInterop/cinterop/bonsai.def#L1-L7)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

**Section sources**
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

## Performance Considerations
- Disable unnecessary features in CMake to reduce native binary size and build time
- Use static linking for iOS to simplify distribution and avoid dynamic symbol resolution issues
- Keep release minification disabled until R8 rules are tuned for JNI and large data classes
- Enable Gradle build cache and incremental Kotlin/Native builds
- Limit Android ABIs to those needed for development and testing

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Missing llama.cpp submodule:
  - CMake fails early with a fatal error instructing to initialize the submodule
- iOS build failures:
  - Ensure Xcode and CMake are available; use Android SDK CMake if needed
  - Verify environment variables for architectures and deployment target
- Android build failures:
  - Confirm classic AGP DSL is active via `android.newDsl=false`
  - Ensure ABI filters match your device/emulator
- Kotlin/Native linking errors:
  - Ensure `libbonsai-bridge.a` exists under `native/ios/prebuilt/`
  - Confirm cinterop package matches the generated bindings

**Section sources**
- [native/CMakeLists.txt:13-17](file://native/CMakeLists.txt#L13-L17)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [gradle.properties:15-22](file://gradle.properties#L15-L22)
- [shared/build.gradle.kts:22-36](file://shared/build.gradle.kts#L22-L36)

## Conclusion
The build system cleanly separates concerns:
- Gradle and Kotlin Multiplatform manage cross-platform Kotlin and Android artifacts
- CMake and the iOS script manage native builds and produce stable artifacts
- The version catalog centralizes dependency versions and plugin IDs
- The narrow C ABI ensures that upstream changes can be adopted with minimal effort

This structure supports rapid iteration on shared logic while keeping native complexity isolated and reproducible.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Adding a New Module
Steps:
- Add an `include(":yourModule")` line in settings
- Create a module directory with its own `build.gradle.kts`
- Apply necessary plugins via version catalog aliases
- Declare dependencies using `libs.*` references
- If native code is needed, extend CMake and update cinterop definitions accordingly

**Section sources**
- [settings.gradle.kts:31-33](file://settings.gradle.kts#L31-L33)
- [gradle/libs.versions.toml:49-57](file://gradle/libs.versions.toml#L49-L57)

### Configuring Build Variants
- Android:
  - Use `buildTypes` to toggle minification, signing, and resource processing
  - Adjust packaging options for native libraries and license files
- iOS:
  - Configure architectures and deployment target via environment variables before running the build script
  - Use the xcframework for App Store distribution

**Section sources**
- [androidApp/build.gradle.kts:27-40](file://androidApp/build.gradle.kts#L27-L40)
- [native/ios/build-llama-xcframework.sh:19-21](file://native/ios/build-llama-xcframework.sh#L19-L21)

### Customizing Compilation Tasks
- Kotlin:
  - Set JVM targets in `kotlin { compilerOptions { jvmTarget.set(...) } }`
- Android:
  - Set Java compatibility via `compileOptions`
- Native:
  - Modify CMake flags to enable/disable features or adjust compiler options
  - Update ABI filters in shared module’s `defaultConfig.externalNativeBuild.cmake`

**Section sources**
- [shared/build.gradle.kts:12-16](file://shared/build.gradle.kts#L12-L16)
- [androidApp/build.gradle.kts:42-45](file://androidApp/build.gradle.kts#L42-L45)
- [native/CMakeLists.txt:19-27](file://native/CMakeLists.txt#L19-L27)
- [shared/build.gradle.kts:76-84](file://shared/build.gradle.kts#L76-L84)

### Platform-Specific Build Configurations

#### Android
- Namespace, compile SDK, min SDK, and target SDK are set in both shared and app modules
- ExternalNativeBuild links CMake and filters ABIs
- Packaging excludes conflicting META-INF entries and disables legacy JNI packaging

**Section sources**
- [shared/build.gradle.kts:70-92](file://shared/build.gradle.kts#L70-L92)
- [androidApp/build.gradle.kts:14-40](file://androidApp/build.gradle.kts#L14-L40)

#### iOS
- Targets defined for device and simulator
- Static framework output configured with base name and static flag
- Force-load of prebuilt static archive for native bridge
- cinterop bound to `bonsai_bridge.h` with include directories
- Build script produces xcframework and device slice for Kotlin/Native linking

**Section sources**
- [shared/build.gradle.kts:18-36](file://shared/build.gradle.kts#L18-L36)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

### Signing Configuration
- Not present in current configuration
- Add signingConfigs and apply to build types when ready for release builds

[No sources needed since this section provides general guidance]

### Resource Processing
- Android packaging excludes specific META-INF licenses
- JNI packaging uses modern layout
- iOS resources are managed by Xcode; Gradle does not process iOS resources directly

**Section sources**
- [androidApp/build.gradle.kts:33-40](file://androidApp/build.gradle.kts#L33-L40)