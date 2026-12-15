# Web Search Augmentation Flow

<cite>
**Referenced Files in This Document**
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [RagAugmentor.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt)
- [SearchProvider.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt)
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
This document explains the web search augmentation flow that enriches chat responses with relevant, up-to-date context. The flow starts when a user message is processed by the chat view model, optionally augments the prompt with retrieved web excerpts through RAG (Retrieval-Augmented Generation), ranks results using BM25, assembles a bounded context block, and injects it into the system prompt before streaming a response from the local model.

The design emphasizes:
- Deterministic fallbacks when search or network requests fail.
- Bounded context size to protect token budgets.
- Concurrent page fetching with per-request timeouts.
- Privacy-conscious headers and no embedded API keys for the default provider.

## Project Structure
The augmentation logic lives in the shared module under `com.bonsai.chat.search`, while the orchestration entry point is in `com.bonsai.chat.chat`.

```mermaid
graph TB
VM["ChatViewModel<br/>processMessage()"] --> RA["RagAugmentor<br/>augment()"]
RA --> SP["SearchProvider<br/>search()"]
SP --> DDG["DuckDuckGoProvider<br/>HTML scraping"]
RA --> NET["HTTP client<br/>fetch top pages"]
RA --> BM["BM25 ranking<br/>bm25Rank()"]
RA --> CTX["Context assembly<br/>buildContext()"]
VM --> PROMPT["System prompt<br/>context injection"]
PROMPT --> ENGINE["Local LLM engine"]
```

**Diagram sources**
- [ChatViewModel.kt:119-178](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L178)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [SearchProvider.kt:23-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L95)

**Section sources**
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)

## Core Components
- ChatViewModel: Orchestrates a single turn, decides whether to enable search, calls the augmentor, builds the system prompt with optional context, streams the model response, and persists the result including sources.
- RagAugmentor: Implements RAG augmentation: searches, fetches top pages concurrently, chunks content, ranks with BM25, assembles a bounded context block, and returns a notice on partial or full failure.
- SearchProvider: Pluggable interface for search providers; includes a no-op provider and a DuckDuckGo HTML scraper implementation without API keys.

Key responsibilities:
- Orchestration and state updates are handled by the view model.
- Retrieval, ranking, and formatting are encapsulated in the augmentor.
- Provider abstraction isolates external search behavior.

**Section sources**
- [ChatViewModel.kt:77-178](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L178)
- [RagAugmentor.kt:19-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L77)
- [SearchProvider.kt:18-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L95)

## Architecture Overview
The end-to-end sequence for one chat turn with optional web search augmentation:

```mermaid
sequenceDiagram
participant UI as "UI"
participant VM as "ChatViewModel"
participant RA as "RagAugmentor"
participant SP as "SearchProvider"
participant DDG as "DuckDuckGoProvider"
participant HTTP as "HTTP Client"
participant MODEL as "Local LLM Engine"
UI->>VM : send(userText)
VM->>VM : decide searchOn
alt search enabled
VM->>RA : augment(userText)
RA->>SP : search(query, topK=maxPages+1)
SP->>DDG : runQuery()
DDG->>HTTP : GET html.duckduckgo.com
HTTP-->>DDG : HTML body
DDG-->>SP : List<SearchHit>
SP-->>RA : hits
RA->>HTTP : GET top URLs (concurrent, timeout)
HTTP-->>RA : page text (stripHtml)
RA->>RA : chunk(text)
RA->>RA : bm25Rank(query, chunks)
RA->>RA : buildContext(ranked, cap)
RA-->>VM : Augmentation(contextBlock, sources, notice)
else search disabled or failed
VM->>VM : use empty context
end
VM->>MODEL : streamTurn(history + system prompt)
MODEL-->>VM : GenEvent stream
VM-->>UI : streaming answer + thinking
VM->>VM : persist assistant message + sources
```

**Diagram sources**
- [ChatViewModel.kt:119-178](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L178)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [SearchProvider.kt:52-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L52-L95)

## Detailed Component Analysis

