# Context Assembly System

<cite>
**Referenced Files in This Document**
- [RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
- [RagAugmentorTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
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
This document explains the context assembly system that packages ranked search results into optimal prompt blocks for on-device RAG-style augmentation. It focuses on how the system enforces a hard character cap, chunks page content, formats citation-ready blocks with source markers, and gracefully degrades when full page content is unavailable. The design prioritizes mobile memory constraints by applying a hard token-cap rationale behind the character limit.

## Project Structure
The context assembly logic lives under the shared search package and integrates with the app graph to wire the search provider and augmentor into the chat flow.

```mermaid
graph TB
subgraph "Search Layer"
SP["SearchProvider<br/>DuckDuckGoProvider / NoopSearchProvider"]
RA["RagAugmentor<br/>augment() + buildContext()"]
end
subgraph "App Wiring"
AG["AppGraph<br/>searchProvider + RagAugmentor"]
end
subgraph "Data Models"
SH["SearchHit<br/>title, url, snippet"]
end
AG --> SP
AG --> RA
RA --> SP
RA --> SH
```

**Diagram sources**
- [AppGraph.kt:67-104](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L67-L104)
- [RagAugmentor.kt:19-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L77)
- [SearchProvider.kt:11-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L26)

**Section sources**
- [AppGraph.kt:67-104](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L67-L104)
- [RagAugmentor.kt:19-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L77)
- [SearchProvider.kt:11-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L26)

## Core Components
- RagAugmentor: Orchestrates search, page fetch, chunking, BM25 ranking, and context block assembly. Enforces a hard character cap and formats citation-ready prompts.
- SearchProvider: Pluggable interface for web search; default DuckDuckGo HTML scraping implementation returns SearchHit objects (title, url, snippet).
- bm25Rank: Compact BM25 reranker over pre-chunked documents used to order chunks before assembly.
- AppGraph: Wires the search provider and RagAugmentor into the application lifecycle and exposes toggles for enabling/disabling web search.

Key responsibilities:
- Enforce maxContextChars = 4800 during context assembly.
- Split fetched page text into 600-character segments and filter blank chunks.
- Format each chunk as a citation-ready entry with [Title] markers.
- Provide fallbacks to snippets-only when full page content fails to load or is unreadable.

**Section sources**
- [RagAugmentor.kt:19-113](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L113)
- [SearchProvider.kt:11-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L26)
- [AppGraph.kt:67-104](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L67-L104)

## Architecture Overview
The augment pipeline performs these steps:
1. Retrieve top-k hits from the SearchProvider.
2. Fetch up to maxPages pages concurrently with a timeout; collect successful results.
3. If no pages are readable, fall back to using snippets only.
4. Chunk page text into fixed-size segments and filter blanks.
5. Rank chunks via BM25 against the query and take the top N.
6. Assemble a bounded context block via buildContext, enforcing the hard cap.
7. Wrap the block with instruction text and inline citation markers.

```mermaid
sequenceDiagram
participant UI as "Caller"
participant AG as "AppGraph"
participant RA as "RagAugmentor"
participant SP as "SearchProvider"
participant NET as "HTTP Client"
UI->>AG : setSearchEnabled(true)
AG->>RA : new RagAugmentor(searchProvider)
UI->>RA : augment(query)
RA->>SP : search(query, topK=maxPages+1)
SP-->>RA : List<SearchHit>
par Fetch Pages
RA->>NET : GET hit.url (with UA header)
NET-->>RA : HTML body
end
RA->>RA : stripHtml() + chunk(size=600)
RA->>RA : bm25Rank(query, chunks)
RA->>RA : buildContext(ranked, cap=4800)
RA-->>UI : Augmentation(contextBlock, sources, notice?)
```

**Diagram sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:104-113](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L104-L113)
- [SearchProvider.kt:39-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L39-L95)

## Detailed Component Analysis

### RagAugmentor.augment() — Pipeline and Fallbacks
- Retrieves hits from the provider and attempts concurrent page fetches with a per-page timeout.
- On total fetch failure, falls back to snippets-only by mapping hits to their snippet fields.
- Chunks text into 600-character segments and filters out blank content.
- Ranks chunks with BM25 and takes the top four.
- Assembles a capped context block and wraps it with instructions and citation markers.
- Emits a non-null notice when search or page fetching partially/fully fails so the UI can explain behavior.

```mermaid
flowchart TD
Start([augment(query)]) --> Hits["provider.search(topK=maxPages+1)"]
Hits --> Empty{"hits empty?"}
Empty --> |Yes| FailNotice["Return Augmentation('', [], 'Search unavailable')"]
Empty --> |No| Fetch["Fetch pages concurrently with timeout"]
Fetch --> Usable{"Any readable page?"}
Usable --> |No| Snippets["Use snippets only"]
Usable --> |Yes| Keep["Keep fetched text"]
Snippets --> Chunk["chunk(text, size=600) + filter blanks"]
Keep --> Chunk
Chunk --> Rank["bm25Rank(query, chunks).take(4)"]
Rank --> EmptyRanked{"ranked empty?"}
EmptyRanked --> |Yes| Notice2["Return Augmentation('', hits, 'No readable page content — using snippets')"]
EmptyRanked --> |No| Build["buildContext(ranked, cap=4800)"]
Build --> BlockEmpty{"block empty?"}
BlockEmpty --> |Yes| Notice2
BlockEmpty --> |No| Wrap["Wrap with instruction + [n] citation markers"]
Wrap --> End([Return Augmentation])
```

**Diagram sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:111-113](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L111-L113)

**Section sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)

### buildContext() — Cap Enforcement and Overflow Handling
- Iterates through ranked chunks, appending entries formatted as "[Title] chunkText\n".
- Stops adding entries once the accumulated length would exceed the cap (default 4800).
- If the first chunk alone exceeds the cap, truncates it to fit within the cap rather than dropping it.
- Returns both the assembled string and the list of unique source hits included.

