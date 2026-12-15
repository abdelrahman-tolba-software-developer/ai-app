# Configuration and Settings

<cite>
**Referenced Files in This Document**
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [CMakeLists.txt](file://native/CMakeLists.txt)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [build.gradle.kts (root)](file://build.gradle.kts)
- [settings.gradle.kts](file://settings.gradle.kts)
- [gradle.properties](file://gradle.properties)
- [build.gradle.kts (androidApp)](file://androidApp/build.gradle.kts)
- [build.gradle.kts (shared)](file://shared/build.gradle.kts)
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
This document explains how Bonsai Chat manages configuration and settings, including the application settings schema, persistence, runtime updates, build configuration, and native CMake setup. It also provides guidance for extending the schema, adding build variants, configuring platform-specific optimizations, validating settings, handling defaults, and migrating settings across versions.

## Project Structure
Configuration and settings span two layers:
- Application settings: a Kotlin Multiplatform data model with JSON serialization and file-based persistence via Okio FileSystem.
- Build configuration: Gradle modules for Android and shared code, plus a single CMake entry point that builds the native bridge and links llama.cpp.

```mermaid
graph TB
subgraph "Gradle"
root["Root build.gradle.kts"]
settings["settings.gradle.kts"]
props["gradle.properties"]
androidApp["androidApp/build.gradle.kts"]
shared["shared/build.gradle.kts"]
end
subgraph "Kotlin Multiplatform"
appSettings["AppSettings + SettingsStore"]
reasoning["ReasoningLevel"]
catalog["ModelCatalog"]
graph["AppGraph"]
vm["ChatViewModel"]
end
subgraph "Native"
cmake["native/CMakeLists.txt"]
bridge["native/bridge/bonsai_bridge.h"]
end
root --> settings
root --> androidApp
root --> shared
settings --> androidApp
settings --> shared
props --> shared
props --> androidApp
shared --> appSettings
appSettings --> reasoning
appSettings --> catalog
graph --> appSettings
vm --> appSettings
shared --> cmake
cmake --> bridge
```

**Diagram sources**
- [build.gradle.kts (root):1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [build.gradle.kts (androidApp):1-60](file://androidApp/build.gradle.kts#L1-L60)
- [build.gradle.kts (shared):1-93](file://shared/build.gradle.kts#L1-L93)
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)

**Section sources**
- [build.gradle.kts (root):1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [build.gradle.kts (androidApp):1-60](file://androidApp/build.gradle.kts#L1-L60)
- [build.gradle.kts (shared):1-93](file://shared/build.gradle.kts#L1-L93)

## Core Components
- AppSettings schema: defines active model, reasoning level, web search toggle, display preferences, and first-launch flag. Includes convenience accessors to resolve typed values from string fields.
- SettingsStore: persists AppSettings to a JSON file under a configurable root directory using Okio FileSystem. Provides load/save with robust error handling and default fallbacks.
- ReasoningLevel: enumerates supported reasoning levels referenced by AppSettings.
- ModelCatalog: centralizes model metadata and quantization selection used by AppSettings.
- AppGraph: wires SettingsStore into the DI graph and exposes read/update helpers.
- ChatViewModel: consumes AppSettings at runtime and triggers updates through SettingsStore.

Key responsibilities:
- Schema definition and type-safe accessors live in AppSettings.
- Persistence and migration-friendly loading live in SettingsStore.
- Build-time flags and native linkage are configured in Gradle and CMake.

**Section sources**
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)

## Architecture Overview
The settings architecture separates concerns between schema, persistence, and consumption:
- Schema: AppSettings is serializable and includes derived properties for typed access.
- Persistence: SettingsStore reads/writes a JSON file; unknown keys are ignored to support forward compatibility.
- Runtime: AppGraph exposes load/update functions; ChatViewModel uses them to reflect changes without restarting.

```mermaid
classDiagram
class AppSettings {
+String activeModelId
+String reasoningLevel
+Boolean webSearchEnabled
+Boolean showLargeModels
+Boolean firstLaunchDone
+BonsaiModelId activeModel()
+ReasoningLevel reasoning()
}
class SettingsStore {
-FileSystem fs
-String rootDir
+load() AppSettings
+save(settings) void
}
class ReasoningLevel
class BonsaiModelId
class AppGraph {
+settings() AppSettings
+updateSettings(next) void
}
class ChatViewModel {
-SettingsStore store
-AppSettings settings
}
AppSettings --> ReasoningLevel : "uses"
AppSettings --> BonsaiModelId : "uses"
SettingsStore --> AppSettings : "serializes/deserializes"
AppGraph --> SettingsStore : "wires"
ChatViewModel --> SettingsStore : "reads/writes"
```

**Diagram sources**
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)

## Detailed Component Analysis

### Application Settings Schema
- Fields:
  - activeModelId: string identifier of the selected model; resolved to a typed model enum via an accessor.
  - reasoningLevel: string representation of a reasoning level; resolved to a typed enum via an accessor.
  - webSearchEnabled: boolean toggle for enabling web search features.
  - showLargeModels: boolean display preference to include large models in listings.
  - firstLaunchDone: boolean flag indicating whether onboarding has completed.
- Derived accessors:
  - activeModel returns a typed model ID or a safe default when resolution fails.
  - reasoning returns a typed reasoning level or a safe default when resolution fails.

Validation and defaults:
- Unknown JSON keys are ignored during deserialization to ensure forward compatibility.
- Deserialization errors fall back to default AppSettings values.
- Accessors provide safe defaults when underlying strings do not match known enums.

Extending the schema:
- Add new fields with sensible defaults to AppSettings.
- If a field must be typed, add corresponding entries to the related enum (e.g., ReasoningLevel) and expose a typed accessor.
- Because unknown keys are ignored, adding fields is backward compatible with existing persisted files.

Migration strategy:
- Use defaults for missing fields.
- For breaking changes, introduce a versioned migration path in SettingsStore.load() if needed, while keeping ignoreUnknownKeys enabled.

**Section sources**
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)

### Settings Store Implementation and Persistence
Responsibilities:
- Load: attempts to read settings.json from the configured root directory; returns defaults if the file does not exist or parsing fails.
- Save: creates directories as needed and writes a pretty-printed JSON file.

Runtime configuration changes:
- Callers update AppSettings and persist via save(). Consumers re-read via load() or observe updated values through the DI layer.

Error handling:
- All I/O and parsing failures are caught and result in default settings, ensuring the app remains usable even with corrupted or incompatible settings files.

Persistence details:
- Uses Okio FileSystem for cross-platform file operations.
- JSON configuration ignores unknown keys to tolerate future schema additions.

```mermaid
flowchart TD
Start(["Load Settings"]) --> CheckFile{"settings.json exists?"}
CheckFile --> |Yes| Read["Read file content"]
Read --> Parse["Parse JSON to AppSettings"]
Parse --> ParseOk{"Parse success?"}
ParseOk --> |Yes| ReturnParsed["Return parsed AppSettings"]
ParseOk --> |No| ReturnDefaults["Return default AppSettings"]
CheckFile --> |No| ReturnDefaults
ReturnParsed --> End(["Done"])
ReturnDefaults --> End
```

**Diagram sources**
- [AppSettings.kt:22-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L22-L44)

**Section sources**
- [AppSettings.kt:22-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L22-L44)

### Runtime Wiring and Consumption
- AppGraph wires SettingsStore with a concrete FileSystem and root directory, exposing convenient methods to read and update settings.
- ChatViewModel holds a reference to SettingsStore and loads current settings at startup; it can trigger updates through the exposed API.

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant VM as "ChatViewModel"
participant Graph as "AppGraph"
participant Store as "SettingsStore"
participant FS as "FileSystem"
UI->>VM : Request settings
VM->>Store : load()
Store->>FS : read("settings.json")
FS-->>Store : bytes
Store-->>VM : AppSettings
VM-->>UI : AppSettings
UI->>VM : Update setting
VM->>Store : save(AppSettings)
Store->>FS : write("settings.json")
FS-->>Store : ok
Store-->>VM : done
```

**Diagram sources**
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [AppSettings.kt:22-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L22-L44)

**Section sources**
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)

### Build Configuration System (Gradle)
Root and project management:
- Root build script applies plugins with apply false to avoid duplicate loading in subprojects.
- settings.gradle.kts configures plugin repositories, dependency repositories, and includes modules.

Android module:
- androidApp/build.gradle.kts sets compile/target SDKs, application id, versioning, packaging options, Java/Kotlin targets, and depends on the shared module.

Shared module:
- shared/build.gradle.kts configures Kotlin Multiplatform targets (Android, iOS), Compose dependencies, serialization, coroutines, Ktor clients per platform, and externalNativeBuild for CMake.
- Android ABI filters and CMake arguments are defined here, including static STL and a platform define.

Gradle properties:
- gradle.properties sets JVM args, caching, Kotlin/Native source info, and AGP compatibility flags required for the classic DSL pairing used by the shared module’s JNI build.

Version management:
- Version catalogs (libs.versions.toml) drive SDK versions and library versions referenced by modules.

Adding a new build variant:
- Introduce a new buildType or productFlavor in the relevant module’s build.gradle.kts.
- Propagate any native-related flags through externalNativeBuild or environment variables consumed by CMake.

Platform-specific optimizations:
- Adjust compileOptions, jvmTarget, and linkerOpts per target as needed.
- For iOS, ensure prebuilt libraries are linked via linkerOpts in the framework configuration.

**Section sources**
- [build.gradle.kts (root):1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [build.gradle.kts (androidApp):1-60](file://androidApp/build.gradle.kts#L1-L60)
- [build.gradle.kts (shared):1-93](file://shared/build.gradle.kts#L1-L93)

### Native Build Configuration (CMake)
Single source of truth:
- native/CMakeLists.txt defines the minimum CMake version, project name, and checks for the llama.cpp submodule presence.

Feature toggles:
- Disables unnecessary llama.cpp components (tests, examples, server, OpenMP).
- Enables GGML backend features required by the app.

Targets:
- bonsai-bridge: static library wrapping the bridge implementation and linking against llama.
- Android-only shared library: JNI wrapper linking the bridge and Android logging.

Compiler and linking:
- Sets C++ standard to 17.
- Adds include paths for bridge and llama headers.
- Applies visibility hiding for Android shared library.

Platform detection:
- Conditional blocks enable Android-specific targets and options.

Fork upgrade path:
- The comment indicates swapping the llama.cpp submodule pointer to the PrismML fork requires only a rebuild; no changes to this file or the bridge are necessary.

```mermaid
flowchart TD
A["CMake configure"] --> B{"llama.cpp present?"}
B --> |No| E["Fail with message"]
B --> |Yes| C["Set feature flags"]
C --> D["add_subdirectory(llama.cpp)"]
D --> F["Create bonsai-bridge (static)"]
F --> G{"ANDROID?"}
G --> |Yes| H["Create bonsai (JNI shared)"]
G --> |No| I["Skip JNI target"]
H --> J["Link llama + log"]
I --> K["End"]
J --> K
```

**Diagram sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

**Section sources**
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

### Native Bridge Contract
- bonsai_bridge.h defines the stable C ABI between Kotlin and native code.
- It declares generation parameters, batch callback, model load/unload, template application, synchronous generation, cancellation, and last-error accessors.
- The contract ensures that switching from stock llama.cpp to the PrismML fork is a rebuild-only change because both expose the same public C API.

**Section sources**
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [PIN.md:1-11](file://native/PIN.md#L1-L11)

## Dependency Analysis
High-level dependencies:
- Gradle root orchestrates plugin application and repository configuration.
- settings.gradle.kts includes modules and enables type-safe project accessors.
- gradle.properties tunes JVM, Kotlin/Native, and AGP behavior.
- androidApp depends on shared and Android Compose/runtime libs.
- shared depends on Kotlin Multiplatform targets, Compose, serialization, coroutines, Ktor clients, and Okio; it also drives CMake for native building.
- CMake builds the native bridge and links llama.cpp; Android JNI target links the bridge and system log.

```mermaid
graph LR
Root["Root build.gradle.kts"] --> Settings["settings.gradle.kts"]
Root --> Props["gradle.properties"]
Root --> AndroidApp["androidApp/build.gradle.kts"]
Root --> Shared["shared/build.gradle.kts"]
Shared --> CMake["native/CMakeLists.txt"]
CMake --> Bridge["bonsai_bridge.h"]
Shared --> AppSettings["AppSettings.kt"]
AppSettings --> Reasoning["ReasoningLevel.kt"]
AppSettings --> Catalog["ModelCatalog.kt"]
AndroidApp --> Shared
```

**Diagram sources**
- [build.gradle.kts (root):1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [build.gradle.kts (androidApp):1-60](file://androidApp/build.gradle.kts#L1-L60)
- [build.gradle.kts (shared):1-93](file://shared/build.gradle.kts#L1-L93)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)
- [bonsai_bridge.h:1-63](file://native/bridge/bonsai_bridge.h#L1-L63)
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)

**Section sources**
- [build.gradle.kts (root):1-12](file://build.gradle.kts#L1-L12)
- [settings.gradle.kts:1-33](file://settings.gradle.kts#L1-L33)
- [gradle.properties:1-22](file://gradle.properties#L1-L22)
- [build.gradle.kts (androidApp):1-60](file://androidApp/build.gradle.kts#L1-L60)
- [build.gradle.kts (shared):1-93](file://shared/build.gradle.kts#L1-L93)
- [CMakeLists.txt:1-45](file://native/CMakeLists.txt#L1-L45)

## Performance Considerations
- Settings persistence uses lightweight JSON serialization and file I/O; keep settings small to minimize disk overhead.
- IgnoreUnknownKeys prevents parse failures on schema evolution, avoiding expensive recovery paths.
- CMake disables unnecessary llama.cpp features to reduce binary size and build time.
- Android ABI filters limit native artifacts to targeted architectures, reducing APK size.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Missing llama.cpp submodule: CMake will fail early with a clear message; initialize submodules before building.
- Corrupted or incompatible settings.json: SettingsStore falls back to defaults; verify file integrity and remove or repair the file if needed.
- AGP DSL incompatibility: Ensure gradle.properties flags are set to use the classic LibraryExtension DSL so externalNativeBuild works.
- iOS linking: Confirm prebuilt static libraries exist and are referenced via linkerOpts in the shared module’s iOS target configuration.

**Section sources**
- [CMakeLists.txt:13-17](file://native/CMakeLists.txt#L13-L17)
- [AppSettings.kt:27-42](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L27-L42)
- [gradle.properties:15-22](file://gradle.properties#L15-L22)
- [build.gradle.kts (shared):21-36](file://shared/build.gradle.kts#L21-L36)

## Conclusion
Bonsai Chat’s configuration system cleanly separates schema, persistence, and consumption. AppSettings defines a compact, extensible schema with safe accessors; SettingsStore provides resilient JSON persistence with forward-compatible parsing. Gradle and CMake together manage multiplatform builds, native linkage, and platform-specific flags. The stable C bridge isolates Kotlin from upstream changes, enabling straightforward upgrades of the native engine.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Extending the Settings Schema
- Add new fields to AppSettings with appropriate defaults.
- If a field should be typed, extend the corresponding enum (e.g., ReasoningLevel) and expose a typed accessor.
- Keep ignoreUnknownKeys enabled to maintain backward compatibility.

**Section sources**
- [AppSettings.kt:10-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L20)
- [AppSettings.kt:22-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L22-L44)

### Adding New Build Variants
- Define a new buildType or productFlavor in the relevant module’s build.gradle.kts.
- Propagate native-related flags via externalNativeBuild arguments or environment variables consumed by CMake.
- For iOS, adjust linkerOpts and cinterop definitions as needed.

**Section sources**
- [build.gradle.kts (androidApp):27-31](file://androidApp/build.gradle.kts#L27-L31)
- [build.gradle.kts (shared):76-91](file://shared/build.gradle.kts#L76-L91)

### Configuring Platform-Specific Optimizations
- Android: tune compileOptions, jvmTarget, and ABI filters.
- iOS: ensure static libraries are force-loaded and cinterop points to the correct headers.
- CMake: disable unused features and set compiler standards to balance performance and portability.

**Section sources**
- [build.gradle.kts (androidApp):42-46](file://androidApp/build.gradle.kts#L42-L46)
- [build.gradle.kts (shared):21-36](file://shared/build.gradle.kts#L21-L36)
- [CMakeLists.txt:19-44](file://native/CMakeLists.txt#L19-L44)

### Configuration Validation, Defaults, and Migration Strategies
- Validation: rely on typed accessors to return safe defaults when underlying strings do not match known enums.
- Defaults: all fields have sensible defaults; deserialization errors revert to defaults.
- Migration: add new fields with defaults; for breaking changes, implement explicit migration logic in SettingsStore.load() while preserving ignoreUnknownKeys.

**Section sources**
- [AppSettings.kt:10-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L20)
- [AppSettings.kt:27-42](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L27-L42)