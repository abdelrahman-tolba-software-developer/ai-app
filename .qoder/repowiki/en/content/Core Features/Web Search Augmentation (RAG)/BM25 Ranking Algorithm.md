# BM25 Ranking Algorithm

<cite>
**Referenced Files in This Document**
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
This document explains the BM25 ranking algorithm used for relevance scoring in web search results within the project. It covers the mathematical formula implementation with k1=1.5 and b=0.75, term frequency (TF) and inverse document frequency (IDF) calculations, tokenization to lowercase alphanumeric tokens with short-word filtering, and the end-to-end scoring mechanism that ranks chunks by relevance to a query. It also documents handling of empty queries and edge cases, performance rationale for choosing BM25 over model-based reranking to preserve RAM for the KV cache, example ranking outcomes, and trade-offs between accuracy and computational cost for mobile deployment.

## Project Structure
The BM25 implementation lives in the shared Kotlin module under the search package:
- RagAugmentor.kt contains the RAG augmentation pipeline and the BM25 ranking function.
- SearchProvider.kt defines the pluggable search provider interface and default DuckDuckGo implementation.
- RagAugmentorTest.kt provides tests validating BM25 behavior and context assembly constraints.

```mermaid
graph TB
subgraph "Shared Module"
A["RagAugmentor.kt<br/>BM25 + RAG pipeline"]
B["SearchProvider.kt<br/>SearchProvider + DuckDuckGoProvider"]
C["RagAugmentorTest.kt<br/>Unit tests"]
end
A --> B
C --> A
C --> B
```

**Diagram sources**
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [RagAugmentorTest.kt:1-78](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L1-L78)

**Section sources**
- [RagAugmentor.kt:1-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L1-L158)
- [SearchProvider.kt:1-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L1-L163)
- [RagAugmentorTest.kt:1-78](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L1-L78)

## Core Components
- RagAugmentor orchestrates the RAG flow: fetch search hits, download pages, chunk text, rank with BM25, and assemble a bounded context block.
- bm25Rank implements BM25 scoring over pre-chunked documents using k1=1.5 and b=0.75.
- tokenize converts text to lowercase alphanumeric tokens and filters out short words (length < 2).
- SearchProvider defines the contract for pluggable search providers; DuckDuckGoProvider is the default zero-API-key implementation.

Key responsibilities:
- bm25Rank computes TF-IDF-like BM25 scores per chunk and returns chunks sorted by descending score.
- RagAugmentor.buildContext enforces a hard character cap on the assembled context block and handles oversized first chunks by truncation.
- SearchProvider.DuckDuckGoProvider scrapes HTML, decodes redirects, and returns structured SearchHit objects.

**Section sources**
- [RagAugmentor.kt:19-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L158)
- [SearchProvider.kt:11-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L163)

## Architecture Overview
The RAG augmentation pipeline integrates BM25 as the final ranking step before injecting a bounded context into the model prompt.

```mermaid
sequenceDiagram
participant UI as "Caller"
participant RA as "RagAugmentor"
participant SP as "SearchProvider"
participant NET as "HTTP Client"
participant BM as "bm25Rank"
UI->>RA : augment(query)
RA->>SP : search(query, topK=maxPages+1)
SP-->>RA : List<SearchHit>
RA->>NET : fetchPage(url) [per hit]
NET-->>RA : page text or failure
RA->>RA : chunk(text) -> List<String>
RA->>BM : bm25Rank(query, chunks)
BM-->>RA : ranked List<Pair<SearchHit,String>>
RA->>RA : buildContext(ranked, maxContextChars)
RA-->>UI : Augmentation(contextBlock, sources, notice?)
```

**Diagram sources**
- [RagAugmentor.kt:39-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L77)
- [RagAugmentor.kt:83-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L83-L102)
- [RagAugmentor.kt:120-154](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L154)
- [SearchProvider.kt:23-95](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L95)

## Detailed Component Analysis

### BM25 Scoring Function
The BM25 function computes a per-document score based on:
- Term frequency (TF): count of each query term in the document chunk.
- Inverse document frequency (IDF): logarithmic weighting of how rare a term is across all chunks.
- Normalization by average document length and parameters k1 and b.

Parameters:
- k1 = 1.5 controls term saturation.
- b = 0.75 controls length normalization strength.

Algorithm highlights:
- Empty docs list returns an empty list.
- If no usable query terms remain after tokenization, original order is preserved.
- IDF uses a smoothed formulation with +0.5 smoothing.
- Scores are computed per query term and summed; chunks are then sorted by descending score.