### ChatViewModel.processMessage()
Responsibilities:
- Determines whether search is enabled based on settings or override.
- Calls `RagAugmentor.augment()` inside a safe wrapper and surfaces any notice to the UI.
- Builds the system prompt, appending the context block if present.
- Streams the model response, partitions thinking vs answer, and persists the final message including sources.

Prompt enhancement pattern:
- If search produced a context block, it is appended to the system prompt so the model can cite sources inline.
- The resulting history contains only user and assistant messages; thinking traces are not persisted to keep prompts compact.

Timeout handling:
- Generation has a wall-clock timeout derived from reasoning level.
- Search-related timeouts are handled inside the augmentor and provider.

Fallback behavior:
- If search fails or returns nothing, the augmentor returns an empty context block and a notice; the model still answers from its internal knowledge.

```mermaid
flowchart TD
Start(["send(userText)"]) --> Decide{"searchOn?"}
Decide --> |No| BuildSystem["Build system prompt without context"]
Decide --> |Yes| Augment["Call augment(userText)"]
Augment --> HasContext{"contextBlock non-empty?"}
HasContext --> |Yes| AppendCtx["Append context block to system prompt"]
HasContext --> |No| BuildSystem
AppendCtx --> Stream["Stream model response"]
BuildSystem --> Stream
Stream --> Persist["Persist assistant message + sources"]
Persist --> End(["Update UI state"])
```

**Diagram sources**
- [ChatViewModel.kt:119-178](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L178)
- [ChatViewModel.kt:180-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L234)

**Section sources**
- [ChatViewModel.kt:77-178](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L178)
- [ChatViewModel.kt:180-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L234)

### RagAugmentor.augment()
Responsibilities:
- Retrieves search hits via `SearchProvider.search()`.
- Fetches top pages concurrently with a per-page timeout.
- Falls back to snippets if all page fetches fail.
- Chunks page text, ranks with BM25, and assembles a bounded context block.
- Returns an `Augmentation` containing the context block, source list, and optional notice.

Concurrency and timeouts:
- Uses coroutine scope and async tasks to fetch multiple pages concurrently.
- Each fetch is wrapped with a timeout; failures produce null entries that are filtered out.

Fallback mechanisms:
- Empty hits return a notice indicating search unavailability.
- All page fetches failing falls back to snippet-only usage.
- No readable content or empty assembled block also degrades gracefully with a notice.

Privacy considerations:
- Sets a descriptive User-Agent header for outbound page requests.
- Default provider does not require API keys.

```mermaid
flowchart TD
AStart(["augment(query)"]) --> Hits["provider.search(query, topK)"]
Hits --> AnyHits{"hits empty?"}
AnyHits --> |Yes| Fallback1["Return Augmentation('', [], 'Search unavailable')"]
AnyHits --> |No| Fetch["Fetch top pages concurrently with timeout"]
Fetch --> Usable{"Any usable pages?"}
Usable --> |No| Snippets["Use snippets as fallback"]
Usable --> |Yes| Chunk["chunk(page text)"]
Snippets --> Rank["bm25Rank(query, chunks)"]
Chunk --> Rank
Rank --> TopN["Take top N ranked chunks"]
TopN --> Build["buildContext(ranked, cap)"]
Build --> BlockEmpty{"block empty?"}
BlockEmpty --> |Yes| Fallback2["Return Augmentation('', hits, 'No readable content')"]
BlockEmpty --> |No| Wrap["Wrap block with citation instructions"]
Wrap --> AEnd(["Return Augmentation(block, sources, notice=null)"])
```

**Diagram sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:104-113](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L104-L113)

**Section sources**
- [RagAugmentor.kt:19-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L77)
- [RagAugmentor.kt:104-113](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L104-L113)

### SearchProvider.search() and DuckDuckGoProvider
Responsibilities:
- Defines the pluggable contract for search providers.
- Provides a no-op provider used when search is disabled.
- DuckDuckGoProvider scrapes the HTML endpoint without API keys, extracts links, titles, and snippets, and decodes redirects.

Timeout handling:
- Wraps the query execution with a timeout and catches both timeout and general exceptions, returning an empty list on failure.

