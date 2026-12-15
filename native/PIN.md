# Native dependency pin

| Repo | URL | Branch/Ref | Pinned commit | Why |
|---|---|---|---|---|
| llama.cpp (stock) | https://github.com/ggml-org/llama.cpp | master | `557d16642f31c0de2a1781b6b5a2d9ab403e83c3` | MVP loads `Ternary-Bonsai-2-*-Q2_0.gguf` which is mainline-compatible |
| llama.cpp (PrismML fork) — **not yet enabled** | https://github.com/PrismML-Eng/llama.cpp | `prism` (prism-v7 line; `prism-v6` is stale) | TBD before enabling | Required only for `PQ2_0`/`PTQ1_0` packings + MTP speculative decoding. Same public C API → submodule pointer swap + rebuild only |

Upgrade gate for the fork: stock-path smoke test must be green, then fork
build + same smoke test on both platforms before flipping the catalog to
PQ2_0 files (see ModelCatalog.quantFor).