Complexity:
- Tokenizing all docs: O(N * L), where N is number of chunks and L is average token count.
- Building df map: O(N * U), where U is unique tokens per doc.
- Per-doc scoring: O(Uq * T), where Uq is unique query terms and T is tokens per doc.
- Sorting: O(N log N).

Edge cases handled:
- Empty input list.
- Query with no valid tokens (returns original list unchanged).
- Docs with zero overlap with query terms (score remains 0).

```mermaid
flowchart TD
Start(["bm25Rank Entry"]) --> CheckDocs{"docs empty?"}
CheckDocs --> |Yes| ReturnEmpty["Return []"]
CheckDocs --> |No| TokenizeQuery["tokenize(query).distinct()"]
TokenizeQuery --> QueryTermsEmpty{"queryTerms empty?"}
QueryTermsEmpty --> |Yes| ReturnOriginal["Return docs (original order)"]
QueryTermsEmpty --> |No| TokenizeDocs["tokenize each doc"]
TokenizeDocs --> AvgLen["avgLen = mean(token counts)"]
AvgLen --> DF["df: term -> doc frequency"]
DF --> ScoreLoop["For each doc:<br/>compute tf, idf, score"]
ScoreLoop --> Sort["Sort by score desc"]
Sort --> End(["Return ranked pairs"])
```

**Diagram sources**
- [RagAugmentor.kt:120-154](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L154)

**Section sources**
- [RagAugmentor.kt:120-154](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L154)

### Tokenization
Tokenization rules:
- Lowercase the entire text.
- Split on non-alphanumeric characters using a regex that treats any run of non-[a-z0-9] as a delimiter.
- Filter out tokens shorter than 2 characters.

This ensures consistent, case-insensitive matching and removes noise such as punctuation and very short fragments.

```mermaid
flowchart TD
TStart(["Input text"]) --> Lower["lowercase()"]
Lower --> Split["split by [^a-z0-9]+"]
Split --> Filter["filter { length >= 2 }"]
Filter --> TEnd(["List<String> tokens"])
```

**Diagram sources**
- [RagAugmentor.kt:156-157](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L156-L157)

**Section sources**
- [RagAugmentor.kt:156-157](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L156-L157)

### RAG Pipeline Integration
RagAugmentor coordinates:
- Fetching search results via SearchProvider.
- Downloading page content with timeouts and error handling.
- Chunking text into fixed-size segments.
- Ranking chunks with bm25Rank.
- Assembling a bounded context block with buildContext.

Error handling:
- Network failures degrade gracefully to snippets-only or empty context with a notice.
- Timeout exceptions are caught and treated as failures.

```mermaid
classDiagram
class RagAugmentor {
-provider : SearchProvider
-maxPages : Int
-maxContextChars : Int
-pageTimeoutMs : Long
+augment(query) Augmentation
+buildContext(ranked, cap) Pair<String,List<SearchHit>>
-fetchPage(url) String
-chunk(text,size) List<String>
}
class SearchProvider {
<<interface>>
+search(query,topK) List<SearchHit>
+name : String
}
class DuckDuckGoProvider {
+name : String
+search(query,topK) List<SearchHit>
-runQuery(query,topK) List<SearchHit>
-encodeQuery(q) String
-decodeRedirect(href) String
-urlDecode(s) String
}
class SearchHit {
+title : String
+url : String
+snippet : String
}
RagAugmentor --> SearchProvider : "uses"
DuckDuckGoProvider ..|> SearchProvider : "implements"
RagAugmentor --> SearchHit : "produces/consumes"
```

**Diagram sources**
- [RagAugmentor.kt:19-113](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L113)
- [SearchProvider.kt:11-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L163)

**Section sources**
- [RagAugmentor.kt:19-113](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L19-L113)
- [SearchProvider.kt:11-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L11-L163)

### Mathematical Formula Details
BM25 score for a document d and query q:
- For each query term t:
  - TF(t,d) = f(t,d)
  - IDF(t) = ln((N - df(t) + 0.5) / (df(t) + 0.5) + 1)
  - Score contribution = IDF(t) * (f(t,d) * (k1 + 1)) / (f(t,d) + k1 * (1 - b + b * |d| / avgdl))
- Total score = sum over query terms.

Where:
- N = total number of documents (chunks).
- df(t) = number of documents containing term t.
- |d| = number of tokens in document d.
- avgdl = average document length across all documents.
- k1 = 1.5, b = 0.75.

