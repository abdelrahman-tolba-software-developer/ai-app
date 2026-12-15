# Root Build Configuration

<cite>
**Referenced Files in This Document**
- [build.gradle.kts](file://build.gradle.kts)
- [settings.gradle.kts](file://settings.gradle.kts)
- [gradle.properties](file://gradle.properties)
- [libs.versions.toml](file://gradle/libs.versions.toml)
- [androidApp/build.gradle.kts](file://androidApp/build.gradle.kts)
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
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
This document explains the root-level Gradle build configuration for Bonsai Chat. It focuses on how the root project configures a Kotlin Multiplatform Android application, organizes modules, and centralizes dependency versions through a version catalog. It also clarifies how the root configuration relates to individual module builds and provides practical guidance for extending the build with new top-level modules, global properties, and platform-specific variants.

## Project Structure
The repository is a multi-module Gradle project:
- `androidApp`: Android application shell using Compose and Kotlin/Android.
- `shared`: Kotlin Multiplatform library containing shared business logic, UI primitives, networking, and native interop bindings.
- `native`: Native code (C/C++), including JNI and iOS bridge artifacts consumed by `shared`.
- `gradle/libs.versions.toml`: Centralized version catalog for plugins and libraries.
- Root files: `settings.gradle.kts`, `build.gradle.kts`, and `gradle.properties` define the Gradle environment, plugin management, repositories, and included modules.

```mermaid
graph TB
A["Root settings.gradle.kts"] --> B["Module :androidApp"]
A --> C["Module :shared"]
C --> D["Native CMake + JNI<br/>native/CMakeLists.txt"]
C --> E["iOS static framework<br/>libbonsai-bridge.a"]
F["Version catalog<br/>gradle/libs.versions.toml"] --> B
F --> C
G["Global flags<br/>gradle.properties"] --> A
G --> B
G --> C
```

**Diagram sources**
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)

**Section sources**
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)

## Core Components
- Root plugin declarations: The root `build.gradle.kts` declares all plugins with `apply false` to avoid duplicate classloader loading across subprojects.
- Module inclusion: `settings.gradle.kts` includes `:shared` and `:androidApp`.
- Version catalog: `gradle/libs.versions.toml` defines versions, libraries, and plugins used across modules.
- Global build options: `gradle.properties` sets JVM arguments, caching, Android SDK-related flags, and AGP compatibility toggles.

Key responsibilities:
- Centralize plugin IDs and versions via the catalog.
- Keep the root build minimal; delegate actual configuration to modules.
- Provide consistent repositories and feature previews at the root level.

**Section sources**
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)

## Architecture Overview
At build time, Gradle resolves the root project’s settings, applies plugin management and repository rules, then configures each included module. The `shared` module targets both Android and iOS, linking against prebuilt native artifacts and exposing a cinterop binding. The `androidApp` module depends on `shared` and provides the Android entry point.

```mermaid
graph TB
subgraph "Gradle Root"
S["settings.gradle.kts"]
R["build.gradle.kts"]
P["gradle.properties"]
V["libs.versions.toml"]
end
subgraph "Modules"
A["androidApp/build.gradle.kts"]
SH["shared/build.gradle.kts"]
end
subgraph "Native"
N1["native/CMakeLists.txt"]
N2["native/ios/prebuilt/libbonsai-bridge.a"]
end
S --> A
S --> SH
R --> A
R --> SH
V --> A
V --> SH
P --> A
P --> SH
SH --> N1
SH --> N2
```

**Diagram sources**
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)

## Detailed Component Analysis

### Root Plugin Management: build.gradle.kts
- Declares Android Application, Android Library, Compose Multiplatform, Compose Compiler, Kotlin Multiplatform, Kotlin Android, and Kotlin Serialization plugins with `apply false`.
- Purpose: Ensure plugins are loaded once per project and applied explicitly in each module that needs them.

Practical implications:
- Modules must apply their own plugins using aliases from the version catalog.
- Avoids plugin duplication and classloader conflicts.

**Section sources**
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)

### Module Organization: settings.gradle.kts
- Sets the root project name and enables type-safe project accessors.
- Configures pluginManagement and dependencyResolutionManagement repositories for Google, Maven Central, and Gradle Plugin Portal.
- Includes modules `:shared` and `:androidApp`.

