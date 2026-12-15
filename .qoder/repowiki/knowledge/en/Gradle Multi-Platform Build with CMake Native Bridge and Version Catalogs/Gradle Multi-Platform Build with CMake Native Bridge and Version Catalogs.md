---
kind: build_system
name: Gradle Multi-Platform Build with CMake Native Bridge and Version Catalogs
category: build_system
scope:
    - '**'
source_files:
    - settings.gradle.kts
    - build.gradle.kts
    - gradle.properties
    - gradle/libs.versions.toml
    - androidApp/build.gradle.kts
    - shared/build.gradle.kts
    - native/CMakeLists.txt
    - native/ios/build-llama-xcframework.sh
    - native/PIN.md
---

## Overview

The project is a Gradle multi-module Kotlin Multiplatform build that produces an Android app (`androidApp`) and a shared Compose core (`shared`), plus a native llama.cpp bridge built via CMake for both Android (JNI) and iOS (static archive + xcframework). All dependency versions and plugin IDs are centralized in the Gradle version catalog at `gradle/libs.versions.toml`, and plugins are declared once at the root `build.gradle.kts` using `apply false` to avoid duplicate classloader loading.

## Key Files

- `settings.gradle.kts` — declares root project name `bonsai-chat`, enables `TYPESAFE_PROJECT_ACCESSORS`, configures `pluginManagement` and `dependencyResolutionManagement` repositories (Google, Maven Central), and includes `:shared` and `:androidApp` modules.
- `build.gradle.kts` (root) — applies all plugins with `apply false` so each subproject applies only what it needs; avoids duplicate plugin classloader loading.
- `gradle.properties` — Kotlin/Native settings (`kotlin.native.binary.sourceInfoType=libdwarf`, `kotlin.incremental=true`), JVM args (`-Xmx3g -XX:MaxMetaspaceSize=1g`), Gradle cache enabled, configuration cache disabled, AndroidX flags, and AGP 9 compatibility shims (`android.builtInKotlin=false`, `android.newDsl=false`).
- `gradle/libs.versions.toml` — single source of truth for versions (`kotlin = 2.4.20`, `compose-multiplatform = 1.13.0`, `agp = 9.5.3`, `compileSdk = 37`, `minSdk = 26`, `targetSdk = 36`, coroutines/serialization/ktor/okio/lifecycle/activityCompose versions) and all `[libraries]` and `[plugins]` entries used across modules.
- `androidApp/build.gradle.kts` — thin `com.android.application` module with `namespace = com.bonsai.chat`, `versionCode = 1`, `versionName = "0.1.0"`, Java 17 target, R8 disabled in release (commented as TBD), JNI libs packaging with `useLegacyPackaging = false`, depends on `projects.shared`.
- `shared/build.gradle.kts` — Kotlin Multiplatform module applying `kotlinMultiplatform`, `androidLibrary`, `composeMultiplatform`, `composeCompiler`, `kotlinSerialization`. Declares `androidTarget` (JVM 17), two iOS targets (`iosArm64`, `iosSimulatorArm64`) producing a static framework named `Shared` linked against `native/ios/prebuilt/libbonsai-bridge.a`, and a cinterop definition `src/nativeInterop/cinterop/bonsai.def` exposing `com.bonsai.chat.cinterop`. Android side uses classic `externalNativeBuild { cmake }` with `-DANDROID_STL=c++_static`, `-DBONSAI_ANDROID=ON`, ABI filters `arm64-v8a` and `x86_64`, CMake path `native/CMakeLists.txt` version `3.22.1`. Source sets: `commonMain` (Compose runtime/foundation/ui/material3/resources, coroutines-core, kotlinx-serialization-json, kotlinx-datetime, okio, ktor-client-core), `commonTest` (kotlin-test, coroutines-test, okio-fakefilesystem), `androidMain` (ktor-client-okhttp, coroutines-android), `iosMain` (ktor-client-darwin).
- `native/CMakeLists.txt` — single source of truth for the native build. Requires `cmake_minimum_required(VERSION 3.22.1)`, expects `llama.cpp` submodule at `native/llama.cpp` (fails fast if missing). Disables unused llama/ggml features (`LLAMA_BUILD=OFF`, `LLAMA_CURL=OFF`, `LLAMA_BUILD_TESTS=OFF`, `LLAMA_BUILD_EXAMPLES=OFF`, `LLAMA_BUILD_SERVER=OFF`, `GGML_OPENMP=OFF`, `GGML_LLAMAFILE=ON`). Builds `bonsai-bridge` static library linking `llama`, then conditionally builds `bonsai` SHARED JNI library on Android linking `log` with `-fvisibility=hidden`.
- `native/ios/build-llama-xcframework.sh` — builds device arm64 + simulator x86_64 slices of llama.cpp (Metal backend) + bonsai-bridge into `native/ios/prebuilt/libbonsai-bridge.a` and `native/ios/BonsaiNative.xcframework`. Uses env vars `BONSAI_IOS_ARCHS` (default `arm64 os-x86_64-sim`) and `BONSAI_IOS_MIN` (default `16.0`). Reuses the same CMake variables as the Android build.
- `native/PIN.md` — documents the pinned stock llama.cpp commit `557d16642f31c0de2a1781b6b5a2d9ab403e83c3` (mainline-compatible with `Ternary-Bonsai-2-*-Q2_0.gguf`) and the gated PrismML fork upgrade path requiring a stock smoke test before flipping `ModelCatalog.quantFor` to PQ2_0.

