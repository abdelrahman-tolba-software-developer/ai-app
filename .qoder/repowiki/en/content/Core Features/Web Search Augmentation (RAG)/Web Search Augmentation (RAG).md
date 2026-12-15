# Web Search Augmentation (RAG)

<cite>
**Referenced Files in This Document**
- [RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [SettingsScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt)
- [ChatScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt)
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
This document explains the Web Search Augmentation system that implements Retrieval-Augmented Generation (RAG) for Bonsai Chat. It focuses on how web search results are retrieved, ranked, and injected into conversation context to improve model answers with up-to-date information. The documentation covers:
- RagAugmentor orchestration of search, page fetching, chunking, BM25 ranking, and context assembly
- SearchProvider interface design and DuckDuckGo default provider
- Fallbacks, timeouts, and graceful degradation when search fails
- Practical examples for enabling web search, configuring providers, and customizing context blocks
- Performance considerations including caching strategies, rate limiting, and bandwidth optimization
- Integration points with the chat engine and conversation context injection

## Project Structure
The RAG feature lives primarily under the shared module’s search package and integrates with the app graph and UI settings. Key files include:
- RagAugmentor.kt: orchestrates the RAG pipeline and BM25 ranking
- SearchProvider.kt: defines the pluggable search interface and DuckDuckGo implementation
- AppGraph.kt: wires the search provider and RAG augmentor into the application lifecycle
- SettingsScreen.kt: exposes the global web search toggle
- ChatScreen.kt: provides per-chat override for search behavior

```mermaid
graph TB
subgraph "Shared Module"
A["RagAugmentor.kt"]
B["SearchProvider.kt"]
C["AppGraph.kt"]
D["SettingsScreen.kt"]
E["ChatScreen.kt"]
end
subgraph "External Services"
S1["DuckDuckGo HTML Endpoint"]
S2["Target Websites"]
end
C --> A
A --> B
B --> S1
A --> S2
D --> C
E --> C
```

**Diagram sources**
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [SettingsScreen.kt:79-109](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L79-L109)
- [ChatScreen.kt:180-216](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L180-L216)

**Section sources**
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [SettingsScreen.kt:79-109](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L79-L109)
- [ChatScreen.kt:180-216](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L180-L216)

## Core Components
- RagAugmentor: Orchestrates the RAG pipeline, including search retrieval, page fetching, chunking, BM25 ranking, and bounded context block assembly. It returns an augmentation containing a context block, source hits, and optional notices for partial or full failures.
- SearchProvider: Defines a pluggable interface for web search implementations. Includes NoopSearchProvider for disabled state and DuckDuckGoProvider as the default zero-API-key implementation.
- AppGraph: Wires the search provider and RAG augmentor into the application lifecycle, toggling between DuckDuckGo and Noop based on user settings.
- SettingsScreen: Exposes the global web search toggle and describes the DuckDuckGo integration and fallback behavior.
- ChatScreen: Provides per-chat override for search behavior via a chip control.

Key responsibilities:
- RagAugmentor.augment(query): Executes the full RAG flow and returns augmented context.
- SearchProvider.search(query, topK): Retrieves search hits from a provider.
- bm25Rank(query, docs): Ranks chunks by relevance using BM25 scoring.
- buildContext(ranked, cap): Assembles a bounded context block with citations.

**Section sources**
- [RagAugmentor.kt:19-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L158)
- [SearchProvider.kt:11-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L163)
- [AppGraph.kt:51-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L51-L105)
- [SettingsScreen.kt:79-109](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L79-L109)
- [ChatScreen.kt:180-216](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L180-L216)

## Architecture Overview
The RAG architecture integrates search retrieval, content fetching, ranking, and context injection into the chat conversation. The flow is designed to be resilient to network issues and provider limitations, degrading gracefully when necessary.

```mermaid
sequenceDiagram
participant UI as "SettingsScreen / ChatScreen"
participant Graph as "AppGraph"
participant Aug as "RagAugmentor"
participant Prov as "SearchProvider"
participant Net as "HTTP Client"
participant Model as "Chat Engine"
UI->>Graph : setSearchEnabled(enabled)
Graph->>Graph : update searchProvider (DuckDuckGo or Noop)
Graph->>Aug : create/update RagAugmentor(provider)
UI->>Aug : augment(query)
Aug->>Prov : search(query, topK=maxPages+1)
Prov-->>Aug : List<SearchHit>
Aug->>Net : fetchPage(url) with timeout
Net-->>Aug : page text or error
Aug->>Aug : chunk(text), bm25Rank(query, chunks)
Aug->>Aug : buildContext(ranked, maxContextChars)
Aug-->>UI : Augmentation(contextBlock, sources, notice?)
UI->>Model : inject contextBlock into conversation
```

**Diagram sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [SearchProvider.kt:39-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L39-L95)
- [AppGraph.kt:96-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L96-L105)
- [SettingsScreen.kt:79-109](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L79-L109)
- [ChatScreen.kt:180-216](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L180-L216)

## Detailed Component Analysis

### RagAugmentor Orchestration
RagAugmentor coordinates the entire RAG pipeline:
- Retrieves search hits from the configured SearchProvider
- Fetches top pages concurrently with per-page timeouts
- Falls back to snippets if page fetching fails
- Chunks text and ranks using BM25
- Assembles a bounded context block with citations
- Returns notices for partial or full failures

```mermaid
flowchart TD
Start([augment(query)]) --> Hits["provider.search(query, topK=maxPages+1)"]
Hits --> Empty{"hits.isEmpty()?"}
Empty --> |Yes| FailEmpty["Return Augmentation('', [], 'Search unavailable')"]
Empty --> |No| Fetch["Fetch pages concurrently with timeout"]
Fetch --> Usable{"fetched empty?"}
Usable --> |Yes| Snippets["Use snippets only"]
Usable --> |No| Chunk["chunk(text)"]
Snippets --> Rank["bm25Rank(query, chunks)"]
Chunk --> Rank
Rank --> RankedEmpty{"ranked.isEmpty()?"}
RankedEmpty --> |Yes| FailContent["Return Augmentation('', hits, 'No readable page content')"]
RankedEmpty --> |No| Build["buildContext(ranked, maxContextChars)"]
Build --> BlockEmpty{"block.isEmpty()?"}
BlockEmpty --> |Yes| FailBuild["Return Augmentation('', hits, 'No readable page content')"]
BlockEmpty --> |No| Return["Return Augmentation(block, sources, null)"]
```

**Diagram sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)
- [RagAugmentor.kt:120-154](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L154)

