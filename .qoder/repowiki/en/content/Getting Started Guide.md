# Getting Started Guide

<cite>
**Referenced Files in This Document**
- [settings.gradle.kts](file://settings.gradle.kts)
- [build.gradle.kts](file://build.gradle.kts)
- [gradle.properties](file://gradle.properties)
- [libs.versions.toml](file://gradle/libs.versions.toml)
- [androidApp/build.gradle.kts](file://androidApp/build.gradle.kts)
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
- [native/CMakeLists.txt](file://native/CMakeLists.txt)
- [native/PIN.md](file://native/PIN.md)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [native/bridge/bonsai_bridge.cpp](file://native/bridge/bonsai_bridge.cpp)
- [native/jni/llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [native/ios/build-llama-xcframework.sh](file://native/ios/build-llama-xcframework.sh)
- [androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
</cite>

## Table of Contents
1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Prerequisites](#prerequisites)
4. [Installation and Environment Setup](#installation-and-environment-setup)
5. [Building the Project](#building-the-project)
6. [First Launch Experience](#first-launch-experience)
7. [Native Bridge Verification](#native-bridge-verification)
8. [Troubleshooting](#troubleshooting)
9. [Conclusion](#conclusion)

## Introduction
This guide helps you set up, build, and run Bonsai Chat on Android and iOS. It covers prerequisites, environment setup, Gradle-based builds for both platforms, the multi-module structure, first launch behavior (including model download), and verification that the native bridge is compiled and linked correctly.

## Project Structure
Bonsai Chat uses a Kotlin Multiplatform layout with three top-level modules:
- androidApp: thin Android application shell that boots the shared UI and platform bootstrap.
- shared: Kotlin Multiplatform module containing business logic, UI, and platform-specific implementations. It also drives the native CMake build for Android and links the prebuilt iOS static library.
- native: C/C++ code implementing the narrow C ABI over llama.cpp, plus Android JNI glue and an iOS build script that produces a static archive and xcframework.

```mermaid
graph TB
subgraph "Gradle Modules"
A["androidApp"]
S["shared"]
end
subgraph "Native Layer"
N["native/CMakeLists.txt"]
B["native/bridge<br/>bonsai_bridge.h/.cpp"]
J["native/jni/llama_jni.cpp"]
X["native/ios/build-llama-xcframework.sh"]
end
subgraph "External"
L["llama.cpp (submodule)"]
end
A --> S
S --> N
N --> B
N --> J
N --> L
S --> X
```

**Diagram sources**
- [settings.gradle.kts:31-33](file://settings.gradle.kts#L31-L33)
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)

**Section sources**
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)

## Prerequisites
- JDK 17 or newer (required by AGP 9 and Kotlin/JVM targets).
- Android SDK with compileSdk 37.1+ installed via sdkmanager (for example, platforms;android-37.2).
- Android Studio with AGP 9.x tooling.
- Xcode and command-line tools for iOS builds.
- CMake 3.22.1 (the Android SDK ships one; the iOS script can use it if on PATH).
- Git with submodules enabled (the project requires llama.cpp as a submodule).

Notes:
- The app targets minSdk 26 and compiles against Android 37.
- Kotlin version is pinned to 2.4.20 to match Compose Multiplatform’s klib ABI.
- AGP 9 compatibility flags are set to keep the classic LibraryExtension DSL so externalNativeBuild { cmake } works in :shared.

**Section sources**
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [androidApp/build.gradle.kts:12-46](file://androidApp/build.gradle.kts#L12-L46)
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)

## Installation and Environment Setup
1. Install JDK 17+, Android SDK (compileSdk 37.1+), Xcode, and CMake 3.22.1.
2. Clone the repository and initialize submodules:
   - git clone <repo-url>
   - cd ai-app
   - git submodule update --init --recursive
3. Open the project in Android Studio. Ensure the correct JDK and Android SDK paths are configured.
4. Verify Gradle wrapper availability:
   - ./gradlew --version

The root settings file includes only shared and androidApp. iOS builds are driven from the shared module’s Kotlin/Native configuration and the native iOS script.

**Section sources**
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [native/CMakeLists.txt:11-17](file://native/CMakeLists.txt#L11-L17)

## Building the Project
### Android Build
Use the Gradle wrapper to build the Android application. The shared module triggers the native CMake build for the JNI bridge automatically during compilation.

- Build debug APK:
  - ./gradlew :androidApp:assembleDebug
- Run on a connected device or emulator:
  - ./gradlew :androidApp:installDebug
- Build release APK:
  - ./gradlew :androidApp:assembleRelease

What happens under the hood:
- :shared configures externalNativeBuild pointing at native/CMakeLists.txt with ANDROID_STL=c++_static and BONSAI_ANDROID=ON, building arm64-v8a and x86_64 ABIs.
- native/CMakeLists.txt checks for the llama.cpp submodule, builds ggml backends, and links bonsai-bridge into libbonsai.so via the JNI layer.

**Section sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [androidApp/build.gradle.kts:12-60](file://androidApp/build.gradle.kts#L12-L60)

### iOS Build
iOS builds require Xcode and CMake. The shared module links a prebuilt static archive produced by the iOS script.

- Build the iOS static bundle and xcframework:
  - bash native/ios/build-llama-xcframework.sh
- Open iosApp in Xcode and build/run for simulator or device.

What happens under the hood:
- The script builds llama.cpp with Metal enabled, then builds bonsai-bridge per architecture, combines slices, and outputs:
  - native/ios/prebuilt/libbonsai-bridge.a
  - native/ios/BonsaiNative.xcframework
- The shared module’s iOS targets statically link libbonsai-bridge.a and configure cinterop bindings using native/bridge/bonsai_bridge.h.

**Section sources**
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/build.gradle.kts:18-36](file://shared/build.gradle.kts#L18-L36)

## First Launch Experience
On first launch, the app initializes the dependency graph, reconciles recommended models based on device RAM, and auto-starts a download when on an unmetered network. Subsequent launches reuse downloaded weights.

Key behaviors:
- AppGraph.init constructs SettingsStore, ModelDownloader, DownloadRepository, ChatRepository, LlamaLlmEngine, and ChatViewModel.
- On first launch, if not already done, the app starts downloading the recommended model on unmetered networks.
- ensureModelLoaded lazily loads the active model before the first chat turn, applying platform-specific context size, GPU layers, flash attention, and KV cache quantization.

Platform differences:
- Android runs CPU inference by default (no GPU layers).
- iOS offloads all layers to Metal and uses q8_0 KV cache to reduce memory usage.

```mermaid
sequenceDiagram
participant User as "User"
participant Activity as "MainActivity"
participant Graph as "AppGraph"
participant DL as "DownloadRepository"
participant Engine as "LlamaLlmEngine"
User->>Activity : Launch app
Activity->>Graph : init()
Graph->>DL : reconcile(deviceRamGb)
Graph->>Graph : firstLaunchAutoStart()
alt Unmetered network
DL-->>Graph : start(recommended)
else Metered network
Graph-->>Graph : skip auto-download
end
User->>Graph : Send first message
Graph->>Graph : ensureModelLoaded()
Graph->>Engine : loadModel(path, config)
Engine-->>Graph : ready
Graph-->>User : Chat available
```

**Diagram sources**
- [androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt:15-24](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L15-L24)
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt:119-133](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L119-L133)
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt:135-148](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L135-L148)
- [shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

## Native Bridge Verification
Verify that the native bridge is compiled and linked correctly on each platform.

Android:
- Confirm libbonsai.so is packaged for arm64-v8a and x86_64.
- Check that JNI_OnLoad registers methods for com.bonsai.chat.bridge.LlamaNative and the GenerateCallback interface.
- If generation fails, inspect thread-local error messages surfaced through the last-error accessor.

iOS:
- Confirm native/ios/prebuilt/libbonsai-bridge.a exists and BonsaiNative.xcframework was created.
- Ensure the shared module’s iOS targets link the static archive and cinterop def points to native/bridge/bonsai_bridge.h.

```mermaid
flowchart TD
Start(["Build Trigger"]) --> Android{"Android?"}
Android --> |Yes| CMake["CMake builds bonsai-bridge + JNI"]
CMake --> Pack["Package libbonsai.so"]
Pack --> VerifyA["Verify JNI symbols and .so packaging"]
Android --> |No| IOS["Run iOS script"]
IOS --> BuildXCF["Build static libs + xcframework"]
BuildXCF --> LinkKMP["Link into Shared framework"]
LinkKMP --> VerifyIOS["Verify cinterop bindings and .a presence"]
VerifyA --> End(["Ready"])
VerifyIOS --> End
```

**Diagram sources**
- [shared/build.gradle.kts:66-92](file://shared/build.gradle.kts#L66-L92)
- [native/CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [native/jni/llama_jni.cpp:151-190](file://native/jni/llama_jni.cpp#L151-L190)
- [native/ios/build-llama-xcframework.sh:62-81](file://native/ios/build-llama-xcframework.sh#L62-L81)

**Section sources**
- [native/jni/llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [native/bridge/bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [native/bridge/bonsai_bridge.cpp:1-362](file://native/bridge/bonsai_bridge.cpp#L1-L362)

## Troubleshooting
Common issues and resolutions:

- Missing llama.cpp submodule:
  - Symptom: CMake reports missing submodule path.
  - Fix: Initialize submodules with git submodule update --init --recursive.

- CMake version mismatch:
  - Symptom: CMake errors due to unsupported features.
  - Fix: Use CMake 3.22.1 (bundled with Android SDK or install separately).

- Android build fails to find externalNativeBuild:
  - Cause: AGP 9 new DSL does not expose externalNativeBuild for Kotlin Multiplatform libraries yet.
  - Fix: Keep android.newDsl=false and android.builtInKotlin=false in gradle.properties.

- iOS build cannot find CMake or Xcode:
  - Symptom: Script fails during cmake invocation or xcodebuild.
  - Fix: Ensure Xcode command-line tools are installed and CMake 3.22.1 is on PATH.

- iOS linking errors for static library:
  - Symptom: Missing libbonsai-bridge.a or xcframework not found.
  - Fix: Re-run native/ios/build-llama-xcframework.sh and confirm outputs exist.

- Generation errors or empty responses:
  - Check thread-local last error from the native layer.
  - Validate prompt length vs context window and ensure model file exists on disk.

- Memory pressure and model reload:
  - On low memory, the engine unloads the model; it reloads lazily on next turn.

**Section sources**
- [native/CMakeLists.txt:11-17](file://native/CMakeLists.txt#L11-L17)
- [gradle.properties:15-22](file://gradle.properties#L15-L22)
- [native/ios/build-llama-xcframework.sh:1-81](file://native/ios/build-llama-xcframework.sh#L1-L81)
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt:85-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L85-L90)

## Conclusion
You now have the prerequisites, environment setup, and build commands for Android and iOS. The shared module centralizes logic while native code provides a stable C ABI over llama.cpp. On first launch, the app may auto-download a recommended model on unmetered networks. Use the verification steps to confirm the native bridge is properly built and linked. For fork upgrades, follow the two-stage gate described in the native pin documentation.