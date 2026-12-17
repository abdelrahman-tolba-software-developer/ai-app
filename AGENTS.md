# AGENTS.md

`bonsai-chat` is a Kotlin Multiplatform on-device LLM chat app. Modules: `shared/` (KMP library — Compose UI, engine, models, downloads, settings, search, speech), `androidApp/` (thin Android shell), `iosApp/` (Xcode project + Swift entry point), `native/` (a narrow C ABI over vendored `llama.cpp`, Android JNI glue, CMake).

## Scope

This file governs this repository's own KMP / Gradle / Compose / native-bridge code:

- `shared/`, `androidApp/`, `iosApp/`
- `native/bridge/`, `native/jni/`, `native/CMakeLists.txt`, `native/PIN.md`, `native/tools/`, `native/ios/build-llama-xcframework.sh`
- the first-party `native/phonon/` files (`build-android.sh`, `smoke-test.sh`, `smoke.c`, `ptts.h`)

It does **not** govern the two vendored trees, which carry their own agent files with conflicting conventions:

- `native/llama.cpp/` — `ggml-org/llama.cpp` git submodule (ships `native/llama.cpp/AGENTS.md`)
- `native/phonon/xn-ptts/` — git-ignored third-party Rust clone (ships `native/phonon/xn-ptts/CLAUDE.md`)

Do not apply those files' rules to this repo, do not edit those trees, and do not include them in project-code analysis scopes.

## Build and verification

Prerequisites: JDK 17+, Android SDK (compileSdk 37.1+), Xcode + CMake 3.22.1, and the submodule (`git submodule update --init --recursive` — `native/CMakeLists.txt` hard-fails without `native/llama.cpp/CMakeLists.txt`).

Use the Gradle wrapper (`gradle/wrapper/gradle-wrapper.properties` pins Gradle 9.6.0):

| Command | What it does |
|---|---|
| `./gradlew --version` | Wrapper / daemon sanity check |
| `./gradlew :androidApp:assembleDebug` | Debug APK. `:shared`'s `externalNativeBuild` runs CMake, building the JNI bridge (`libbonsai.so`) for `arm64-v8a` and `x86_64` |
| `./gradlew :androidApp:installDebug` | Install on a connected device or emulator |
| `./gradlew :androidApp:assembleRelease` | Release APK (minify is off) |
| `./gradlew :shared:testDebugUnitTest` | Shared-module unit tests, debug variant |
| `./gradlew :shared:test` · `./gradlew :shared:allTests` · `./gradlew :shared:check` | All variants · all targets · all checks |
| `bash native/ios/build-llama-xcframework.sh` | Rebuilds `native/ios/prebuilt/libbonsai-bridge.a` and `native/ios/BonsaiNative.xcframework` |

No test task is named in the build files; the four `:shared` task names above were confirmed with `./gradlew :shared:tasks --all`. Unit tests live in `shared/src/commonTest` (`shared/src/androidUnitTest` exists but is empty) and use `kotlin-test`, `kotlinx-coroutines-test` and `okio-fakefilesystem`.

iOS has no Gradle task that produces an installable app: build and run `iosApp.xcodeproj` from Xcode. `iosApp` links `Shared.framework`, produced by the target's "Kotlin Backend Check" phase via `embedAndSignAppleFrameworkForXcode`.

## Architecture conventions

These are the real, current patterns — match them rather than introducing new machinery.