**Section sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)
- [RagAugmentor.kt:120-154](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L154)

### SearchProvider Interface and DuckDuckGo Implementation
SearchProvider defines a simple interface for pluggable search implementations:
- search(query, topK): Returns a list of SearchHit objects
- name: Identifies the provider

DuckDuckGoProvider scrapes the HTML endpoint without requiring an API key:
- Uses regex to extract links, titles, and snippets
- Handles redirects and URL decoding
- Implements timeouts and error handling to degrade gracefully

```mermaid
classDiagram
class SearchProvider {
<<interface>>
+search(query : String, topK : Int) : SearchHit[]
+name : String
}
class NoopSearchProvider {
+name : String = "off"
+search(query : String, topK : Int) : SearchHit[]
}
class DuckDuckGoProvider {
-timeoutMs : Long
-client : HttpClient
+name : String = "duckduckgo"
+search(query : String, topK : Int) : SearchHit[]
-runQuery(query : String, topK : Int) : SearchHit[]
-encodeQuery(q : String) : String
-decodeRedirect(href : String) : String
-urlDecode(s : String) : String
}
class SearchHit {
+title : String
+url : String
+snippet : String
}
SearchProvider <|.. NoopSearchProvider
SearchProvider <|.. DuckDuckGoProvider
DuckDuckGoProvider --> SearchHit : "creates"
```

**Diagram sources**
- [SearchProvider.kt:11-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L163)

**Section sources**
- [SearchProvider.kt:11-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L163)

### BM25 Ranking Algorithm
BM25 ranking computes relevance scores for pre-chunked documents:
- Tokenizes query and documents
- Computes term frequency (TF) and inverse document frequency (IDF)
- Applies BM25 formula with configurable k1 and b parameters
- Returns documents sorted by descending score

```mermaid
flowchart TD
Start([bm25Rank(query, docs)]) --> Terms["tokenize(query).distinct()"]
Terms --> EmptyQ{"queryTerms.isEmpty()?"}
EmptyQ --> |Yes| ReturnDocs["Return original docs order"]
EmptyQ --> |No| TokenizeDocs["tokenize each doc"]
TokenizeDocs --> AvgLen["Compute avgLen"]
AvgLen --> DF["Compute df (document frequency)"]
DF --> Scores["For each doc: compute TF and IDF scores"]
Scores --> Sort["Sort by descending score"]
Sort --> ReturnRanked["Return ranked docs"]
```

**Diagram sources**
- [RagAugmentor.kt:120-154](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L154)

**Section sources**
- [RagAugmentor.kt:120-154](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L154)

### Context Block Assembly
buildContext assembles a bounded context block with citations:
- Iterates through ranked chunks
- Adds entries until the character cap is reached
- Truncates oversized first chunks instead of dropping them
- Returns both the assembled block and unique sources

```mermaid
flowchart TD
Start([buildContext(ranked, cap)]) --> Empty{"ranked.isEmpty()?"}
Empty --> |Yes| ReturnEmpty["Return ('', [])"]
Empty --> |No| Loop["Iterate ranked chunks"]
Loop --> CheckCap{"used.length + entry.length > cap?"}
CheckCap --> |Yes| Break["Break loop"]
CheckCap --> |No| Add["Append entry and add source"]
Add --> Loop
Break --> UsedEmpty{"used.isEmpty()?"}
UsedEmpty --> |Yes| Truncate["Truncate first chunk to cap"]
UsedEmpty --> |No| ReturnBlock["Return (used.toString(), sources.toList())"]
Truncate --> ReturnTruncated["Return truncated block and single source"]
```