## Architecture and Conventions

- **Version catalog first**: Every dependency version lives in `gradle/libs.versions.toml`; modules reference them via `libs.versions.*` accessors. The root `build.gradle.kts` applies plugins with `apply false` and submodules use `alias(libs.plugins.*)`.
- **Thin Android shell**: `androidApp` is deliberately minimal (no KMP source set) because AGP 9 refuses combining `com.android.application` with `org.jetbrains.kotlin.multiplatform` in the same module.
- **AGP 9 compatibility shim**: `gradle.properties` sets `android.builtInKotlin=false` and `android.newDsl=false` to keep the classic `com.android.library` DSL, which is required because `externalNativeBuild { cmake }` is not yet exposed by `com.android.kotlin.multiplatform.library`.
- **CMake as native build entry point**: Both Android and iOS native builds funnel through `native/CMakeLists.txt`; the iOS script reuses the same variables, making the CMake file the single source of truth for llama.cpp feature toggles.
- **iOS prebuilt artifact contract**: The Kotlin/Native iOS targets link directly against `native/ios/prebuilt/libbonsai-bridge.a` produced by `build-llama-xcframework.sh`; the xcframework is consumed by the standalone `iosApp` Xcode project.
- **Source-set separation**: Shared code under `commonMain`, platform-specific `actual`s under `androidMain` / `iosMain`, tests under `commonTest`, and native interop headers under `src/nativeInterop/cinterop`.
- **Static linking for iOS**: The `Shared` framework is built `isStatic = true` and links the prebuilt `libbonsai-bridge.a` via `-force_load` linker option.

## Conventions and Constraints

- Kotlin must be `>=` the compiler that produced Compose Multiplatform's iOS klibs; CMP 1.13.0 ships abi_version 2.4.0 (built with 2.4.20), and Kotlin/Native 2.3.x refuses those klibs — hence `kotlin = 2.4.20` is pinned in the catalog.
- AGP 9 requires Android platform `37.1+` installed via `sdkmanager "platforms;android-37.2"`; `compileSdk = 37` and `compileSdkMinor = 2` reflect this split.
- Release builds disable minification (`isMinifyEnabled = false`) with a comment noting R8 config is TBD due to the llama JNI and large data classes.
- The llama.cpp submodule is mandatory: `native/CMakeLists.txt` fails with `FATAL_ERROR` instructing `git submodule update --init --recursive` if `native/llama.cpp/CMakeLists.txt` is absent.
- The native build pins llama.cpp to `ggml-org/llama.cpp` commit `557d16642f31c0de2a1781b6b5a2d9ab403e83c3` (documented in `native/PIN.md`); upgrading to the PrismML fork requires a stock-path smoke test to pass, then a fork build + same smoke test on both platforms before switching `ModelCatalog.quantFor` to PQ2_0.
- Android ABI filters are restricted to `arm64-v8a` and `x86_64` in `shared/build.gradle.kts`.
- iOS deployment target defaults to `16.0` via `BONSAI_IOS_MIN`, and default archs are `arm64 os-x86_64-sim` via `BONSAI_IOS_ARCHS`.