- **Hand-wired composition root, no DI framework.** `shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt` is an `object` whose `init()` constructs `SettingsStore`, `ModelDownloader`, `DownloadRepository`, `ChatRepository`, `LlamaLlmEngine`, the search provider, the RAG augmentor, the speech/voice stack and `ChatViewModel`, then exposes them as `lateinit` properties. It is called once per platform entry point (`MainActivity`, `MainViewController`).
- **`expect`/`actual` seams.** Platform behaviour is declared `expect` in `commonMain` and implemented in `androidMain`/`iosMain`: `bridge/LlamaNative`, `platform/Platform`, `net/HttpClientFactory`, the `platformGpuLayers()` / `platformQuantizedKv()` inference knobs, and `speech/Phonon` + `speech/Speech`. iOS offloads all layers to Metal with a q8_0 KV cache; Android runs CPU with f16.
- **Persistence: Okio `FileSystem` + `kotlinx.serialization` JSON.** `SettingsStore`, `ChatRepository` and `ModelDownloader` each take `(fs: FileSystem, rootDir: String)` by constructor injection and write `settings.json`, `conversations/<id>.json` and `download.state.json` under the root. `Json { ignoreUnknownKeys = true }` everywhere; no DataStore.
- **IO is wrapped in `runCatching`** and degrades to a default (`ChatRepository.list()` returns `emptyList()`, `SettingsStore.load()` returns `AppSettings()`), so a corrupt file never crashes a screen.
- **State is exposed as `StateFlow`** from repositories and controllers (`DownloadRepository.states`, `ChatViewModel.state`, `VoiceSession.state`, `SpeechController.notice`, `VoicePackStore.state`) and collected in Compose with `collectAsState()`.
- **No navigation library.** `ui/App.kt` holds two `rememberSaveable` enum states — `AppRoute { MODEL, DOWNLOAD, TABS, SETTINGS }` crossed with `AppTab { BRIEFING, CHAT, VOICE }` — and routes with `AnimatedContent`. Cross-tab state (draft input, expanded thinking, snackbar) is deliberately hoisted into `App()` so it survives `AnimatedContent` disposing an inactive tab.
- **No mocking library.** Tests hand-write fakes (`FakeProvider`, `FakeTts`, `FakeStt`, `FakeBackend`) and use `FakeFileSystem` for deterministic IO.
- **Build configuration is load-bearing.** `gradle.properties` keeps `android.newDsl=false` and `android.builtInKotlin=false` because AGP 9's KMP library DSL does not expose `externalNativeBuild { cmake }`, which `:shared` needs. Kotlin is pinned to 2.4.20 to read Compose Multiplatform 1.13's iOS klibs. `androidApp` stays a plain `com.android.application` module (AGP 9 refuses it combined with `kotlin.multiplatform`).
- **Compose resources** are owned by `:shared` (`compose.resources { packageOfResClass = "com.bonsai.chat.res" }`); fonts are produced by `shared/tools/fetch-fonts.sh`, not committed by hand.
- **The native boundary is `native/bridge/bonsai_bridge.h`.** While it is unchanged, swapping the llama.cpp submodule pointer (stock → PrismML fork, see `native/PIN.md`) needs no Kotlin changes.

## Pitfalls

- **iOS does not compile the bridge from source.** `shared/build.gradle.kts` links the hand-built archive `native/ios/prebuilt/libbonsai-bridge.a` via `linkerOpts("-force_load", …)`. After editing `native/bridge/*.cpp` you must re-run `native/ios/build-llama-xcframework.sh`, force the framework link to re-run (`./gradlew :shared:linkDebugFrameworkIosArm64 --rerun-tasks` — Gradle does not track that prebuilt file as an input, so an up-to-date check can skip it), and re-embed `Shared.framework` from Xcode. Verify the shipped bytes (e.g. `strings` for a literal unique to the edit) instead of trusting a green build.
- **The iOS framework must stay `isStatic = false`.** A static Kotlin/Native framework binary is only an `ar` archive, so no linker runs and `linkerOpts`/`-force_load` are silently ignored, leaving `bonsai_*`/`llama_*` undefined. The `isStatic = false` in `shared/build.gradle.kts` is deliberate — do not flip it back.
- **Ktor `client.get()` buffers the whole body before returning.** Large model downloads must stream with `client.prepareGet(url) { … }.execute { … }`, and progress must be emitted from a `channelFlow` (the Darwin engine runs `execute`'s block under its own job, which violates `flow { }`'s emission invariant). `ModelDownloader.downloadTo` does both.
- **The engine has a single inference permit.** `LlamaLlmEngine` decodes on `Dispatchers.Default.limitedParallelism(1)` because llama.cpp contexts must never decode concurrently; concurrent turns queue rather than run in parallel.
- **Prompts at or over the context window fail hard.** `bonsai_generate` returns `-1` with `"prompt longer than context window"` when the tokenized prompt is `>= n_ctx`. Context size is chosen in `AppGraph.ensureModelLoaded` (8192 at ≥ 8 GB RAM, else 4096) and `bonsai_load` walks an `n_ctx` → `n_ctx/2` → `n_ctx/4` ladder only for allocation failures.
- **llama.cpp sizing calls return the negative required capacity, not an error.** `bonsai_generate` probes tokenization with a `(nullptr, 0)` buffer and negates the result; treating it as a failure kills every generation before a token is decoded.

## Agent skills

### Issue tracker

GitHub Issues on `abdelrahman-tolba-software-developer/ai-app`, driven through the `gh` CLI; PRs are not a request surface. See `docs/agents/issue-tracker.md`.

### Triage labels

The five canonical roles (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`), with the label string equal to the role name. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context layout: root `GLOSSARY.md` plus `docs/adr/`. See `docs/agents/domain.md`.