```mermaid
flowchart TD
S([buildContext(ranked, cap)]) --> CheckEmpty{"ranked empty?"}
CheckEmpty --> |Yes| RetEmpty["return ('', [])"]
CheckEmpty --> |No| Loop["for each (hit, chunkText)"]
Loop --> Entry["entry = '[{hit.title}] {chunkText}\\n'"]
Entry --> Fit{"used.length + entry.length <= cap?"}
Fit --> |Yes| Append["used.append(entry); sources += hit"]
Fit --> |No| Break["break loop"]
Append --> Next{"more entries?"}
Next --> |Yes| Loop
Next --> |No| FirstExceeded{"used.isEmpty()?"}
FirstExceeded --> |Yes| Truncate["Truncate first chunk to cap and return"]
FirstExceeded --> |No| Return["return used.toString(), sources.toList()"]
```

**Diagram sources**
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)

**Section sources**
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)

### Chunking Strategy — 600-Character Segments and Blank Filtering
- Page text is split into fixed-size segments of 600 characters.
- Blank or whitespace-only segments are filtered out to avoid wasting space in the context block.
- Each segment becomes an independent candidate for ranking and inclusion.

```mermaid
flowchart TD
T([text]) --> Split["text.chunked(600)"]
Split --> Filter["filter { it.isNotBlank() }"]
Filter --> Out([List<String>])
```

**Diagram sources**
- [RagAugmentor.kt:111-113](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L111-L113)

**Section sources**
- [RagAugmentor.kt:111-113](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L111-L113)

### Formatting Rules — Citation-Ready Blocks with [n] Source Markers
- Each chunk entry is prefixed with its source title in square brackets: "[Title] chunkText".
- The final prompt block begins with instruction text directing the model to cite sources inline as [n], matching the order of entries below.
- Sources returned alongside the block allow the UI to map [n] markers to actual SearchHit metadata.

```mermaid
classDiagram
class SearchHit {
+string title
+string url
+string snippet
}
class Augmentation {
+string contextBlock
+SearchHit[] sources
+String? notice
}
class RagAugmentor {
+augment(query) Augmentation
+buildContext(ranked, cap) Pair~String,SearchHit[]~
-fetchPage(url) String
-chunk(text, size) String[]
}
RagAugmentor --> SearchHit : "produces"
RagAugmentor --> Augmentation : "returns"
```

**Diagram sources**
- [SearchProvider.kt:11-16](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L16)
- [RagAugmentor.kt:25-30](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L25-L30)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)

**Section sources**
- [RagAugmentor.kt:25-30](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L25-L30)
- [RagAugmentor.kt:69-76](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L69-L76)

### Examples of Context Block Generation
- Normal case: Multiple ranked chunks are appended until the cap is reached; each entry starts with "[Title]" and includes the chunk text. The block is wrapped with instruction text and citation guidance.
- Overflow handling: If the first chunk alone exceeds the cap, it is truncated to fit within the cap, ensuring at least one usable entry is returned.
- Graceful degradation: When all page fetches fail or content is unreadable, the system falls back to snippets-only and emits a notice explaining the reduced context.

These behaviors are validated by tests covering cap enforcement, oversized-first-chunk truncation, empty input safety, and search failure notices.

**Section sources**
- [RagAugmentorTest.kt:17-38](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L17-L38)
- [RagAugmentorTest.kt:40-56](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L40-L56)

## Dependency Analysis
- RagAugmentor depends on SearchProvider for retrieving hits and uses Ktor HTTP client for page fetching.
- bm25Rank is a pure function operating on pre-chunked documents, avoiding external model dependencies.
- AppGraph wires the search provider and RagAugmentor into the app lifecycle and updates them when settings change.

```mermaid
graph LR
AG["AppGraph"] --> SP["SearchProvider"]
AG --> RA["RagAugmentor"]
RA --> SP
RA --> BM["bm25Rank()"]
RA --> HTTP["Ktor HTTP Client"]
```

**Diagram sources**
- [AppGraph.kt:67-104](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L67-L104)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:120-154](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L154)

**Section sources**
- [AppGraph.kt:67-104](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L67-L104)
- [RagAugmentor.kt:120-154](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L154)

## Performance Considerations
- Hard token cap rationale: The maxContextChars = 4800 corresponds to approximately ~1200 tokens, chosen to respect mobile device constraints and preserve KV cache headroom for inference.
- Memory management: BM25 reranking is implemented in pure Kotlin without loading additional models, keeping RAM available for the KV cache.
- Concurrency and timeouts: Page fetches run concurrently with per-page timeouts to prevent blocking and reduce latency spikes.
- Chunk size: 600-character segments balance granularity and overhead, while filtering blanks avoids wasted capacity.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Search unavailable: If the provider returns no hits, augment returns an empty context block and a notice indicating the model will answer from knowledge only.
- Network failures: If all page fetches fail, the system falls back to snippets-only and emits a notice explaining the reduced context.
- Unreadable content: If no readable page content remains after stripping HTML and chunking, the system returns a notice and uses snippets.
- Cap exceeded: Tests verify that the cap is never breached and that oversized first chunks are truncated rather than dropped.

**Section sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentorTest.kt:17-56](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L17-L56)

## Conclusion
The context assembly system delivers a robust, mobile-friendly RAG augmentation pipeline. It enforces a hard character cap to protect memory, chunks and ranks content efficiently, formats citation-ready blocks, and degrades gracefully when full page content is unavailable. The design keeps external dependencies minimal and ensures predictable behavior across network and device constraints.

[No sources needed since this section summarizes without analyzing specific files]