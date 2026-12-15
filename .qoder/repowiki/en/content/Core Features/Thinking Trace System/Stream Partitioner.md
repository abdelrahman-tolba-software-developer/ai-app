# Stream Partitioner

<cite>
**Referenced Files in This Document**
- [StreamPartitioner.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [StreamPartitionerTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/StreamPartitionerTest.kt)
- [ReasoningLevelTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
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
The Stream Partitioner is the component responsible for splitting a raw assistant token stream into two logical sections:
- A thinking section containing reasoning or chain-of-thought text.
- An answer section containing the final response.

It recognizes model-specific delimiters, handles streaming input safely, and returns incremental updates suitable for UI rendering. It also supports Quick mode where no thinking section is produced and everything is treated as the answer.

## Project Structure
The partitioner lives under the shared thinking module and integrates with the chat flow through the view model.

```mermaid
graph TB
ChatViewModel["ChatViewModel<br/>streams engine events"] --> StreamPartitioner["StreamPartitioner<br/>push() / currentThinking() / currentAnswer() / finish()"]
ReasoningLevel["ReasoningLevel<br/>QUICK / STANDARD / EXTENDED / DEEP"] --> ChatViewModel
CotTags["CotTags<br/>THINK_OPEN / THINK_CLOSE / TURN_END / EOT_ID"] --> StreamPartitioner
CotTags --> ReasoningLevel
Tests["Unit tests<br/>StreamPartitionerTest / ReasoningLevelTest"] --> StreamPartitioner
Tests --> ReasoningLevel
```

**Diagram sources**
- [StreamPartitioner.kt:14-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L137)
- [ReasoningLevel.kt:10-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L10-L82)
- [ChatViewModel.kt:180-214](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L214)

**Section sources**
- [StreamPartitioner.kt:1-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L137)
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)
- [ChatViewModel.kt:180-214](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L214)

## Core Components
- StreamPartitioner: Accumulates chunks, detects delimiters, computes incremental deltas, and exposes current partitions plus a final split.
- ReasoningLevel: Declares reasoning modes (Quick, Standard, Extended, Deep), sampling parameters, budgets, wall-clock caps, and stop tags used by both the engine and the partitioner.
- CotTags: Defines delimiter strings such as the thinking close tag, turn end marker, and end-of-turn identifier.

Key responsibilities:
- Pattern recognition for thinking markers and semantic boundaries.
- Streaming-safe partitioning that avoids leaking partial delimiters into visible output.
- Delta emission to minimize UI churn.
- Finalization that trims and stabilizes the result.

**Section sources**
- [StreamPartitioner.kt:14-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L137)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [ReasoningLevel.kt:10-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L10-L27)

## Architecture Overview
The partitioner is invoked during streaming generation. Each chunk from the engine is pushed into the partitioner, which emits delta updates. The view model uses these deltas to update streaming UI state and persists the final partitioned result after completion.

```mermaid
sequenceDiagram
participant VM as "ChatViewModel"
participant Engine as "Engine streamTurn()"
participant Part as "StreamPartitioner"
participant UI as "UI State"
VM->>Part : new StreamPartitioner(thinkingEnabled)
loop For each GenEvent.Chunk
Engine-->>VM : Chunk(text)
VM->>Part : push(text)
Part-->>VM : Delta(thinking, answer)
VM->>UI : streamingThinking = currentThinking()
VM->>UI : streamingAnswer = currentAnswer()
end
VM->>Part : finish()
Part-->>VM : Pair(thinking, answer)
VM->>UI : Persist message + settle state
```

**Diagram sources**
- [ChatViewModel.kt:180-214](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L214)
- [StreamPartitioner.kt:40-58](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L40-L58)
- [StreamPartitioner.kt:120-127](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L120-L127)

## Detailed Component Analysis

### StreamPartitioner
StreamPartitioner implements a simple but robust pattern-matching parser over an accumulated buffer. It tracks:
- Whether thinking is enabled.
- The earliest delimiter index and its length.
- The start index of the answer section.
- Last known thinking and answer strings to compute minimal deltas.

Pattern recognition system:
- Delimiters include the thinking close tag, turn end marker, end-of-turn identifier, and common conversational boundaries like “\n\nuser” and “\n\nassistant”.
- The first complete delimiter ends the thinking section; everything after it becomes the answer.
- Partial delimiter fragments at the tail are hidden from the thinking view to avoid mid-token flashes.

State machine behavior:
- While still thinking, the partitioner scans for the earliest delimiter. Once found, it records delimiterStart and answerStart.
- currentThinking() returns content before the delimiter, optionally stripping the open tag and trimming trailing whitespace.
- currentAnswer() returns content after answerStart, further trimmed to exclude any subsequent delimiter occurrences.
- finish() produces fully trimmed pairs and ensures consistency even if the stream ended without closing the thinking block.

Edge case handling:
- Incomplete thinking blocks: If no delimiter is found, all content remains in thinking and answer is empty.
- Partial delimiters: hidePartialDelimiter() prevents partial tokens from appearing in the thinking view.
- Malformed input: trimAnswer() cuts at any delimiter found inside the answer zone, preventing leakage.
- Quick mode: When thinkingEnabled is false, everything is treated as the answer and thinking is empty.

Delta computation:
- push() appends the chunk, updates delimiter detection if needed, recomputes current partitions, and returns only the changed suffixes to reduce UI updates.

Configuration options:
- thinkingEnabled: Controls whether thinking is parsed or everything is considered the answer.
- stripOpenTag: Removes the opening thinking marker from the thinking section when present.

Practical examples validated by tests:
- Plain thinking followed by answer.
- Close tag split across many small chunks.
- Open tag stripped from thinking.
- Quick mode treats everything as answer and removes stray markers.
- Partial delimiter tail never leaks into thinking.
- Truncated thinking without close marker keeps all content in thinking.
- End-of-turn marker also splits thinking and answer.
- Deltas reassemble full text correctly.

```mermaid
flowchart TD
Start(["push(chunk)"]) --> Append["Append chunk to buffer"]
Append --> CheckMode{"thinkingEnabled && answerStart < 0?"}
CheckMode --> |Yes| FindDelim["Scan for earliest delimiter"]
CheckMode --> |No| Compute["Compute currentThinking() and currentAnswer()"]
FindDelim --> Found{"Delimiter found?"}
Found --> |Yes| SetIdx["Set delimiterStart and answerStart"]
Found --> |No| Compute
SetIdx --> Compute
Compute --> Delta["Compute delta vs last values"]
Delta --> Return(["Return Delta(thinking, answer)"])
```

**Diagram sources**
- [StreamPartitioner.kt:40-58](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L40-L58)
- [StreamPartitioner.kt:60-71](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L60-L71)
- [StreamPartitioner.kt:73-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L73-L117)

**Section sources**
- [StreamPartitioner.kt:14-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L137)
- [StreamPartitionerTest.kt:12-101](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/StreamPartitionerTest.kt#L12-L101)

### ReasoningLevel and CotTags
ReasoningLevel defines four reasoning modes:
- QUICK: No thinking, lowest latency, smaller answer budget.
- STANDARD: Moderate thinking trace and answer budget.
- EXTENDED: Longer reasoning for harder questions.
- DEEP: Maximum depth, guarded by battery checks at call sites.

Each level provides:
- thinkingEnabled flag.
- Thinking and answer token budgets.
- Wall-clock seconds cap.
- MTP draft N max (reserved for future speculative decoding).
- Sampling parameters via toTurnParams().
- Stop tags including thinking close, turn end, end-of-turn identifier, and conversational boundaries.

CotTags constructs delimiter strings using angle brackets around internal names, ensuring literals do not resemble markup directly in source.

Integration points:
- ChatViewModel selects the level based on settings and applies wall-clock timeouts.
- StreamPartitioner uses the same delimiter set for consistent parsing.

**Section sources**
- [ReasoningLevel.kt:10-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L10-L82)
- [ReasoningLevelTest.kt:10-74](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L10-L74)
- [ChatViewModel.kt:180-214](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L214)

## Dependency Analysis
The partitioner depends on CotTags for delimiter definitions and is driven by ReasoningLevel configuration. The view model orchestrates streaming, timeout control, and persistence.

```mermaid
classDiagram
class StreamPartitioner {
-Boolean thinkingEnabled
-Boolean stripOpenTag
-StringBuilder sb
-String lastThinking
-String lastAnswer
-String[] delimiters
-Int answerStart
-Int delimiterStart
+push(chunk) Delta
+currentThinking() String
+currentAnswer() String
+finish() Pair~String,String~
-firstDelimiter() Pair~Int,Int~
-hidePartialDelimiter(until) Int
-trimAnswer(s) String
-stripOpen(s) String
}
class ReasoningLevel {
+Boolean thinkingEnabled
+Int thinkingBudgetTokens
+Int answerBudgetTokens
+Int wallClockSeconds
+Int mtpDraftNMax
+toTurnParams() TurnParams
+stopTags() String[]
}
class CotTags {
+String THINK_OPEN
+String THINK_CLOSE
+String TURN_END
+String EOT_ID
}
StreamPartitioner --> CotTags : "uses delimiters"
ReasoningLevel --> CotTags : "defines stop tags"
```

**Diagram sources**
- [StreamPartitioner.kt:14-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L137)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [ReasoningLevel.kt:10-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L10-L27)

**Section sources**
- [StreamPartitioner.kt:14-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L137)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)

## Performance Considerations
- CPU usage patterns:
  - Each push performs a linear scan over the accumulated buffer to find the earliest delimiter. Given typical chunk sizes of tens of bytes against a few KB of text, rescans are negligible.
  - hidePartialDelimiter() checks short suffixes of delimiters; complexity is proportional to delimiter count and maximum delimiter length.
- Memory allocation strategies:
  - StringBuilder accumulates the entire turn buffer. For long conversations, only the current turn’s buffer is held by the partitioner; previous turns are persisted as StoredMessage objects.
  - Delta computation minimizes string copying by returning only changed suffixes.
- Optimization techniques for mobile devices:
  - Use Quick mode for low-latency responses when thinking is unnecessary.
  - Respect wall-clock caps per level to bound generation time.
  - Avoid excessive UI updates by relying on delta emission.
  - Keep prompt history lean by replaying answers only, not thinking traces.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and debugging approaches:
- Thinking never closes:
  - Verify that the model outputs one of the recognized delimiters. If not, all content remains in thinking and answer stays empty.
  - Confirm that thinkingEnabled matches the selected ReasoningLevel.
- Partial delimiter flashing:
  - Ensure hidePartialDelimiter() is active; it prevents partial tokens from appearing in the thinking view.
- Answer contains unexpected markers:
  - trimAnswer() cuts at any delimiter found inside the answer zone. If markers appear, check for malformed input or unexpected model formatting.
- Quick mode behaves unexpectedly:
  - In Quick mode, thinking is always empty and everything is treated as the answer. Stray markers are removed by trimAnswer().
- Deltas not reassembling correctly:
  - Validate that push() is called for every chunk and that currentThinking()/currentAnswer() are read after each push.
- Timeout or cancellation:
  - ChatViewModel wraps streaming with a wall-clock timeout per level. Timeouts produce an error state and finalize the partitioner.

Validation references:
- Unit tests cover plain thinking then answer, marker split across chunks, open tag stripping, quick mode behavior, partial delimiter tails, truncated thinking, end-of-turn splitting, and delta reassembly.

**Section sources**
- [StreamPartitionerTest.kt:12-101](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/StreamPartitionerTest.kt#L12-L101)
- [ChatViewModel.kt:180-214](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L214)

## Conclusion
The Stream Partitioner provides a clear, streaming-safe mechanism for separating thinking and answer sections from raw model output. Its delimiter-based pattern recognition, partial delimiter handling, and delta emission make it suitable for responsive UIs on mobile devices. Configuration through ReasoningLevel allows tuning sensitivity, budgets, and performance characteristics. The provided tests validate core behaviors and edge cases, ensuring reliable operation across varied model outputs.

[No sources needed since this section summarizes without analyzing specific files]