# Deployment and Distribution

<cite>
**Referenced Files in This Document**
- [build.gradle.kts](file://build.gradle.kts)
- [settings.gradle.kts](file://settings.gradle.kts)
- [gradle.properties](file://gradle.properties)
- [androidApp/build.gradle.kts](file://androidApp/build.gradle.kts)
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
- [native/CMakeLists.txt](file://native/CMakeLists.txt)
- [native/ios/build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [native/PIN.md](file://native/PIN.md)
- [iosApp/iosApp/iOSApp.swift](file://iosApp/iosApp/iOSApp.swift)
- [iosApp/iosApp/Info.plist](file://iosApp/iosApp/Info.plist)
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
This document describes the deployment and distribution processes for Bonsai Chat across Android and iOS. It covers build configuration, native integration, signing considerations, release packaging, versioning, changelog guidance, rollback procedures, and platform-specific optimization. The repository uses Gradle with Kotlin Multiplatform, CMake for native builds, and a dedicated script to produce iOS static libraries and an xcframework. There is no CI/CD pipeline defined in this repository; however, the build surfaces are documented so that CI can be added on top.

## Project Structure
The project is organized into three primary modules:
- androidApp: thin Android application module that wires Compose and depends on shared.
- shared: Kotlin Multiplatform module containing common logic, Android JNI bridge wiring, and iOS cinterop bindings.
- native: C/C++ sources for the llama.cpp integration, including the Android JNI layer and iOS static library packaging.

```mermaid
graph TB
A["Gradle Root<br/>build.gradle.kts"] --> B["Settings<br/>settings.gradle.kts"]
B --> C[":androidApp"]
B --> D[":shared"]
D --> E["CMake (Android)<br/>native/CMakeLists.txt"]
D --> F["iOS Script<br/>native/ios/build-llama-xcframework.sh"]
C --> G["Android Manifest<br/>androidApp/src/main/AndroidManifest.xml"]
D --> H["Kotlin/Native cinterop def<br/>shared/src/nativeInterop/cinterop/bonsai.def"]
```

**Diagram sources**
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [shared/build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)

**Section sources**
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [shared/build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)

## Core Components
- Gradle root and settings define plugin management, repositories, and included modules.
- androidApp configures compile SDKs, min/target SDKs, versionCode/versionName, packaging options, and Java/Kotlin targets.
- shared defines Kotlin Multiplatform targets, iOS framework linking to prebuilt static libs, cinterop binding generation, and Android externalNativeBuild (CMake).
- native/CMakeLists.txt is the single source of truth for native builds, building llama.cpp components and the bonsai-bridge, plus the Android JNI shared lib.
- native/ios/build-llama-xcframework.sh builds device and simulator slices, combines them into fat archives, and produces an xcframework.
- gradle.properties sets JVM args, caching, and AGP compatibility flags required by the current setup.

Key responsibilities:
- Versioning: versionCode and versionName are set in the Android module.
- Native integration: CMake builds the bridge and links against llama/ggml; iOS script packages static libs and headers.
- Packaging: Android packaging excludes certain META-INF entries and configures jniLibs packaging mode.

**Section sources**
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [shared/build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)

## Architecture Overview
The build architecture spans Gradle, Kotlin Multiplatform, CMake, and Xcode tooling for iOS.

```mermaid
graph TB
subgraph "Gradle"
R["Root build.gradle.kts"]
S["settings.gradle.kts"]
AA["androidApp/build.gradle.kts"]
SH["shared/build.gradle.kts"]
GP["gradle.properties"]
end
subgraph "Android Build"
CM["CMakeLists.txt"]
JNI["JNI Layer"]
APK["APK/AAB"]
end
subgraph "iOS Build"
IOS_SCRIPT["build-llama-xcframework.sh"]
XF["BonsaiNative.xcframework"]
SLIB["libbonsai-bridge.a"]
end
R --> S
S --> AA
S --> SH
SH --> CM
AA --> APK
SH --> XF
IOS_SCRIPT --> XF
IOS_SCRIPT --> SLIB
CM --> JNI
```

**Diagram sources**
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [shared/build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)

## Detailed Component Analysis

### Android App Bundle Creation and Signing
- Build types: The Android module defines a release build type. Minification is currently disabled due to JNI and large data classes; R8 rules are marked as TBD.
- Versioning: versionCode and versionName are declared in defaultConfig.
- Packaging: META-INF exclusions and jniLibs packaging mode are configured.
- Signing: No keystore or signingConfigs are present in the module. For production, configure signing in the Android module’s build file and inject credentials via environment variables or a secrets store in CI.

```mermaid
flowchart TD
Start(["Start Android Release Build"]) --> VerifySDK["Verify compileSdk/minSdk/targetSdk"]
VerifySDK --> ConfigureVersion["Set versionCode and versionName"]
ConfigureVersion --> BuildShared["Build :shared (KMP + CMake)"]
BuildShared --> BuildAndroid["Build androidApp"]
BuildAndroid --> PackageAAB["Package AAB/APK"]
PackageAAB --> Sign{"Signing Configured?"}
Sign --> |No| Warn["Warn: unsigned artifact"]
Sign --> |Yes| SignStep["Sign with keystore"]
SignStep --> Output["Produce signed AAB/APK"]
Warn --> Output
```

**Diagram sources**
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [shared/build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

**Section sources**
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)

### iOS App Packaging, Code Signing, and Certificates
- Prebuilt static library: The iOS script builds device and simulator slices, combines them into fat archives, and creates an xcframework under native/ios/BonsaiNative.xcframework. It also copies the device slice to native/ios/prebuilt/libbonsai-bridge.a for Kotlin/Native linking.
- Linking: The shared module links the static archive via linkerOpts and generates cinterop bindings from the header directory.
- Code signing: No signing configuration exists in this repository. For App Store distribution, configure code signing in iosApp and ensure the xcframework headers and binaries are available during CI.

```mermaid
sequenceDiagram
participant Dev as "Developer / CI"
participant Script as "build-llama-xcframework.sh"
participant CMake as "CMake/Xcode"
participant Out as "Outputs"
Dev->>Script : Run script
Script->>CMake : Configure llama.cpp per arch
CMake-->>Script : Built libs per arch
Script->>Out : Combine slices into fat archives
Script->>Out : Create BonsaiNative.xcframework
Script->>Out : Copy device slice to libbonsai-bridge.a
Dev->>Dev : Build iosApp using xcframework
```

**Diagram sources**
- [native/ios/build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [shared/build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)

**Section sources**
- [native/ios/build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)
- [shared/build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)

### Native Build Integration (Android and iOS)
- Android: The shared module enables externalNativeBuild with CMake 3.22.1, passes ABI filters (arm64-v8a, x86_64), and sets STL and feature flags. CMake builds the llama library and ggml backends, then the bonsai-bridge static lib, and finally the Android JNI shared lib.
- iOS: The script builds the same bridge and llama/ggml components for both device and simulator architectures, producing an xcframework consumed by the iOS target.

```mermaid
flowchart TD
A["shared/build.gradle.kts"] --> B["externalNativeBuild { cmake }"]
B --> C["native/CMakeLists.txt"]
C --> D["Build llama + ggml"]
D --> E["Build bonsai-bridge (static)"]
E --> F["Android: build JNI shared lib"]
F --> G["Packaging into APK/AAB"]
C -.-> H["iOS: build via script"]
H --> I["Create xcframework"]
I --> J["Link into iosApp"]
```

**Diagram sources**
- [shared/build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)

**Section sources**
- [shared/build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)

### Version Management Strategy
- Android: versionCode and versionName are defined in the Android module’s defaultConfig. Update these values when preparing releases.
- iOS: Version metadata should be managed in iosApp’s Info.plist and Xcode project settings. Ensure consistency with Android versioning policies.
- Changelog: Maintain a separate CHANGELOG.md at the repository root. Generate entries from commit messages or PR descriptions in CI prior to tagging.

Guidelines:
- Increment versionCode for each publishable Android artifact.
- Keep versionName aligned with semantic versioning.
- Tag releases and push tags to trigger CI jobs that generate artifacts and update the changelog.

**Section sources**
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [iosApp/iosApp/Info.plist:1-48](file://iosApp/iosApp/Info.plist#L1-L48)

### Rollback Procedures
- Android: Keep previous signed AABs in a secure artifact store. To roll back, republish the previous artifact or revert the version bump and rebuild.
- iOS: Retain previous IPA/XCFramework outputs and provisioning profiles. Revert commits and rebuild if needed; ensure the xcframework matches the pinned native dependencies.

Best practices:
- Pin native dependencies using the provided pin documentation.
- Use immutable tags for releases and avoid force-pushing to main.
- Validate smoke tests on both platforms before flipping model catalogs or enabling new quantization paths.

**Section sources**
- [native/PIN.md:1-11](file://native/PIN.md#L1-L11)

### Platform-Specific Deployment Considerations
- Android app size:
  - Minification is disabled by default; consider adding R8 rules to reduce size while preserving JNI symbols.
  - ABI filters limit bundled ABIs to arm64-v8a and x86_64; exclude additional ABIs to reduce size.
  - Exclude unnecessary META-INF entries already configured.
- Asset bundling:
  - Model files are loaded at runtime; ensure they are downloaded post-installation rather than bundled to keep the app small.
- Post-installation setup:
  - On first launch, verify native libraries are present and models are downloaded before enabling chat features.

**Section sources**
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [shared/build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)

## Dependency Analysis
The build relies on:
- Gradle plugins for Android, Kotlin Multiplatform, Compose, and serialization.
- CMake 3.22.1 for native builds.
- Xcode toolchain for iOS static library creation and xcframework packaging.
- Vendored llama.cpp submodule, pinned per documentation.

```mermaid
graph LR
GP["gradle.properties"] --> GR["Gradle"]
GR --> AA["androidApp"]
GR --> SH["shared"]
SH --> CM["CMakeLists.txt"]
SH --> IOS["iOS Script"]
CM --> LLAMA["llama.cpp (submodule)"]
IOS --> LLAMA
```

**Diagram sources**
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [shared/build.gradle.kts:1-101](file://shared/build.gradle.kts#L1-L101)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)

**Section sources**
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)

## Performance Considerations
- Enable incremental builds and Gradle daemon tuning via gradle.properties.
- Keep LLVM/GGML backends minimal; only enable what is required for the target platform.
- Avoid bundling large model assets; download them at runtime.
- Consider enabling R8 with carefully curated keep rules for JNI and reflection usage.

## Troubleshooting Guide
- Missing llama.cpp submodule:
  - Symptom: CMake fails indicating the submodule is missing.
  - Resolution: Initialize and update submodules recursively before building.
- iOS build failures:
  - Symptom: Missing prebuilt static library or xcframework.
  - Resolution: Run the iOS script to regenerate outputs; ensure Xcode and CMake are installed and accessible.
- Android JNI issues:
  - Symptom: UnsatisfiedLinkError or missing symbols.
  - Resolution: Verify ABI filters match device architecture; ensure the JNI shared lib is packaged.

**Section sources**
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-113](file://native/ios/build-llama-xcframework.sh#L1-L113)

## Conclusion
Bonsai Chat’s deployment surface centers on Gradle-driven Android and iOS builds with a unified native layer built via CMake and a dedicated iOS script. Versioning is centralized in the Android module, while iOS versioning should be synchronized manually. Signing and CI pipelines are not present in the repository but can be layered on top using the documented build steps. Follow the pinning and upgrade gate guidelines to maintain stability when switching native dependencies.

## Appendices

### CI/CD Pipeline Guidance
- Triggers: Push to main and pull requests; tag pushes for releases.
- Jobs:
  - Setup: Install JDK 17, Android SDK, NDK, CMake 3.22.1, Xcode.
  - Native: Initialize submodules; build Android JNI via CMake; run iOS script to produce xcframework.
  - Android: Assemble release AAB; sign with keystore; upload to Play Console.
  - iOS: Archive iosApp; sign with provisioning profile; upload to App Store Connect.
- Artifacts: Signed AAB, IPA, logs, and generated xcframework.
- Security: Inject keystore and provisioning secrets via CI secrets; never commit credentials.