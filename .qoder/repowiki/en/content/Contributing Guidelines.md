# Contributing Guidelines

<cite>
**Referenced Files in This Document**
- [native/PIN.md](file://native/PIN.md)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)
- [native/tools/fetch-sha256sums.sh](file://native/tools/fetch-sha256sums.sh)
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
This document defines the contributing guidelines for Bonsai Chat development. It covers the end-to-end workflow, code style and commit conventions, pull request process, testing requirements, quality gates, native dependency management (including the two-stage upgrade gate between stock llama.cpp and the PrismML fork), adding new models to the catalog, implementing custom search providers, creating platform-specific extensions, writing tests, updating documentation, maintaining backward compatibility, licensing, ownership, community guidelines, and templates for issues and feature requests.

The project is a Kotlin Multiplatform app with shared logic under shared/, Android and iOS apps, and a native bridge layer over llama.cpp. The MVP loads mainline-compatible Q2_0 GGUF files via stock llama.cpp; the PrismML fork is reserved for PQ2_0/PTQ1_0 quantizations and MTP speculative decoding.

## Project Structure
At a high level:
- shared/: Kotlin Multiplatform code containing business logic, UI state, model catalog, download engine, search augmentation, and platform expect/actuals.
- androidApp/: Android application entry point and Gradle configuration.
- iosApp/: iOS application entry point.
- native/: Native bridge and build artifacts. The C ABI boundary is defined by bonsai_bridge.h. The llama.cpp upstream is a vendored submodule pinned at a specific commit.

```mermaid
graph TB
subgraph "Shared (KMP)"
AG["AppGraph"]
MC["ModelCatalog"]
SP["SearchProvider"]
RA["RagAugmentor"]
end
subgraph "Android"
AA["AppGraph.android"]
end
subgraph "iOS"
AI["AppGraph.ios"]
end
subgraph "Native"
BR["bonsai_bridge.h"]
LLAMA["llama.cpp (submodule)"]
end
AG --> MC
AG --> SP
AG --> RA
AG --> BR
AA --> AG
AI --> AG
BR --> LLAMA
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)

## Core Components
- AppGraph: Central hand-wired dependency graph that initializes settings, downloader, chat repository, LLM engine, and search provider. It also wires memory-pressure handling and first-launch auto-download behavior.
- ModelCatalog: Single source of truth mapping user-facing model names to Hugging Face repos and files, including stock and fork-only variants.
- SearchProvider: Pluggable interface for web search with default DuckDuckGo implementation and Noop fallback.
- RagAugmentor: RAG-style augmentation pipeline that fetches top pages, chunks them, ranks via BM25, and assembles a bounded context block.
- Platform-specific GPU/KV settings: expect/actual functions control Metal offload and KV cache quantization per platform.

Key responsibilities and interactions are implemented across these components and are wired together during AppGraph initialization.

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)

## Architecture Overview
The system composes a small set of cohesive modules:
- AppGraph orchestrates lifecycle and dependencies.
- ModelCatalog provides model metadata and selection logic.
- SearchProvider and RagAugmentor provide optional web-augmented context.
- Native bridge exposes a stable C ABI over llama.cpp, enabling stock vs fork swaps without Kotlin changes.

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant AG as "AppGraph"
participant MC as "ModelCatalog"
participant DL as "DownloadRepository"
participant ENG as "LlamaLlmEngine"
participant BR as "bonsai_bridge.h"
participant LLAMA as "llama.cpp"
UI->>AG : Initialize app
AG->>MC : Select active model
AG->>DL : Reconcile downloads
UI->>AG : Start chat turn
AG->>ENG : ensureModelLoaded()
ENG->>BR : Load model path
BR->>LLAMA : Init session
UI->>ENG : generate(prompt, params)
ENG->>BR : Generate stream
BR-->>ENG : Batch callbacks
ENG-->>UI : Streamed tokens
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)

## Detailed Component Analysis

### Native Dependency Management and Two-Stage Upgrade Gate
- Stock llama.cpp is pinned at a specific commit and used for the MVP's Q2_0 GGUF files.
- The PrismML fork (branch prism, prism-v7 line) is not yet enabled and is required only for PQ2_0/PTQ1_0 packings plus MTP speculative decoding.
- The public C API surface is identical between stock and fork; enabling the fork is a submodule pointer swap plus rebuild — no Kotlin changes.
- The stability boundary is bonsai_bridge.h, which must remain stable across upgrades.

Two-stage upgrade gate:
1. Ensure the stock-path smoke test passes.
2. Build with the fork and run the same smoke test on both Android and iOS before flipping the catalog to PQ2_0 files in ModelCatalog.quantFor.

```mermaid
flowchart TD
Start(["Start Fork Upgrade"]) --> Stage1["Stage 1: Verify stock-path smoke test"]
Stage1 --> S1Pass{"Stock smoke test green?"}
S1Pass --> |No| Block["Block merge until fixed"]
S1Pass --> |Yes| Stage2["Stage 2: Build fork + run smoke test on Android and iOS"]
Stage2 --> S2Pass{"Both platforms pass?"}
S2Pass --> |No| Block
S2Pass --> |Yes| Flip["Flip catalog to PQ2_0 files in ModelCatalog.quantFor"]
Flip --> End(["Upgrade complete"])
```

**Diagram sources**
- [native/PIN.md](file://native/PIN.md)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)

**Section sources**
- [native/PIN.md](file://native/PIN.md)
- [native/bridge/bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)

### Adding New Models to the Catalog
To add a new model:
- Add an enum entry in BonsaiModelId.
- Add a BonsaiModel record in ModelCatalog.ALL with:
  - displayName, hfRepo, stockFile (for stock build), forkFile and forkMtpFile (for fork-only features).
  - minRamGb, mtpAvailable, experimental flags.
- Keep expectedSha256 values refreshed via native/tools/fetch-sha256sums.sh when available.
- Respect visibility rules: experimental models require explicit opt-in and sufficient device RAM.

```mermaid
flowchart TD
A["Add BonsaiModelId entry"] --> B["Add BonsaiModel record in ModelCatalog.ALL"]
B --> C["Set hfRepo, stockFile, forkFile, forkMtpFile"]
C --> D["Set minRamGb, mtpAvailable, experimental"]
D --> E["Refresh SHA256 via fetch-sha256sums.sh if available"]
E --> F["Verify ModelCatalog.visibleFor(deviceRamGb, showExperimental)"]
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt)

### Implementing Custom Search Providers
- Implement the SearchProvider interface with name and search(query, topK).
- Provide robust error handling: timeouts and failures return empty results so the UI degrades gracefully.
- Wire the provider through AppGraph based on settings; toggling updates the active provider and reinitializes RagAugmentor.

```mermaid
classDiagram
class SearchProvider {
+search(query, topK) SearchHit[]
+name String
}
class NoopSearchProvider {
+name "off"
+search(query, topK) SearchHit[]
}
class DuckDuckGoProvider {
+name "duckduckgo"
+search(query, topK) SearchHit[]
}
SearchProvider <|-- NoopSearchProvider
SearchProvider <|-- DuckDuckGoProvider
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)

### Creating Platform-Specific Extensions
- Use expect/actual pattern for platform differences:
  - platformGpuLayers(): iOS offloads all layers via Metal; Android runs CPU for stock build.
  - platformQuantizedKv(): q8_0 KV cache is safe on Metal; keep f16 on Android CPU until fork lands.
- These affect ModelConfig passed to the engine during ensureModelLoaded().

```mermaid
flowchart TD
Start(["Platform init"]) --> Check["Check platform"]
Check --> |iOS| IOS["GPU layers = 99<br/>KV quant = true"]
Check --> |Android| AND["GPU layers = 0<br/>KV quant = false"]
IOS --> Config["Build ModelConfig"]
AND --> Config
Config --> Load["Load model into engine"]
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)

