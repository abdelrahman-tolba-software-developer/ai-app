---
kind: external_dependency
name: llama.cpp engine (ggml-org mainline) — vendored via git submodule
slug: llama-cpp-ggml-org
category: external_dependency
category_hints:
    - vendor_identity
    - migration_status
scope:
    - '**'
---

### Identity & role
The on-device inference engine is **llama.cpp** from `github.com/ggml-org/llama.cpp`, vendored as a git submodule at `native/llama.cpp` and built into the app through `native/CMakeLists.txt`. It provides both the `llama` library and the `ggml` tensor backend used by the native bridge.

### Integration points
- `native/CMakeLists.txt` sets `LLAMA_DIR = ${CMAKE_CURRENT_LIST_DIR}/llama.cpp`, requires `LLAMA_DIR/CMakeLists.txt` to exist (fails with `git submodule update --init --recursive` if missing), builds only the needed subset (`LLAMA_BUILD=OFF`, `LLAMA_CURL=OFF`, `GGML_OPENMP=OFF`, `GGML_LLAMAFILE=ON`), then links the static `bonsai-bridge` target against `llama`.
- Android: `shared/build.gradle.kts` invokes CMake with `-DBONSAI_ANDROID=ON` and ABI filters `arm64-v8a,x86_64`; the resulting JNI lib is packaged into the APK.
- iOS: `shared/build.gradle.kts` statically links the prebuilt `native/ios/prebuilt/libbonsai-bridge.a` via `-force_load` and exposes the C API through cinterop (`src/nativeInterop/cinterop/bonsai.def`).

### Stable usage model
- The repo currently ships and loads **mainline-compatible** quantized GGUF files (`Ternary-Bonsai-2-*-Q2_0.gguf`) against the stock ggml-org build. This is the supported path today.
- A PrismML fork (`github.com/PrismML-Eng/llama.cpp`, branch `prism` / `prism-v7` line) is pinned in `native/PIN.md` but **not yet enabled**; it is required for `PQ2_0`/`PTQ1_0` packings and MTP speculative decoding. Because the fork exposes the same public C API, upgrading means swapping the submodule pointer and rebuilding — no changes to `native/CMakeLists.txt` or the Kotlin bridge are needed. An upgrade gate requires the stock-path smoke test to be green before flipping `ModelCatalog.quantFor` to PQ2_0 files.

### Notes
- Verify exact CMake flags and llama.cpp version pins against the current submodule commit; the pinned commit in `PIN.md` is the source of truth for reproducibility.