Implementation notes:
- The IDF uses a smoothed variant with +0.5 in numerator and denominator.
- Average document length is computed once across all chunks.
- Documents with zero overlap with query terms receive a score of 0.

**Section sources**
- [RagAugmentor.kt:130-153](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L130-L153)

### Example Ranking Results
Based on unit tests:
- Query: "quantized inference metal"
- Input chunks include unrelated recipe text, a relevant chunk about llama.cpp quantized inference on Metal GPU, and weather forecast text.
- Expected outcome: the most relevant chunk appears first in the ranked result.

Additional test coverage:
- Empty inputs return empty lists.
- Queries with no usable tokens preserve original order.

These examples demonstrate that BM25 prioritizes chunks containing query terms while ignoring irrelevant content.

**Section sources**
- [RagAugmentorTest.kt:59-76](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L59-L76)

## Dependency Analysis
BM25 depends on:
- Tokenization logic for consistent term extraction.
- SearchProvider abstraction for fetching search results.
- HTTP client utilities for page fetching and timeout handling.

Coupling:
- RagAugmentor depends on SearchProvider interface, enabling pluggable providers without changing BM25 logic.
- bm25Rank is a pure function over tokenized data, minimizing side effects and improving testability.

Potential circular dependencies:
- None observed; bm25Rank has no imports beyond standard math functions.

External integration points:
- Ktor HTTP client for network requests.
- DuckDuckGo HTML endpoint scraping via regex.

```mermaid
graph LR
BM["bm25Rank"] --> TK["tokenize"]
RA["RagAugmentor"] --> BM
RA --> SP["SearchProvider"]
SP --> DDG["DuckDuckGoProvider"]
RA --> NET["HTTP Client"]
```

**Diagram sources**
- [RagAugmentor.kt:120-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L158)
- [SearchProvider.kt:23-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L163)

**Section sources**
- [RagAugmentor.kt:120-158](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L120-L158)
- [SearchProvider.kt:23-163](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/SearchProvider.kt#L23-L163)

## Performance Considerations
Why BM25 was chosen:
- Zero model cost: BM25 runs entirely in Kotlin with no additional GGUF model loaded.
- Preserves RAM for KV cache: Avoids loading a second model for reranking, which would compete for memory on mobile devices.
- Low latency: Simple arithmetic operations over token counts and precomputed averages scale linearly with chunk count and vocabulary size.

Trade-offs:
- Accuracy vs. cost: BM25 is fast and memory-efficient but less expressive than embedding-based or model-based rerankers. It relies on lexical overlap and statistical weighting rather than semantic similarity.
- Mobile deployment: On constrained devices, BM25’s minimal footprint keeps the primary model’s KV cache intact, ensuring stable generation performance even when search augmentation is active.

Optimization opportunities:
- Precompute average document length once per batch.
- Cache df maps if reusing the same corpus across queries.
- Limit top-K chunks early to reduce sorting overhead.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Empty search results:
  - Symptom: No context block produced; notice indicates search unavailable.
  - Resolution: Verify network connectivity and provider availability; fallback to model knowledge only.
- No readable page content:
  - Symptom: bm25Rank returns empty or unusable chunks; notice suggests using snippets.
  - Resolution: Ensure pages are accessible and contain textual content; consider snippet fallback.
- Oversized first chunk:
  - Symptom: Context block truncated to fit cap.
  - Resolution: buildContext truncates the first chunk if it exceeds the cap; verify cap settings.
- Query with no usable tokens:
  - Symptom: Original order preserved; no ranking applied.
  - Resolution: Ensure query contains at least two-character alphanumeric tokens.

Testing references:
- Context cap enforcement and truncation behavior are validated in tests.
- BM25 empty inputs and no-token queries are covered by unit tests.

**Section sources**
- [RagAugmentor.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt#L39-L102)
- [RagAugmentorTest.kt:17-76](file://shared/src/commonTest/kotlin/com/bonsai/chat/search/RagAugmentorTest.kt#L17-L76)

## Conclusion
The BM25 implementation provides a lightweight, memory-efficient relevance scorer tailored for mobile environments. With k1=1.5 and b=0.75, it balances term saturation and length normalization effectively. Tokenization ensures robust, case-insensitive matching while filtering noise. The RAG pipeline integrates BM25 seamlessly, degrading gracefully under failures and enforcing strict context caps. Choosing BM25 over model-based reranking preserves critical RAM for the KV cache, trading some semantic accuracy for significant performance and stability gains on mobile devices.

[No sources needed since this section summarizes without analyzing specific files]