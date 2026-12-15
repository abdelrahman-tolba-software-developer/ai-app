---
kind: configuration_system
name: Gradle Version Catalogs and Build-Time Configuration
category: configuration_system
scope:
    - '**'
source_files:
    - gradle/libs.versions.toml
    - gradle.properties
    - settings.gradle.kts
    - build.gradle.kts
    - shared/build.gradle.kts
    - androidApp/build.gradle.kts
---

## What system/approach is used

This repository has **no runtime application configuration framework** (no `.env`, no `application.properties`, no YAML/JSON config loader, no feature-flag library). Runtime state is persisted as plain JSON files on disk (`settings.json`, `download.state.json`, per-conversation `.json` files under a models directory) via `kotlinx.serialization`. The only centralized configuration surface is at **build time**, managed entirely through Gradle:

- **Gradle version catalog** (`gradle/libs.versions.toml`) — single source of truth for all dependency versions and plugin aliases.
- **`gradle.properties`** — global JVM, Kotlin/Native, Android AGP compatibility flags.
- **Per-module `build.gradle.kts`** — module-level build configuration (compile SDK, ABI filters, CMake args, packaging).
- **`settings.gradle.kts`** — root project name, plugin management repositories, dependency resolution repositories, and included modules.

## Key files and packages

| File | Role |
|------|------|
| `gradle/libs.versions.toml` | Centralized `[versions]`, `[libraries]`, `[plugins]` blocks; every module references versions via `libs.versions.*` or `alias(libs.plugins.*)` |
| `gradle.properties` | Global Gradle/Kotlin/Android flags (JVM args, caching, AGP 9 classic DSL switches) |
| `settings.gradle.kts` | Root project name `bonsai-chat`, `enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")`, plugin & repo management, includes `:shared` and `:androidApp` |
| `build.gradle.kts` (root) | Declares plugins with `apply false` so they are not loaded twice in subprojects |
| `shared/build.gradle.kts` | KMP targets (`iosArm64`, `iosSimulatorArm64`), static framework linking against prebuilt `libbonsai-bridge.a`, cinterop `bonsai.def`, CMake JNI bridge, Android compile/min/target SDK from catalog |
| `androidApp/build.gradle.kts` | Application ID, minSdk/targetSdk/versionCode/versionName, Java 17 target, R8 disabled for release |

## Architecture and conventions

- **Version pinning lives in one place.** All third-party versions (Kotlin `2.4.20`, Compose Multiplatform `1.13.0`, AGP `9.5.3`, Ktor `3.6.2`, Coroutines `1.10.2`, etc.) are declared in `gradle/libs.versions.toml` and consumed exclusively via type-safe accessors (`libs.versions.android.compileSdk`, `libs.plugins.kotlinMultiplatform`). No module hard-codes a version string.
- **Plugin aliases over direct IDs.** Every plugin is declared in the catalog's `[plugins]` block and applied via `alias(libs.plugins.<name>)`. The root `build.gradle.kts` applies them with `apply false` to avoid duplicate classloader loading.
- **Repository layout is centralized.** `settings.gradle.kts` declares both `pluginManagement.repositories` and `dependencyResolutionManagement.repositories`, restricting Google Maven to `androidx`, `com.android`, and `com.google` groups via `mavenContent { includeGroupAndSubgroups(...) }`; `mavenCentral()` is the fallback.
- **AGP 9 classic DSL is forced by convention.** `gradle.properties` sets `android.builtInKotlin=false` and `android.newDsl=false` because `:shared` needs `externalNativeBuild { cmake }`, which AGP 9's `com.android.kotlin.multiplatform.library` does not yet expose. This is documented inline in both `gradle.properties` and `shared/build.gradle.kts`.
- **CMake path is resolved relative to root.** `shared/build.gradle.kts` uses `path = rootProject.file("native/CMakeLists.txt")` and `version = "3.22.1"`, and passes `-DBONSAI_ANDROID=ON` plus `-DANDROID_STL=c++_static` as CMake arguments.
- **iOS static framework links a vendored prebuilt archive.** The iOS targets link `-force_load ${rootProject.projectDir}/native/ios/prebuilt/libbonsai-bridge.a` and declare a cinterop binding to `src/nativeInterop/cinterop/bonsai.def` with `includeDirs(rootProject.file("native/bridge"))`.
- **No runtime config loading code exists.** A grep across `*.kt` finds no `System.getenv`, `BuildConfig`, `resValue`, `buildConfigField`, or properties-file loader. The only JSON handling is `kotlinx.serialization.json.Json` used for data persistence (`AppSettings.settings.json`, `ModelDownloader.download.state.json`, conversation files).

## Conventions and constraints

- Versions and plugins are defined only in `gradle/libs.versions.toml`; modules reference them via `libs.versions.*` / `alias(libs.plugins.*)` — observed consistently in `shared/build.gradle.kts` and `androidApp/build.gradle.kts`.
- `settings.gradle.kts` is the sole place where `:shared` and `:androidApp` are registered via `include(...)`; adding a new module requires editing this file.
- `gradle.properties` is the single location for JVM/AGP/Kotlin/Native flags; comments document why `android.builtInKotlin=false` and `android.newDsl=false` are set (AGP 9 + CMake constraint).
- Compile SDK values are read from the catalog (`libs.versions.android.compileSdk.get().toInt()`) rather than hard-coded, and the minor SDK split (`compileSdkMinor`) is required by AGP 9.
- Release builds explicitly disable minification (`isMinifyEnabled = false`) with an inline comment noting llama JNI + large data classes as the reason.
- The native bridge is treated as a vendored artifact: its SHA256 sums are fetched via `native/tools/fetch-sha256sums.sh` and pinned per `native/PIN.md` (stock ggml-org/llama.cpp commit `557d16642f31c0de2a1781b6b5a2d9ab403e83c3`); this is build-time pinning, not runtime configuration.