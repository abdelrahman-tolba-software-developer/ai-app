---
kind: external_dependency
name: Kotlin Multiplatform project with Compose Multiplatform UI
slug: kotlin-multiplatform-compose
category: external_dependency
category_hints:
    - framework_behavior
scope:
    - '**'
---

### Identity & role

### Platform targets
- `androidTarget { jvmTarget = JVM_17 }` with `minSdk = 26`, `compileSdk 37.2`.

### Framework behavior
- Source layout follows KMP conventions: `commonMain` holds cross-platform code, `androidMain`/`iosMain` provide platform actuals (`LlamaNative`, `Platform`, `HttpClientFactory`, `AppGraph`).
- iOS uses cinterop against the native bridge (`cinterop/bonsai.def`, package `com.bonsai.chat.cinterop`) and links the prebuilt `libbonsai-bridge.a` via `-force_load`.
- Android uses the classic AGP DSL (`android.newDsl=false` in `gradle.properties`) because AGP 9's `com.android.kotlin.multiplatform.library` does not yet expose `externalNativeBuild { cmake }`; the `androidApp` module is deliberately a plain `com.android.application` shell that depends on `:shared`.
- Compose compiler plugin is applied separately from the CMP plugin (`composeCompiler` alias).

### Notes