### RAG Augmentation Pipeline
- Search -> fetch top pages -> chunk -> BM25 rank -> assemble bounded context block.
- Failures degrade to "answer without sources" with a notice for the UI.
- Context assembly enforces a hard character cap; even if the first chunk exceeds the cap, it is truncated rather than dropped.

```mermaid
flowchart TD
Q["Query"] --> S["Search hits"]
S --> F["Fetch pages (parallel, timeout)"]
F --> C["Chunk text"]
C --> R["BM25 rank"]
R --> B["Build context (cap enforcement)"]
B --> O["Augmentation(context, sources, notice)"]
```

**Diagram sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)

**Section sources**
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)

## Dependency Analysis
Versioning and plugin configuration are centralized in libs.versions.toml. Key versions include Kotlin 2.4.20, Compose Multiplatform 1.13.0, AGP 9.5.3, Ktor 3.6.2, Okio 3.16.4, Coroutines 1.10.2, and Serialization 1.9.0.

```mermaid
graph LR
V["libs.versions.toml"] --> K["Kotlin 2.4.20"]
V --> CMP["Compose Multiplatform 1.13.0"]
V --> AGP["AGP 9.5.3"]
V --> KTOR["Ktor 3.6.2"]
V --> OKIO["Okio 3.16.4"]
V --> CORO["Coroutines 1.10.2"]
V --> SER["Serialization 1.9.0"]
```