Notes:
- The iOS app directory exists but is not included as a Gradle module here; iOS integration is achieved via the static framework produced by `shared`.

**Section sources**
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)

### Global Build Properties: gradle.properties
- Enables AndroidX and sets Kotlin code style.
- Configures Kotlin/Native source info type and incremental compilation.
- Sets JVM heap and metaspace limits, enables Gradle build cache, and disables configuration cache.
- Disables transitive R class generation for Android.
- Adds AGP 9 compatibility flags to keep classic DSL usage required by the `shared` module’s CMake-based JNI build.

Build optimization flags:
- `-Xmx3g -XX:MaxMetaspaceSize=1g` for JVM memory.
- `org.gradle.caching=true` for task output reuse.
- `kotlin.incremental=true` for faster Kotlin/Native builds.

AGP compatibility:
- `android.builtInKotlin=false` and `android.newDsl=false` allow use of classic `externalNativeBuild { cmake }` in `shared`.

**Section sources**
- [gradle.properties:1-22](file://gradle.properties#L1-L22)

### Version Catalog: gradle/libs.versions.toml
- Centralizes versions for Kotlin, Compose Multiplatform, AGP, Android compile/target/min SDKs, Coroutines, Serialization, Ktor, Okio, Lifecycle, Activity Compose, and test libraries.
- Defines library coordinates grouped by functionality (coroutines, serialization, Ktor client, Compose, AndroidX).
- Declares plugin aliases for Android, Compose, Kotlin Multiplatform, and Kotlin Serialization.

Usage pattern:
- Modules reference versions via `libs.versions.*` and dependencies via `libs.<name>`.
- Plugins are applied via `alias(libs.plugins.<id>)`.

**Section sources**
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)

### Android Application Module: androidApp/build.gradle.kts
- Applies Kotlin Android, Android Application, and Compose Compiler plugins.
- Configures namespace, compile SDK, min/target SDK, versioning, packaging, Java/Kotlin target versions, and release build options.
- Depends on `projects.shared` and adds Android Compose and coroutines dependencies.

Important notes:
- Uses classic AGP DSL due to `android.newDsl=false` in `gradle.properties`.
- Release minification is disabled by default due to JNI and large data classes.

**Section sources**
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)

### Shared Multiplatform Module: shared/build.gradle.kts
- Applies Kotlin Multiplatform, Android Library, Compose Multiplatform, Compose Compiler, and Kotlin Serialization plugins.
- Targets Android and iOS (arm64 and simulator arm64).
- Produces a static iOS framework named `Shared` and links against `libbonsai-bridge.a`.
- Creates a cinterop binding for the native bridge header and def file.
- Declares common, Android, and iOS source set dependencies for Compose, coroutines, serialization, datetime, Okio, and Ktor clients.
- Configures Android compile SDK, min SDK, ABI filters, and CMake path/version for JNI bridge building.

```mermaid
flowchart TD
Start(["Configure shared module"]) --> Targets["Define targets:<br/>Android + iOS (arm64, sim arm64)"]
Targets --> Framework["Create static iOS framework 'Shared'"]
Framework --> Link["Link libbonsai-bridge.a"]
Targets --> CInterop["Create cinterop 'bonsai'<br/>from bonsai.def"]
CInterop --> Headers["Include native/bridge headers"]
Targets --> SourceSets["Configure source sets:<br/>commonMain, androidMain, iosMain"]
SourceSets --> Deps["Apply dependencies from libs.versions.toml"]
Deps --> AndroidDSL["Use classic AGP DSL<br/>externalNativeBuild CMake"]
AndroidDSL --> End(["Build outputs ready"])
```

**Diagram sources**
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)

**Section sources**
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)

## Dependency Analysis
The root configuration establishes a clean separation between plugin management, repositories, and module definitions. The version catalog acts as the single source of truth for versions and plugin IDs. Modules consume dependencies through type-safe accessors.

```mermaid
graph LR
V["libs.versions.toml"] --> A["androidApp/build.gradle.kts"]
V --> S["shared/build.gradle.kts"]
R["build.gradle.kts"] --> A
R --> S
P["gradle.properties"] --> A
P --> S
ST["settings.gradle.kts"] --> A
ST --> S
```

