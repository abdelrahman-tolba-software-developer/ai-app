---
kind: dependency_management
name: Gradle Version Catalogs and Multi-Module Dependency Management
category: dependency_management
scope:
    - '**'
source_files:
    - gradle/libs.versions.toml
    - settings.gradle.kts
    - build.gradle.kts
    - shared/build.gradle.kts
    - androidApp/build.gradle.kts
    - gradle.properties
---

## System / Approach

The project uses **Gradle with Kotlin DSL** (`build.gradle.kts`) for a multi-module build, and manages all third-party library versions through a **single version catalog** at `gradle/libs.versions.toml`. Plugins are declared via plugin aliases in the same catalog and applied centrally from the root `build.gradle.kts` using `apply false`, then re-applied per module with `alias(libs.plugins.*)`. The Android Gradle Plugin (AGP) is used alongside Kotlin Multiplatform to compile a shared Compose UI into an iOS framework and an Android app.

## Key Files

- `gradle/libs.versions.toml` — the single source of truth for every dependency version and plugin alias. It declares `[versions]` (e.g. `kotlin = "2.4.20"`, `compose-multiplatform = "1.13.0"`, `agp = "9.5.3"`, `ktor = "3.6.2"`, `coroutines = "1.10.2"`, `serialization = "1.9.0"`, `okio = "3.16.4"`, `lifecycle = "2.11.1"`, `activityCompose = "1.13.0"`, `androidxTestJunit = "1.3.0"`), `[libraries]` entries that bind modules to those versions, and `[plugins]` aliases for AGP, Kotlin, Compose, and serialization plugins.
- `settings.gradle.kts` — defines repositories (`google` restricted to `androidx`, `com.android`, `com.google`; plus `mavenCentral()`), enables `TYPESAFE_PROJECT_ACCESSORS`, and includes the `:shared` and `:androidApp` modules.
- `build.gradle.kts` (root) — applies all plugin aliases with `apply false` to avoid duplicate classloader loading; no dependencies declared here.
- `shared/build.gradle.kts` — the KMP module consuming the catalog via `libs.*` accessors across `commonMain`, `commonTest`, `androidMain`, and `iosMain` source sets; also links the native bridge static library `libbonsai-bridge.a` via `-force_load` and configures CMake for JNI.
- `androidApp/build.gradle.kts` — thin Android application module depending on `projects.shared` and catalog libraries.
- `gradle.properties` — global flags including `org.gradle.jvmargs=-Xmx3g -XX:MaxMetaspaceSize=1g`, `org.gradle.caching=true`, `org.gradle.configuration-cache=false`, `android.nonTransitiveRClass=true`, and AGP 9 compatibility flags `android.builtInKotlin=false` / `android.newDsl=false`.

## Architecture and Conventions

- **Centralized versioning**: Every third-party artifact version lives in `gradle/libs.versions.toml` under `[versions]`; modules never hardcode version strings. Libraries are referenced as `libs.<name>` (type-safe project accessors enabled by `enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")`).
- **Plugin aliases**: All plugins are declared in the `[plugins]` section of the catalog and applied via `alias(libs.plugins.<id>)` in each module's `build.gradle.kts`, keeping plugin versions synchronized.
- **Repository policy**: Only `google` (scoped to `androidx`, `com.android`, `com.google`), `mavenCentral()`, and `gradlePluginPortal()` are allowed. No private registry or `GOOGLE_MAVEN_*` credentials are configured.
- **Multiplatform dependency scoping**: Dependencies are split by target:
  - `commonMain` gets Compose runtime/foundation/ui/material3/resources, coroutines core, kotlinx-serialization-json, kotlinx-datetime, okio, ktor-client-core.
  - `androidMain` adds `ktor-client-okhttp` and `kotlinx-coroutines-android`.
  - `iosMain` adds `ktor-client-darwin`.
  - `commonTest` adds `kotlin-test`, `kotlinx-coroutines-test`, `okio-fakefilesystem`.
- **Native binary pinning**: The llama.cpp native bridge is not fetched via Gradle; it is linked as a prebuilt static archive `native/ios/prebuilt/libbonsai-bridge.a` (iOS) and built via CMake for Android. The pinned upstream commit is documented separately in `native/PIN.md` as `ggml-org/llama.cpp` at `557d16642f31c0de2a1781b6b5a2d9ab403e83c3`.
- **AGP 9 compatibility workaround**: `gradle.properties` sets `android.builtInKotlin=false` and `android.newDsl=false` so the classic `com.android.library` + `externalNativeBuild { cmake }` pairing remains available for the JNI bridge, since AGP 9's `com.android.kotlin.multiplatform.library` does not yet expose `cmake`.

## Conventions and Constraints

- All dependency versions are declared exclusively in `gradle/libs.versions.toml`; modules reference them only via `libs.*` accessors.
- Plugin versions are likewise centralized in the `[plugins]` block of the catalog and applied with `alias(libs.plugins.*)`.
- Repositories are restricted to `google` (group-scoped to `androidx`/`com.android`/`com.google`), `mavenCentral()`, and `gradlePluginPortal()` — no other Maven hosts are permitted.
- Kotlin/Native ABI constraint: the comment in `libs.versions.toml` documents that Kotlin must be `>= 2.4.20` because Compose Multiplatform 1.13 ships klibs built with Kotlin 2.4.20, and Kotlin/Native 2.3.x cannot read them.
- AGP 9 requires Android platform `37.1+` (installed via `sdkmanager "platforms;android-37.2"`); `compileSdk` is set to `37` with `compileSdkMinor = 2`.
- `org.gradle.configuration-cache=false` is explicitly set in `gradle.properties`, indicating the configuration cache is intentionally disabled for this build.