Privacy and robustness:
- Uses a desktop-like User-Agent string.
- Strips HTML entities and tags from extracted content.
- Drift in HTML structure degrades to empty results rather than crashing.

```mermaid
classDiagram
class SearchProvider {
+search(query, topK) SearchHit[]
+name String
}
class NoopSearchProvider {
+search(query, topK) SearchHit[]
+name String
}
class DuckDuckGoProvider {
+search(query, topK) SearchHit[]
+name String
-runQuery(query, topK) SearchHit[]
-encodeQuery(q) String
-decodeRedirect(href) String
}
class SearchHit {
+title String
+url String
+snippet String
}
SearchProvider <|.. NoopSearchProvider
SearchProvider <|.. DuckDuckGoProvider
DuckDuckGoProvider --> SearchHit : "produces"
```

**Diagram sources**
- [SearchProvider.kt:11-26](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L26)
- [SearchProvider.kt:28-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L28-L95)

**Section sources**
- [SearchProvider.kt:18-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L18-L95)
- [SearchProvider.kt:153-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L153-L163)

### BM25 Ranking Implementation
Purpose:
- Ranks pre-chunked documents against the query using a compact BM25 scoring function.

Algorithm highlights:
- Tokenizes query and documents, computes term frequency and inverse document frequency.
- Applies standard BM25 parameters (k1=1.5, b=0.75).
- Sorts documents by descending score; preserves original order when no usable query terms exist.

Complexity:
- Time complexity is roughly O(D × T + Q × D), where D is number of docs, T average tokens per doc, and Q query terms.
- Space complexity is proportional to the number of unique terms across docs plus query.

Edge cases:
- Empty input returns empty list.
- Query with no valid tokens returns original order unchanged.

```mermaid
flowchart TD
BStart(["bm25Rank(query, docs)"]) --> Terms["tokenize(query) -> distinct"]
Terms --> Valid{"queryTerms empty?"}
Valid --> |Yes| ReturnOrig["Return docs unchanged"]
Valid --> |No| TokenDocs["tokenize each doc"]
TokenDocs --> AvgLen["Compute avgLen"]
AvgLen --> DF["Compute df(term -> count)"]
DF --> Scores["For each doc:<br/>compute tf, idf, score"]
Scores --> Sort["Sort by score desc"]
Sort --> BEnd(["Return ranked docs"])
```

**Diagram sources**
- [RagAugmentor.kt:120-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L158)

**Section sources**
- [RagAugmentor.kt:120-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L158)

### Context Block Assembly
Purpose:
- Formats ranked chunks into a bounded context block suitable for prompt injection.

Behavior:
- Packs entries until the character cap is reached.
- If even the first chunk exceeds the cap, truncates it instead of dropping it.
- Tracks unique sources to preserve citation order.

Guarantees:
- The assembled block never exceeds the configured cap.
- Empty inputs yield empty blocks and empty source lists.

```mermaid
flowchart TD
CStart(["buildContext(ranked, cap)"]) --> Empty{"ranked empty?"}
Empty --> |Yes| CEnd(["return ('', [])"])
Empty --> |No| Loop["Iterate ranked entries"]
Loop --> Fit{"entry fits within cap?"}
Fit --> |Yes| Append["Append '[Title] text' and record hit"]
Fit --> |No| Break["Break loop"]
Append --> Next{"More entries?"}
Next --> |Yes| Loop
Next --> |No| CheckUsed{"used empty?"}
CheckUsed --> |Yes| Truncate["Truncate first chunk to cap"]
CheckUsed --> |No| Done["Return block and sources"]
Truncate --> Done
```

**Diagram sources**
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)

**Section sources**
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)

### Prompt Enhancement and Integration
Integration points:
- The view model appends the context block to the system prompt when available.
- The model receives a clear instruction to cite sources inline by index.
- Sources are attached to the persisted assistant message for display.

Example patterns:
- Context block begins with guidance to use provided excerpts and cite them as numbered references matching their order.
- Titles are included in brackets for readability and traceability.

