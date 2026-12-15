# Search Provider Architecture

<cite>
**Referenced Files in This Document**
- [SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [RagAugmentorTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt)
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
This document explains the pluggable search architecture used by the RAG system. The central contract is the SearchProvider interface, which abstracts web search so that different implementations can be swapped without changing the rest of the application. The default DuckDuckGo integration provides a zero-API-key implementation, while NoopSearchProvider acts as a safe fallback when search is disabled or unavailable. RagAugmentor depends on this abstraction to enrich model responses with up-to-date web content.

## Project Structure
The search feature lives under the shared module’s common source set:
- Contract and implementations: shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt
- RAG augmentation pipeline: shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt
- Dependency wiring and runtime toggling: shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt
- Tests for augmentation behavior: shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt

```mermaid
graph TB
subgraph "Shared Module"
SP["SearchProvider.kt<br/>Interface + DuckDuckGo + Noop"]
RA["RagAugmentor.kt<br/>Search -> Fetch -> Chunk -> BM25 -> Context"]
AG["AppGraph.kt<br/>Wires provider into RAG"]
T["RagAugmentorTest.kt<br/>Unit tests"]
end
AG --> SP
AG --> RA
RA --> SP
T --> RA
```

**Diagram sources**
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [AppGraph.kt:51-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L51-L105)
- [RagAugmentorTest.kt:1-77](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L1-L77)

**Section sources**
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [AppGraph.kt:51-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L51-L105)
- [RagAugmentorTest.kt:1-77](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L1-L77)

## Core Components
- SearchProvider: A minimal interface exposing a suspend search method and a name property. It returns a list of SearchHit objects.
- SearchHit: Serializable data class representing a single result with title, url, and optional snippet.
- DuckDuckGoProvider: Default implementation using Ktor HTTP client, HTML scraping via regex, timeout handling, and graceful degradation.
- NoopSearchProvider: Safe no-op implementation returning an empty list when search is disabled.
- RagAugmentor: Consumes SearchProvider to fetch, chunk, rank, and assemble a bounded context block for the LLM.

Key responsibilities:
- Abstraction: SearchProvider isolates engine-specific details from RAG logic.
- Safety: Timeouts and broad exception handling ensure network failures do not crash the app.
- Bounded context: RagAugmentor enforces a hard character cap to protect token budgets.

**Section sources**
- [SearchProvider.kt:11-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L26)
- [SearchProvider.kt:28-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L28-L59)
- [SearchProvider.kt:39-151](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L39-L151)
- [RagAugmentor.kt:19-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L77)

## Architecture Overview
The search abstraction enables multiple providers while keeping RAG logic stable. AppGraph wires the active provider into RagAugmentor at startup and when the user toggles web search.

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant Graph as "AppGraph"
participant Aug as "RagAugmentor"
participant Prov as "SearchProvider"
participant Net as "HTTP Client"
UI->>Graph : Toggle web search / start chat
Graph->>Graph : Select DuckDuckGoProvider or NoopSearchProvider
Graph->>Aug : Construct with selected provider
UI->>Aug : augment(query)
Aug->>Prov : search(query, topK=maxPages+1)
Prov->>Net : GET html.duckduckgo.com (or return [])
Net-->>Prov : HTML body or error
Prov-->>Aug : List<SearchHit>
Aug->>Aug : fetch pages, chunk, bm25Rank, buildContext
Aug-->>UI : Augmentation(contextBlock, sources, notice?)
```

**Diagram sources**
- [AppGraph.kt:51-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L51-L105)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [SearchProvider.kt:23-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L59)

## Detailed Component Analysis

### SearchProvider Contract
- Method signature: suspend fun search(query: String, topK: Int = 5): List<SearchHit>
- Return type: List<SearchHit>, where SearchHit contains title, url, and snippet.
- Name property: Identifies the provider (e.g., "duckduckgo", "off").

Behavioral guarantees:
- Non-null query; topK limits results.
- Implementations must not throw; they should degrade gracefully (NoopSearchProvider returns empty list).
- DuckDuckGoProvider wraps all work in a timeout and catches exceptions, returning an empty list on failure.

```mermaid
classDiagram
class SearchProvider {
<<interface>>
+search(query : String, topK : Int) : SearchHit[]
+name : String
}
class SearchHit {
+title : String
+url : String
+snippet : String
}
class DuckDuckGoProvider {
-timeoutMs : Long
-client
+name : String
+search(query, topK) SearchHit[]
-runQuery(query, topK) SearchHit[]
-encodeQuery(q) String
-decodeRedirect(href) String
-urlDecode(s) String
}
class NoopSearchProvider {
+name : String
+search(query, topK) SearchHit[]
}
SearchProvider <|.. DuckDuckGoProvider
SearchProvider <|.. NoopSearchProvider
DuckDuckGoProvider --> SearchHit : "returns"
NoopSearchProvider --> SearchHit : "returns"
```

**Diagram sources**
- [SearchProvider.kt:11-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L26)
- [SearchProvider.kt:28-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L28-L59)
- [SearchProvider.kt:39-151](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L39-L151)

**Section sources**
- [SearchProvider.kt:11-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L26)
- [SearchProvider.kt:28-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L28-L59)
- [SearchProvider.kt:39-151](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L39-L151)

### DuckDuckGoProvider Implementation
- Uses platformHttpClient configured with expectSuccess=false and followRedirects=true.
- Encodes queries for the lite HTML endpoint, strips HTML, decodes redirects, and parses links/snippets via regex.
- Enforces a configurable timeout and swallows all exceptions to return an empty list.

Error handling pattern:
- TimeoutCancellationException and any other Throwable are caught and converted to an empty result list.
- Parsing errors degrade silently; the caller sees no hits rather than a crash.

Mobile considerations:
- Short timeout protects against slow networks.
- Lightweight HTML endpoint reduces payload size.
- Regex parsing avoids heavy DOM libraries.

**Section sources**
- [SearchProvider.kt:39-151](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L39-L151)

### NoopSearchProvider
- Returns an empty list regardless of input.
- Useful when web search is disabled or when the network is unavailable.
- Ensures downstream code remains simple and null/empty-safe.

**Section sources**
- [SearchProvider.kt:28-32](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L28-L32)

### RagAugmentor Integration
RagAugmentor consumes SearchProvider to produce a bounded context block:
- Calls provider.search with topK = maxPages + 1 to allow ranking before truncation.
- Concurrently fetches up to maxPages pages with per-page timeouts.
- Falls back to snippets if page fetching fails.
- Chunks text, ranks with BM25, and builds a context block capped at maxContextChars.
- Emits a notice when search is partially or fully unavailable.

```mermaid
flowchart TD
Start(["augment(query)"]) --> Hits["provider.search(query, topK=maxPages+1)"]
Hits --> Empty{"hits.isEmpty()?"}
Empty --> |Yes| Fallback["Return Augmentation('', [], 'Search unavailable')"]
Empty --> |No| Fetch["Fetch up to maxPages pages concurrently"]
Fetch --> Usable{"Any usable content?"}
Usable --> |No| SnippetFallback["Use snippets only"]
Usable --> |Yes| Chunk["Chunk text"]
SnippetFallback --> Rank["bm25Rank(query, chunks)"]
Chunk --> Rank
Rank --> Build["buildContext(ranked, cap)"]
Build --> BlockEmpty{"block empty?"}
BlockEmpty --> |Yes| Notice["Return notice about unreadable content"]
BlockEmpty --> |No| Wrap["Wrap with instruction and cite markers"]
Wrap --> End(["Return Augmentation(contextBlock, sources, notice?)"])
Notice --> End
Fallback --> End
```

**Diagram sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)
- [RagAugmentor.kt:104-113](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L104-L113)
- [RagAugmentor.kt:120-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L158)

**Section sources**
- [RagAugmentor.kt:19-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L77)
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)
- [RagAugmentor.kt:104-113](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L104-L113)
- [RagAugmentor.kt:120-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L158)

### Wiring in AppGraph
- Initializes settings, downloader, download repository, chat repository, and LLM engine.
- Chooses DuckDuckGoProvider when web search is enabled; otherwise uses NoopSearchProvider.
- Constructs RagAugmentor with the selected provider and injects it into ChatViewModel.
- Exposes setSearchEnabled to swap providers at runtime and update the RAG instance accordingly.

```mermaid
sequenceDiagram
participant App as "AppGraph.init()"
participant Settings as "SettingsStore"
participant Prov as "SearchProvider"
participant Aug as "RagAugmentor"
participant VM as "ChatViewModel"
App->>Settings : load()
alt webSearchEnabled == true
App->>Prov : new DuckDuckGoProvider()
else
App->>Prov : NoopSearchProvider
end
App->>Aug : new RagAugmentor(provider)
App->>VM : new ChatViewModel(..., rag=aug, ...)
```

**Diagram sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [AppGraph.kt:96-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L96-L105)

**Section sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [AppGraph.kt:96-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L96-L105)

### Custom Search Provider Example Pattern
To add a new provider (for example, Brave/Tavily/Serper), implement SearchProvider:
- Provide a non-empty name.
- Implement suspend search(query, topK) to return a List<SearchHit>.
- Handle network errors and timeouts internally; never let exceptions escape.
- Wire it in AppGraph based on user settings or environment.

Validation and testing:
- Use a FakeProvider similar to the test helper to validate augmentation behavior without real network calls.
- Assert that context caps are respected and notices appear on partial failures.

**Section sources**
- [RagAugmentorTest.kt:9-16](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L9-L16)
- [RagAugmentorTest.kt:18-77](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L18-L77)

## Dependency Analysis
- RagAugmentor depends on SearchProvider for retrieval and on stripHtml for content cleaning.
- DuckDuckGoProvider depends on platformHttpClient and uses Ktor request helpers.
- AppGraph depends on both SearchProvider implementations and RagAugmentor to wire them together.

```mermaid
graph LR
AG["AppGraph"] --> SP["SearchProvider"]
AG --> RA["RagAugmentor"]
RA --> SP
DDG["DuckDuckGoProvider"] --> SP
NOOP["NoopSearchProvider"] --> SP
RA --> STRIP["stripHtml"]
```

**Diagram sources**
- [AppGraph.kt:51-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L51-L105)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)

**Section sources**
- [AppGraph.kt:51-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L51-L105)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)

## Performance Considerations
- Network latency: DuckDuckGoProvider uses a short timeout to avoid long waits on mobile networks.
- Payload size: Scraping the HTML endpoint keeps responses small compared to full JSON APIs.
- Concurrency: RagAugmentor fetches pages concurrently but caps concurrency via maxPages.
- Token budget: RagAugmentor enforces a hard character cap to keep the injected context within token limits.
- CPU usage: Regex-based parsing avoids heavy DOM processing; BM25 ranking is lightweight and runs in-process.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and mitigations:
- Search unavailable: When provider.search returns an empty list, RagAugmentor emits a notice explaining that answers come from model knowledge only.
- Page fetch failures: If concurrent page fetches fail, augmentation falls back to snippets and may emit a notice about unreadable content.
- Context overflow: buildContext truncates oversized first chunks and ensures the final block never exceeds the configured cap.
- Runtime toggling: Use AppGraph.setSearchEnabled to switch between DuckDuckGoProvider and NoopSearchProvider; the RAG instance is updated automatically.

Verification tips:
- Unit tests demonstrate cap enforcement, oversized chunk truncation, empty inputs safety, and degraded behavior on search failure.

**Section sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)
- [RagAugmentorTest.kt:18-77](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L18-L77)
- [AppGraph.kt:96-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L96-L105)

## Conclusion
The SearchProvider interface cleanly separates search engine specifics from RAG logic. DuckDuckGoProvider offers a robust, zero-API-key default, while NoopSearchProvider ensures safe operation when search is disabled. RagAugmentor consumes this abstraction to fetch, rank, and inject a bounded context, with clear fallbacks and notices for degraded states. AppGraph wires everything together and exposes a simple toggle to enable or disable web search at runtime. This design supports future integrations while preserving consistent behavior across the RAG system.

[No sources needed since this section summarizes without analyzing specific files]