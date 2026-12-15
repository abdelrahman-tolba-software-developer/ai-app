---
kind: error_handling
name: Error Handling via runCatching, Flow Events, and LlmException
category: error_handling
scope:
    - '**'
source_files:
    - shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt
    - shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt
    - shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt
    - shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt
    - shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt
---

## What system/approach is used

The repository has no dedicated error-handling framework, no `errors/` package, and no sentinel-error hierarchy. Errors are handled through three complementary Kotlin idioms:

1. **`runCatching { ... }.getOrNull()` / `.getOrDefault(...)`** — best-effort wrappers around I/O that swallow exceptions and return defaults.
2. **`Flow<DownloadEvent>` / `Flow<GenEvent>`** — typed event streams where failures are emitted as data (`DownloadEvent.Failed`, `GenEvent.Error`) rather than thrown.
3. **A single domain exception type `LlmException`** — thrown only for unrecoverable native-load failures.

There is no middleware layer, no panic/recover strategy (Kotlin on Android/iOS does not use `panic`), and no global error handler.

## Key files and packages

- `shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt` — primary example of flow-based error propagation; defines `DownloadEvent` sealed hierarchy and retry/backoff logic.
- `shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt` — defines `LlmException` and emits `GenEvent.Error` into a `Flow`.
- `shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt` — uses `runCatching` + `getOrNull()` for JSON decode and file ops.
- `shared/src/commonMain/kotlin/com/bonsai/chat/net/HttpClientFactory.kt` — HTTP client wiring; errors surface as Ktor `HttpResponse` status codes consumed by callers.
- `shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt` — JNI bridge; native errors surfaced via `LlamaNative.lastError()` string.

## Architecture and conventions

### 1. Best-effort I/O via `runCatching`

`ChatRepository.list()` wraps the entire list+decode pipeline in `try { ... } catch (_: Throwable) { emptyList() }`, and individual decodes in `runCatching { ... }.getOrNull()`. `save()` and `delete()` wrap writes in `runCatching {}` with no result handling — effectively fire-and-forget. `ModelDownloader.isDownloaded()`, `hasPartial()`, `discard()`, `deleteDownloaded()`, and the `atomicRename`/`deleteIfExistsCompat` helpers all follow the same pattern: call `runCatching { ... }.getOrDefault(false)` or ignore the result entirely. The comment on `writeState` documents this intent: "best-effort persistence; resume falls back to .part size without etag check".

### 2. Failure-as-data over `Flow`

`ModelDownloader.download()` returns `Flow<DownloadEvent>` where `DownloadEvent` is a sealed hierarchy including `Started(total)`, `Progress(bytesDone, total, bps, eta)`, `Verifying`, `Completed`, and `Failed(message, retryable)`. The `retryable: Boolean` flag lets the UI decide whether to show a "Retry" button. Non-retryable failures include `HttpStatusCode.NotFound` ("file not found on … — check catalog").

`LlamaLlmEngine.streamTurn()` returns `Flow<GenEvent>` with `Chunk(token)`, `Done`, and `Error(message)`. A null handle short-circuits with `GenEvent.Error("no model loaded")`; a negative native return code emits `GenEvent.Error(LlamaNative.lastError())`; any caught `Throwable` becomes `GenEvent.Error(t.message ?: "inference failure")`.

### 3. Retry with exponential backoff + jitter

Inside `ModelDownloader.download()`, a `while (!succeeded && attempt < MAX_ATTEMPTS)` loop (constant `MAX_ATTEMPTS = 5`) performs exponential backoff starting at `backoffMs = 1_000L`, capped at `30_000L`, with `(0..500L).random()` jitter. On each failure it persists `DownloadState` so the next attempt resumes from the current `.part` size. `CancellationException` is re-thrown after persisting state to support cooperative pause.

### 4. Single explicit exception type

`LlmException(message: String) : Exception(message)` is declared at the bottom of `LlamaLlmEngine.kt` and thrown only when `LlamaNative.load()` returns `0L`, carrying `LlamaNative.lastError()` as the message. This is the only place in the shared module where an exception is thrown rather than returned or emitted.

### 5. Native error bridging

Errors from the C++ llama.cpp bridge are communicated as strings via `LlamaNative.lastError()`, never as structured error objects. The Kotlin side converts these strings into `LlmException` or `GenEvent.Error` payloads.

## Conventions and constraints observed

- **I/O calls are wrapped in `runCatching` and treated as best-effort.** Exceptions from filesystem and JSON operations are swallowed and replaced with defaults (`emptyList()`, `false`, `null`). This is documented in comments such as "best-effort persistence" in `ModelDownloader.writeState`.
- **Long-running or network-bound work reports errors through `Flow` events, not throws.** `download()` and `streamTurn()` both emit `Failed`/`Error` variants instead of throwing.
- **Failure semantics are encoded in event payloads.** `DownloadEvent.Failed(retryable: Boolean)` distinguishes transient vs. permanent failures; `GenEvent.Error` carries a human-readable message.
- **Retries are bounded and back off.** `MAX_ATTEMPTS = 5` with exponential backoff capped at 30 s plus random jitter.
- **Cancellation is cooperative.** `CancellationException` is caught specifically, state is persisted, and the exception is re-thrown so the caller can cancel the flow.
- **No global error handler or middleware exists.** Error handling is localized per function.
- **No `sealed class` error hierarchy is defined outside of the two Flow event types.** There is no shared `AppError` or `Result<T, E>` wrapper used across modules.
- **`catch (_: Throwable)` is used as a broad net** in several places (e.g., `ChatRepository.list()`, `hashFilePrefix`, `readState`, `writeState`), indicating a deliberate preference for resilience over propagating low-level IO errors.