**Diagram sources**
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [androidApp/build.gradle.kts:1-60](file://androidApp/build.gradle.kts#L1-L60)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)

**Section sources**
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)

## Performance Considerations
- Increase JVM memory for long builds by adjusting `org.gradle.jvmargs` in `gradle.properties`.
- Enable or tune Gradle build cache (`org.gradle.caching`) to reuse task outputs across runs.
- Keep Kotlin incremental compilation enabled for faster Kotlin/Native builds.
- Disable configuration cache only if necessary; it can speed up repeated builds when compatible with your setup.
- For Android, consider enabling R8/proguard selectively after validating JNI stability.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions tied to root configuration:

- Duplicate plugin errors:
  - Ensure plugins are declared with `apply false` in the root and applied explicitly in modules.
  - Verify plugin IDs match those defined in the version catalog.

- Missing repositories:
  - Confirm `pluginManagement` and `dependencyResolutionManagement` include Google, Maven Central, and Gradle Plugin Portal where needed.

- AGP 9 DSL incompatibility:
  - If you see errors related to `externalNativeBuild { cmake }`, ensure `android.newDsl=false` and `android.builtInKotlin=false` are present in `gradle.properties`.

- iOS framework linking failures:
  - Verify `libbonsai-bridge.a` exists under `native/ios/prebuilt` and that the linker option points to the correct path.

- CMake/JNI build issues:
  - Check ABI filters and CMake version in `shared/build.gradle.kts`.
  - Ensure `native/CMakeLists.txt` is reachable and valid.

**Section sources**
- [build.gradle.kts:1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)

## Conclusion
The root build configuration for Bonsai Chat follows a minimal, centralized approach:
- Root `build.gradle.kts` avoids duplicating plugins across modules.
- `settings.gradle.kts` defines modules and repositories.
- `gradle.properties` sets global JVM, Kotlin, and Android build behavior.
- `gradle/libs.versions.toml` centralizes versions and plugin IDs.
Modules like `androidApp` and `shared` consume these configurations to produce platform-specific outputs while sharing core logic and dependencies.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### How to Add a New Top-Level Module
Steps:
- Create a new directory for the module (e.g., `featureX`).
- Add a `build.gradle.kts` inside the new directory.
- Include the module in `settings.gradle.kts` using an `include(":featureX")` statement.
- Apply plugins via `alias(libs.plugins.<id>)` and declare dependencies using `libs.<name>` from the version catalog.
- Reference other modules via `projects.<module>` type-safe accessors.

Example references:
- Module inclusion pattern: [settings.gradle.kts:31-33](file://settings.gradle.kts#L31-L33)
- Type-safe project accessor usage: [androidApp/build.gradle.kts:55](file://androidApp/build.gradle.kts#L55)

**Section sources**
- [settings.gradle.kts:31-33](file://settings.gradle.kts#L31-L33)
- [androidApp/build.gradle.kts:55](file://androidApp/build.gradle.kts#L55)

### How to Configure Global Build Properties
Guidance:
- Adjust JVM arguments in `gradle.properties` for performance tuning.
- Toggle AndroidX, Kotlin/Native, and AGP compatibility flags as needed.
- Use `org.gradle.caching` and `kotlin.incremental` to improve build times.

Reference:
- Global flags and AGP compatibility: [gradle.properties:1-22](file://gradle.properties#L1-L22)

**Section sources**
- [gradle.properties:1-22](file://gradle.properties#L1-L22)

### Managing Build Variants Across Platforms
Android:
- Define `buildTypes` and `defaultConfig` in `androidApp/build.gradle.kts`.
- Control minify and packaging options per variant.

iOS:
- Produce a static framework in `shared/build.gradle.kts` for iOS targets.
- Link prebuilt native libraries and configure cinterop bindings.

References:
- Android build types and packaging: [androidApp/build.gradle.kts:27-40](file://androidApp/build.gradle.kts#L27-L40)
- iOS framework creation and cinterop: [shared/build.gradle.kts:18-36](file://shared/build.gradle.kts#L18-L36)

**Section sources**
- [androidApp/build.gradle.kts:27-40](file://androidApp/build.gradle.kts#L27-L40)
- [shared/build.gradle.kts:18-36](file://shared/build.gradle.kts#L18-L36)