**Section sources**
- [ChatViewModel.kt:149-165](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L149-L165)
- [ChatViewModel.kt:215-223](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L215-L223)
- [RagAugmentor.kt:74-76](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L74-L76)

## Dependency Analysis
High-level dependencies:
- ChatViewModel depends on RagAugmentor and the LLM engine.
- RagAugmentor depends on SearchProvider, HTTP client utilities, and BM25 ranking.
- DuckDuckGoProvider depends on platform HTTP client and HTML parsing helpers.

Coupling and cohesion:
- SearchProvider abstracts external search behavior, improving cohesion within RagAugmentor.
- BM25 ranking is a pure function, minimizing coupling and enabling easy testing.

Potential circular dependencies:
- None observed between these modules; dependencies flow downward from ViewModel to augmentor to provider.

External integration points:
- Platform HTTP client configuration affects request behavior globally.
- DuckDuckGo HTML endpoint is sensitive to markup changes; robustness relies on regex extraction and exception handling.

```mermaid
graph LR
VM["ChatViewModel"] --> RA["RagAugmentor"]
RA --> SP["SearchProvider"]
SP --> DDG["DuckDuckGoProvider"]
RA --> BM["bm25Rank"]
RA --> NET["platformHttpClient"]
VM --> ENG["LLM Engine"]
```

**Diagram sources**
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)

**Section sources**
- [ChatViewModel.kt:1-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L1-L251)
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)

## Performance Considerations
Concurrent searches:
- Page fetching uses concurrent coroutines to minimize latency across multiple URLs.
- Per-request timeouts prevent slow sites from blocking the entire augmentation.

Result caching strategies:
- No explicit in-memory cache is implemented in the current code.
- To reduce repeated network calls, consider adding a short-lived cache keyed by normalized query and provider name, with TTL aligned to content freshness expectations.

Token budget protection:
- Context block is capped at a fixed character limit to avoid exceeding prompt budgets.
- Only top-ranked chunks are considered, limiting memory and processing overhead.

Optimization opportunities:
- Cache tokenized query and document representations for repeated queries during a session.
- Precompute average document length once per batch.
- Consider deduplicating near-duplicate chunks before ranking to improve relevance and reduce prompt size.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and mitigations:
- Search unavailable:
  - Symptom: Notice indicates search is unavailable; context block is empty.
  - Cause: Provider returned no hits or threw an exception.
  - Action: Verify network connectivity and provider availability; check logs for timeout or parsing errors.

- No readable page content:
  - Symptom: Notice indicates no readable content; fallback to snippets may occur.
  - Cause: Page fetch succeeded but content was stripped to blank or too small.
  - Action: Inspect target URLs and ensure they return substantial text after HTML stripping.

- Timeout during search or page fetch:
  - Symptom: Empty results or degraded context.
  - Cause: Network slowness or provider throttling.
  - Action: Increase provider timeout or reduce maxPages; monitor provider rate limits.

- HTML structure drift:
  - Symptom: DuckDuckGoProvider returns fewer hits than expected.
  - Cause: Regex patterns do not match updated markup.
  - Action: Update regex patterns and validate against sample responses; tests should catch regressions.

Verification via tests:
- Context cap enforcement ensures the assembled block never exceeds the configured limit.
- Oversized first chunk is truncated rather than dropped.
- Empty inputs produce empty blocks and source lists.
- Search failure degrades with a notice.
- BM25 ranking places relevant chunks first and handles empty inputs safely.

**Section sources**
- [RagAugmentorTest.kt:17-76](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L17-L76)
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [SearchProvider.kt:52-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L52-L95)

## Conclusion
The web search augmentation flow integrates retrieval, ranking, and formatting into a cohesive RAG pipeline that enhances chat responses with relevant, cited web context while preserving robustness and privacy. Key strengths include concurrent fetching with timeouts, graceful degradation on failures, bounded context assembly, and a pluggable search provider architecture. Future enhancements can introduce result caching, improved deduplication, and adaptive ranking thresholds to further optimize performance and relevance.

[No sources needed since this section summarizes without analyzing specific files]