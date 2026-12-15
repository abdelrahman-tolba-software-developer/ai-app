# Testing Strategy

<cite>
**Referenced Files in This Document**
- [shared/build.gradle.kts](file://shared/build.gradle.kts)
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [ChatRepositoryTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/chat/ChatRepositoryTest.kt)
- [DownloadStateTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt)
- [ModelCatalogTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt)
- [RagAugmentorTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt)
- [ReasoningLevelTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt)
- [StreamPartitionerTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/StreamPartitionerTest.kt)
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

## Introduction
This document describes the testing strategy for Bonsai Chat, focusing on unit tests written with Kotlin Multiplatform test frameworks, mock strategies for external dependencies, and shared utilities used across test suites. It explains how tests are organized by layer (business logic, data access, UI), how integration and end-to-end scenarios can be structured around the native bridge, and how streaming operations, error handling, and asynchronous workflows are tested. It also covers test data management, fixture creation, environment setup, and platform-specific considerations for Android and iOS.

## Project Structure
The project uses a Kotlin Multiplatform structure with shared business logic under shared/src/commonMain and corresponding tests under shared/src/commonTest. The shared module configures commonTest dependencies for Kotlin Test, coroutines test utilities, and Okio FakeFileSystem to enable deterministic file system interactions without touching the host OS. Platform-specific networking is wired via Ktor client implementations per target, while the native bridge is exposed through cinterop bindings for iOS.

```mermaid
graph TB
subgraph "Shared Module"
A["commonMain<br/>Business Logic"]
B["commonTest<br/>Unit Tests"]
C["androidMain<br/>Ktor + Coroutines"]
D["iosMain<br/>Ktor Darwin"]
end
subgraph "Native Layer"
E["bonsai_bridge.h<br/>C API boundary"]
F["llama.cpp<br/>Vendored upstream"]
end
subgraph "Android App"
G["MainActivity.kt"]
end
subgraph "iOS App"
H["iOSApp.swift"]
end
A --> C
A --> D
A --> E
E --> F
G --> A
H --> A
B --> A
```

**Diagram sources**
- [shared/build.gradle.kts:11-36](file://shared/build.gradle.kts#L11-L36)
- [shared/build.gradle.kts:51-63](file://shared/build.gradle.kts#L51-L63)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)

**Section sources**
- [shared/build.gradle.kts:1-93](file://shared/build.gradle.kts#L1-L93)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)

## Core Components
The testing approach centers on:
- Kotlin Test framework for assertions and test discovery
- kotlinx-coroutines-test for deterministic async execution
- Okio FakeFileSystem for isolated, deterministic file I/O
- In-process mocks for search providers and network clients
- Deterministic fixtures for model catalog entries and reasoning budgets

Key behaviors validated include:
- Persistence round-trips and defaults for settings and conversations
- Serialization forward-compatibility for download state
- Model catalog invariants (sizes, hashes, visibility rules)
- RAG augmentation caps, truncation behavior, and graceful degradation
- Reasoning level budgets, sampling parameters, and tag invariants
- Streaming partitioning correctness including split markers and partial chunks

**Section sources**
- [ChatRepositoryTest.kt:1-74](file://shared/src/commonTest/kotlin/com/bonsai/chat/chat/ChatRepositoryTest.kt#L1-L74)
- [DownloadStateTest.kt:1-76](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt#L1-L76)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)
- [RagAugmentorTest.kt:1-78](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L1-L78)
- [ReasoningLevelTest.kt:1-76](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L1-L76)
- [StreamPartitionerTest.kt:1-103](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/StreamPartitionerTest.kt#L1-L103)

## Architecture Overview
At runtime, AppGraph wires repositories, the LLM engine, and the chat view model. Tests exercise these components in isolation using fakes and mocks. For example, ChatRepository and SettingsStore operate over an injected FileSystem; DownloadState serialization is verified independently; RagAugmentor wraps a SearchProvider that can be replaced with a fake; StreamPartitioner processes token deltas deterministically.

```mermaid
classDiagram
class AppGraph {
+init()
+ensureModelLoaded(model)
+activeModel()
+setSearchEnabled(enabled)
}
class ChatRepository {
+save(conversation)
+list()
+delete(id)
}
class SettingsStore {
+load()
+save(settings)
}
class ModelDownloader {
+isDownloaded(model,file)
+fileFor(model)
+downloadedPath(model,file)
}
class LlamaLlmEngine {
+loadModel(path,config)
+unload()
+cancel()
+isLoaded
}
class ChatViewModel {
+updateRag(rag)
}
class RagAugmentor {
+augment(query)
}
class SearchProvider {
<<interface>>
+search(query,topK)
}
AppGraph --> ChatRepository : "creates"
AppGraph --> SettingsStore : "creates"
AppGraph --> ModelDownloader : "creates"
AppGraph --> LlamaLlmEngine : "creates"
AppGraph --> ChatViewModel : "creates"
ChatViewModel --> RagAugmentor : "uses"
RagAugmentor --> SearchProvider : "depends on"
```

**Diagram sources**
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)

## Detailed Component Analysis

### Data Access Layer Tests
Tests validate persistence semantics and default behavior using a fake file system. They assert round-trip fidelity for conversations and settings, and verify robustness against corrupt files.

```mermaid
flowchart TD
Start(["Test Entry"]) --> SetupFS["Create FakeFileSystem"]
SetupFS --> CreateRepo["Instantiate ChatRepository / SettingsStore"]
CreateRepo --> WriteData["Write conversation or settings"]
WriteData --> ReadBack["Read back via list/load"]
ReadBack --> AssertRoundTrip{"Equal?"}
AssertRoundTrip --> |Yes| Cleanup["Delete or verify empty"]
AssertRoundTrip --> |No| Fail["Fail assertion"]
Cleanup --> End(["Test Exit"])
Fail --> End
```

**Diagram sources**
- [ChatRepositoryTest.kt:1-74](file://shared/src/commonTest/kotlin/com/bonsai/chat/chat/ChatRepositoryTest.kt#L1-L74)

**Section sources**
- [ChatRepositoryTest.kt:1-74](file://shared/src/commonTest/kotlin/com/bonsai/chat/chat/ChatRepositoryTest.kt#L1-L74)

### Download State and Model Catalog Tests
These tests ensure serialization compatibility, preflight sizing heuristics, URL shape validation, and catalog invariants such as non-zero sizes and valid SHA-256 strings.

```mermaid
sequenceDiagram
participant T as "Test"
participant J as "Json"
participant S as "DownloadState"
participant C as "ModelCatalog"
T->>S : Construct state
T->>J : encodeToString(serializer,state)
J-->>T : JSON string
T->>J : decodeFromString(serializer,json)
J-->>T : Decoded state
T->>T : Assert equality and tolerance for unknown keys
T->>C : default()
T->>T : Compute requiredBytesFor(file)
T->>T : Assert headroom factor and known-size behavior
```

**Diagram sources**
- [DownloadStateTest.kt:1-76](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt#L1-L76)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)

**Section sources**
- [DownloadStateTest.kt:1-76](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt#L1-L76)
- [ModelCatalogTest.kt:1-89](file://shared/src/commonTest/kotlin/com/bonsai/chat/models/ModelCatalogTest.kt#L1-L89)

### RAG Augmentation Tests
RAG augmentation is tested with a fake provider to control search results. Tests cover context cap enforcement, oversized chunk truncation, empty inputs, and graceful degradation when search fails.

```mermaid
flowchart TD
Start(["Start augment(query)"]) --> CallSearch["Call SearchProvider.search(query,topK)"]
CallSearch --> Success{"Success?"}
Success --> |Yes| BuildContext["Rank and build context block"]
BuildContext --> CapCheck{"Exceeds cap?"}
CapCheck --> |Yes| Truncate["Truncate to fit cap"]
CapCheck --> |No| Keep["Keep as-is"]
Truncate --> Return["Return contextBlock + sources"]
Keep --> Return
Success --> |No| Notice["Set notice 'Search unavailable'"]
Notice --> ReturnEmpty["Return empty context and sources"]
Return --> End(["End"])
ReturnEmpty --> End
```

**Diagram sources**
- [RagAugmentorTest.kt:1-78](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L1-L78)

**Section sources**
- [RagAugmentorTest.kt:1-78](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L1-L78)

### Thinking and Streaming Partitioner Tests
Streaming partitioning is validated against token deltas, split markers, and edge cases like partial delimiters and truncated thinking blocks. Reasoning levels are checked for budget monotonicity, sampling parameters, and stop tags.

```mermaid
sequenceDiagram
participant P as "StreamPartitioner"
participant T as "Test"
T->>P : push("chunk")
P-->>T : Delta(thinking, answer)
T->>P : push(close marker)
P-->>T : Delta(thinking, answer)
T->>P : finish()
P-->>T : (thinking, answer)
T->>T : Assert content boundaries and trimming
```

**Diagram sources**
- [StreamPartitionerTest.kt:1-103](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/StreamPartitionerTest.kt#L1-L103)
- [ReasoningLevelTest.kt:1-76](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L1-L76)

**Section sources**
- [StreamPartitionerTest.kt:1-103](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/StreamPartitionerTest.kt#L1-L103)
- [ReasoningLevelTest.kt:1-76](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L1-L76)

### Conceptual Overview
The following conceptual diagram shows how tests integrate with the application graph without requiring real hardware or network.

```mermaid
graph TB
UT["Unit Tests<br/>commonTest"]
FAKE_FS["FakeFileSystem"]
MOCK_NET["Mock Network / Search Provider"]
APP["AppGraph & Services"]
NATIVE["Native Bridge"]
UT --> FAKE_FS
UT --> MOCK_NET
UT --> APP
APP --> NATIVE
```

[No sources needed since this diagram shows conceptual workflow, not actual code structure]

## Dependency Analysis
Testing dependencies are declared in the shared module’s build script and version catalog. CommonTest includes kotlin-test, kotlinx-coroutines-test, and okio-fakefilesystem. Platform-specific networking uses Ktor client implementations per target.

```mermaid
graph LR
subgraph "Test Dependencies"
KT["kotlin-test"]
KC["kotlinx-coroutines-test"]
OF["okio-fakefilesystem"]
end
subgraph "Runtime Dependencies"
KTOR_CORE["ktor-client-core"]
KTOR_OKHTTP["ktor-client-okhttp"]
KTOR_DARWIN["ktor-client-darwin"]
end
KT --> UT["Unit Tests"]
KC --> UT
OF --> UT
KTOR_CORE --> RUNTIME["App Runtime"]
KTOR_OKHTTP --> RUNTIME
KTOR_DARWIN --> RUNTIME
```

**Diagram sources**
- [shared/build.gradle.kts:51-63](file://shared/build.gradle.kts#L51-L63)
- [gradle/libs.versions.toml:23-45](file://gradle/libs.versions.toml#L23-L45)

**Section sources**
- [shared/build.gradle.kts:51-63](file://shared/build.gradle.kts#L51-L63)
- [gradle/libs.versions.toml:1-57](file://gradle/libs.versions.toml#L1-L57)

## Performance Considerations
- Use deterministic time and dispatchers in coroutines tests to avoid flakiness and reduce variance.
- Prefer small, focused datasets for streaming partitioner tests to keep execution fast.
- Avoid heavy I/O in unit tests; rely on FakeFileSystem to prevent disk contention.
- For benchmarking streaming throughput or memory usage, consider dedicated benchmarks outside commonTest, isolating them from assertion overhead.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Flaky coroutine tests: Ensure tests run within a controlled test dispatcher and use runTest where appropriate.
- Filesystem errors: Verify paths and directories created via FakeFileSystem match expected layouts.
- Serialization failures: Confirm ignoreUnknownKeys is configured when validating forward compatibility.
- Search provider failures: Validate that augmentation degrades gracefully and returns notices when search is unavailable.

**Section sources**
- [RagAugmentorTest.kt:49-56](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L49-L56)
- [DownloadStateTest.kt:14-36](file://shared/src/commonTest/kotlin/com/bonsai/chat/download/DownloadStateTest.kt#L14-L36)

## Conclusion
Bonsai Chat’s testing strategy emphasizes deterministic, isolated unit tests that validate core behaviors across data access, model catalog invariants, RAG augmentation, and streaming partitioning. By leveraging Kotlin Test, coroutines test utilities, and FakeFileSystem, the suite remains fast and reliable. Integration and end-to-end scenarios should extend these patterns by mocking network and native bridges, ensuring stable verification of streaming and asynchronous workflows across Android and iOS platforms.