**Diagram sources**
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)

**Section sources**
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)

### Integration with Chat Engine and Conversation Context
The RAG system integrates with the chat engine through AppGraph and ChatViewModel:
- AppGraph initializes and configures the search provider based on settings
- ChatViewModel receives the RagAugmentor instance for use during conversation turns
- Search results are injected into conversation context as part of the prompt augmentation

```mermaid
sequenceDiagram
participant AppGraph as "AppGraph"
participant ChatVM as "ChatViewModel"
participant Aug as "RagAugmentor"
participant Engine as "LlmEngine"
AppGraph->>AppGraph : init()
AppGraph->>Aug : RagAugmentor(searchProvider)
AppGraph->>ChatVM : ChatViewModel(engine, rag=Aug, ...)
ChatVM->>Aug : augment(query) during turn
Aug-->>ChatVM : Augmentation(contextBlock, sources, notice)
ChatVM->>Engine : generate with contextBlock injected
```

**Diagram sources**
- [AppGraph.kt:56-81](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L81)
- [AppGraph.kt:96-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L96-L105)

**Section sources**
- [AppGraph.kt:56-81](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L81)
- [AppGraph.kt:96-105](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L96-L105)

## Dependency Analysis
The RAG system has clear dependency relationships:
- RagAugmentor depends on SearchProvider interface
- DuckDuckGoProvider implements SearchProvider and uses HTTP client
- AppGraph manages the lifecycle and configuration of search components
- UI components (SettingsScreen, ChatScreen) interact with AppGraph for configuration

```mermaid
graph TB
subgraph "Components"
A["RagAugmentor"]
B["SearchProvider (interface)"]
C["DuckDuckGoProvider"]
D["NoopSearchProvider"]
E["AppGraph"]
F["SettingsScreen"]
G["ChatScreen"]
end
A --> B
C --> B
D --> B
E --> A
E --> B
F --> E
G --> E
```

**Diagram sources**
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [SettingsScreen.kt:79-109](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L79-L109)
- [ChatScreen.kt:180-216](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L180-L216)

**Section sources**
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [SettingsScreen.kt:79-109](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L79-L109)
- [ChatScreen.kt:180-216](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L180-L216)

## Performance Considerations
The RAG system includes several performance optimizations and considerations:

### Caching Strategies
- Lazy HTTP client initialization to avoid idle resource usage
- Per-page concurrent fetching with coroutineScope for parallelism
- Context block assembly with bounded memory usage

### Rate Limiting and Timeouts
- Per-page timeout (pageTimeoutMs) prevents hanging requests
- Provider-level timeout for search queries
- Graceful degradation when timeouts occur

### Bandwidth Optimization
- Chunk-based processing limits data transfer
- Snippet fallback reduces bandwidth when page fetching fails
- Character cap on context blocks controls output size

### Mobile Network Considerations
- DuckDuckGo provider uses lightweight HTML endpoint
- Timeout handling prevents long waits on metered networks
- Fallback mechanisms ensure functionality even with poor connectivity

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and their resolution strategies:

### Search Unavailable
- Symptom: Notice indicates "Search unavailable — answering from model knowledge only"
- Cause: Search provider returned empty results or network failure
- Resolution: Verify network connectivity and provider availability

### No Readable Page Content
- Symptom: Notice indicates "No readable page content — using snippets"
- Cause: Page fetching failed or content couldn't be parsed
- Resolution: Check target website accessibility and HTML structure

### Context Block Too Small
- Symptom: Limited or empty context block despite successful search
- Cause: BM25 ranking didn't find relevant chunks or character cap too restrictive
- Resolution: Adjust maxContextChars or verify query relevance

### Performance Issues
- Symptom: Slow response times or high memory usage
- Cause: Large page content or excessive chunking
- Resolution: Tune chunk size and context caps

**Section sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentorTest.kt:48-56](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L48-L56)

## Conclusion
The Web Search Augmentation system provides a robust RAG implementation that enhances chat conversations with web search results. The architecture emphasizes resilience through fallback mechanisms, timeout handling, and graceful degradation. The pluggable SearchProvider interface enables easy integration of different search services while maintaining consistent behavior. Performance optimizations including concurrent fetching, chunking, and bounded context assembly ensure efficient operation across different network conditions and device capabilities.

Key benefits:
- Resilient search integration with multiple fallback paths
- Configurable ranking and context assembly
- Pluggable search provider architecture
- Performance-optimized for mobile environments
- Clear integration points with chat engine and conversation context

[No sources needed since this section summarizes without analyzing specific files]