**Diagram sources**
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)

**Section sources**
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)

## Performance Considerations
- On iOS, offload all layers to Metal and use q8_0 KV cache to reduce memory footprint for long contexts.
- On Android stock build, run inference on CPU; keep f16 KV cache until the fork lands.
- Context token size adapts to device RAM: larger contexts on devices with >= 8 GB RAM.
- Memory pressure triggers engine unload to free resources; model reloads lazily on next turn.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- If the stock-path smoke test fails, do not proceed to fork upgrade; fix the stock build first.
- If the fork smoke test fails on either Android or iOS, revert the fork pointer and investigate platform-specific build issues before retrying.
- When adding models, verify SHA256 checksums where available; missing checksums fall back to size-only verification.
- For search-related issues, confirm that DuckDuckGoProvider returns empty lists on network errors/timeouts and that RagAugmentor emits a notice instead of crashing.

**Section sources**
- [native/PIN.md](file://native/PIN.md)
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)

## Conclusion
Contributions should respect the stability boundary at bonsai_bridge.h, follow the two-stage upgrade gate for native dependencies, and maintain backward compatibility in the Kotlin API surface. Testing, clear commit messages, and thorough PR descriptions are required. Follow the templates below for issues and feature requests, and adhere to community guidelines and licensing expectations.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Development Workflow
- Branching: Create feature branches from main; prefix with feature/, fix/, or docs/.
- Commits: Use concise imperative subject lines; include motivation and impact in the body. Reference related issues.
- Pull Requests: Include description, testing performed, screenshots (if UI changes), and notes on native builds if applicable.
- Code Style: Follow Kotlin conventions; keep functions focused; prefer immutable data classes; avoid magic numbers; document public APIs.

### Commit Message Conventions
- Subject: imperative mood, max ~50 characters.
- Body: explain why and what changed; link to issues; note breaking changes.
- Examples:
  - feat(models): add Bonsai 2.5 27B to catalog
  - fix(search): handle DDG redirect decoding edge cases
  - chore(native): update llama.cpp submodule pin

### Pull Request Process
- Ensure all tests pass locally on both Android and iOS.
- For native changes, verify stock-path smoke test and, if applicable, fork smoke test on both platforms.
- Update documentation and version pins as needed.
- Request review from maintainers familiar with the affected area.

### Testing Requirements
- Unit tests for core logic (e.g., ModelCatalog, RagAugmentor, search utilities).
- Use commonTest for cross-platform tests; platform-specific tests in androidMain/iosMain as needed.
- Mock external services (HTTP) using provided client configuration.

### Quality Gates
- Static analysis and formatting checks pass.
- All unit tests pass on Android and iOS targets.
- Native smoke tests pass for stock and (when applicable) fork builds.
- Documentation updated for user-facing changes.

### Backward Compatibility
- Do not change the public C ABI in bonsai_bridge.h without a major version bump and migration guide.
- Preserve existing Kotlin API contracts; deprecate before removing.
- Maintain compatibility with existing model files and settings.

### Contribution Licensing
- By submitting contributions, you agree to license your code under the project's license. Ensure third-party dependencies are compatible.

### Code Ownership
- Each module has a designated owner; consult owners for significant changes.
- Reviewers should have domain expertise in the changed area.

### Community Guidelines
- Be respectful and inclusive.
- Provide constructive feedback.
- Report security issues privately.

### Templates

#### Issue Reporting Template
- Title: Clear summary of the issue.
- Environment: OS, device, app version.
- Steps to Reproduce: Numbered steps.
- Expected Behavior: What should happen.
- Actual Behavior: What happens.
- Logs/Screenshots: Attach relevant logs or screenshots.
- Additional Context: Any extra details.

#### Feature Request Template
- Title: Concise feature title.
- Problem Statement: Why this feature is needed.
- Proposed Solution: High-level approach.
- Alternatives Considered: Other options and trade-offs.
- Acceptance Criteria: Conditions for completion.
- Impact: Users affected, performance implications.