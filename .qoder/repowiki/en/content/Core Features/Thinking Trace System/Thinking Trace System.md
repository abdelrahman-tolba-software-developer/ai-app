# Thinking Trace System

<cite>
**Referenced Files in This Document**
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [StreamPartitioner.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
- [SettingsScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt)
- [ThinkingSection.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt)
- [StreamPartitionerTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/StreamPartitionerTest.kt)
</cite>

## Update Summary
**Changes Made**
- Enhanced reasoning level system with improved assistant prefix handling for Qwen3.5-based models
- Updated thinking section delimiters from `<|endthink|>` to XML-style `<think>` and `</think>` tags
- Added new IM_END delimiter for template-native end-of-turn markers
- Improved StreamPartitioner to handle repeated open markers and better chunk processing
- Enhanced UI rendering with voice waveform indicators and improved word counting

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
This document explains the Thinking Trace System that implements chain-of-thought processing for AI responses. It covers how raw token streams are split into thinking and answer sections, how reasoning depth is configured, how battery-aware optimization adjusts complexity, and how the UI displays thinking traces. The goal is to make the system understandable for both technical and non-technical readers while providing precise references to the source code.

## Project Structure
The Thinking Trace System spans a small set of focused modules:
- Reasoning configuration and sampling parameters live in the thinking package.
- Stream partitioning logic splits assistant output into thinking and answer segments.
- Chat orchestration wires reasoning levels, streaming, timeouts, and persistence.
- Settings persist user preferences and expose them in the UI.
- UI components render collapsible thinking cards with voice waveform indicators and auto-collapse behavior.

```mermaid
graph TB
subgraph "Thinking"
RL["ReasoningLevel<br/>CotTags"]
SP["StreamPartitioner"]
end
subgraph "Orchestration"
VM["ChatViewModel<br/>runTurn / send"]
end
subgraph "Settings"
AS["AppSettings<br/>SettingsStore"]
SS["SettingsScreen"]
end
subgraph "UI"
TS["ThinkingSection"]
end
RL --> VM
SP --> VM
AS --> VM
SS --> AS
VM --> TS
```

**Diagram sources**
- [ReasoningLevel.kt:1-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L103)
- [StreamPartitioner.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L140)
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [SettingsScreen.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L1-L156)
- [ThinkingSection.kt:1-136](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L1-L136)

**Section sources**
- [ReasoningLevel.kt:1-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L103)
- [StreamPartitioner.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L140)
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [SettingsScreen.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L1-L156)
- [ThinkingSection.kt:1-136](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L1-L136)

## Core Components
- ReasoningLevel defines reasoning depth options, token budgets, wall-clock caps, sampling parameters, and stop tags used by the model.
- CotTags provides special delimiters between thinking and answer sections using XML-style tags.
- StreamPartitioner parses the assistant stream into thinking and answer parts using delimiter detection and partial-delimiter handling.
- ChatViewModel orchestrates turn execution, applies reasoning level, enforces timeouts, persists results, and updates UI state.
- AppSettings persists the selected reasoning level; SettingsScreen exposes it to users.
- ThinkingSection renders the thinking card with collapse/expand behavior, voice waveform indicators, and word count display.

**Section sources**
- [ReasoningLevel.kt:1-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L103)
- [StreamPartitioner.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L140)
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [SettingsScreen.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L1-L156)
- [ThinkingSection.kt:1-136](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L1-L136)

## Architecture Overview
The flow begins when the user sends a message. The chat layer selects a reasoning level, optionally downgrades DEEP based on battery conditions, builds the prompt, streams tokens from the engine, partitions each chunk into thinking and answer deltas, updates UI state, and finally persists the completed turn.

```mermaid
sequenceDiagram
participant User as "User"
participant VM as "ChatViewModel"
participant RL as "ReasoningLevel"
participant ENG as "Engine (streamTurn)"
participant SP as "StreamPartitioner"
participant UI as "ThinkingSection"
User->>VM : send(text)
VM->>RL : resolve level (battery guard)
VM->>ENG : streamTurn(history, params)
loop per chunk
ENG-->>VM : GenEvent.Chunk
VM->>SP : push(chunk)
SP-->>VM : Delta(thinking, answer)
VM->>UI : update streamingThinking/streamingAnswer
end
ENG-->>VM : Done or Error
VM->>SP : finish()
VM->>VM : persist assistant (answer + thinking)
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)
- [StreamPartitioner.kt:14-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L139)
- [ThinkingSection.kt:47-136](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L47-L136)

## Detailed Component Analysis

### ReasoningLevel and CotTags
ReasoningLevel enumerates four modes:
- QUICK: no thinking, lowest latency, lower temperature.
- STANDARD: moderate thinking and answer budgets.
- EXTENDED: longer reasoning for harder questions.
- DEEP: maximum depth; guarded by battery checks at call sites.

Each level supplies:
- thinkingEnabled flag.
- thinkingBudgetTokens and answerBudgetTokens.
- wallClockSeconds timeout.
- mtpDraftNMax (no-op until fork build).
- Sampling parameters via toTurnParams().
- Stop tags including close markers and turn boundaries.

CotTags centralizes delimiter strings used to mark thinking boundaries and turn ends, now using XML-style tags for Qwen3.5-based models.

```mermaid
classDiagram
class ReasoningLevel {
+Boolean thinkingEnabled
+Int thinkingBudgetTokens
+Int answerBudgetTokens
+Int wallClockSeconds
+Int mtpDraftNMax
+toTurnParams()
+assistantPrefix() String
+stopTags() String[]
}
class CotTags {
+THINK_OPEN String
+THINK_CLOSE String
+IM_END String
+TURN_END String
+EOT_ID String
}
ReasoningLevel --> CotTags : "uses"
```

**Updated** Enhanced with XML-style thinking tags and new IM_END delimiter for template-native end-of-turn markers.

**Diagram sources**
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)
- [ReasoningLevel.kt:13-31](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L13-L31)

**Section sources**
- [ReasoningLevel.kt:1-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L103)

### StreamPartitioner
StreamPartitioner converts a raw assistant token stream into thinking and answer text:
- Maintains an accumulated buffer and tracks whether thinking is enabled.
- Scans for the earliest delimiter among known markers including the new IM_END.
- Hides partial delimiter fragments to avoid mid-token flashes in the UI.
- Emits incremental deltas for efficient UI updates.
- Provides a final split for persisted content.

Key behaviors:
- When thinking is disabled (QUICK), all text is treated as the answer.
- Open tag stripping removes the fallback prompt's opening marker from thinking with improved trimming.
- Answer trimming stops at any subsequent delimiter to maintain coherence.

```mermaid
flowchart TD
Start(["push(chunk)"]) --> Append["Append chunk to buffer"]
Append --> CheckThinking{"thinkingEnabled<br/>and answerStart < 0?"}
CheckThinking --> |Yes| FindDelim["Scan for first delimiter"]
FindDelim --> Found{"Delimiter found?"}
Found --> |Yes| SetBounds["Set delimiterStart and answerStart"]
Found --> |No| KeepState["Keep current bounds"]
CheckThinking --> |No| ComputeDelta["Compute delta from buffer"]
SetBounds --> ComputeDelta
KeepState --> ComputeDelta
ComputeDelta --> ReturnDelta(["Return Delta(thinking, answer)"])
```

**Updated** Enhanced delimiter detection with IM_END support and improved open tag stripping.

**Diagram sources**
- [StreamPartitioner.kt:41-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L41-L59)
- [StreamPartitioner.kt:61-119](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L61-L119)

Edge cases handled:
- Partial delimiter tail never leaks into thinking.
- Truncated thinking without close marker returns full thinking and empty answer.
- End-of-turn markers also split correctly.
- Deltas reassemble full text across chunks.
- Repeated open markers are properly stripped.

**Section sources**
- [StreamPartitioner.kt:1-140](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L140)
- [StreamPartitionerTest.kt:1-118](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/StreamPartitionerTest.kt#L1-L118)

### Chat Orchestration and Battery-Aware Optimization
ChatViewModel coordinates the entire turn lifecycle:
- Resolves the selected reasoning level from settings.
- Applies battery-aware downgrade: if DEEP is selected and battery is under 20% and not charging, it falls back to EXTENDED and shows a toast.
- Builds the system prompt, optionally requesting an explicit thinking block when thinking is enabled.
- Streams tokens with a wall-clock cap derived from the reasoning level.
- Partitions each chunk and updates streaming state, auto-collapsing the thinking card once the answer starts.
- Persists the final assistant message containing only the answer plus the thinking trace as metadata.

```mermaid
flowchart TD
Send(["send(text)"]) --> Resolve["Resolve ReasoningLevel from settings"]
Resolve --> BatteryCheck{"level == DEEP<br/>and battery < 20% and not charging?"}
BatteryCheck --> |Yes| Downgrade["Downgrade to EXTENDED<br/>show toast"]
BatteryCheck --> |No| Proceed["Proceed with selected level"]
Downgrade --> Proceed
Proceed --> BuildPrompt["Build system prompt<br/>optional thinking block"]
BuildPrompt --> Stream["engine.streamTurn(history, params)"]
Stream --> Partition["partitioner.push(chunk)"]
Partition --> UpdateUI["Update streamingThinking/streamingAnswer<br/>auto-collapse thinking"]
UpdateUI --> Timeout{"Timeout reached?"}
Timeout --> |Yes| Error["Set error: timed out"]
Timeout --> |No| Done{"Done?"}
Done --> |Yes| Persist["Persist assistant (answer + thinking)"]
Done --> |No| Stream
Error --> Persist
```

**Diagram sources**
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)

Practical examples:
- Configure reasoning level in SettingsScreen; selection persists via AppSettings.
- Use QUICK for low-latency replies; STANDARD for balanced thinking; EXTENDED for complex tasks; DEEP for maximum depth when power allows.
- The battery guard automatically adapts DEEP to EXTENDED under constrained power.

**Section sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [SettingsScreen.kt:55-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L55-L77)

### UI Integration: ThinkingSection
ThinkingSection renders a collapsible card for the thinking trace with enhanced visual indicators:
- Shows "Thinking" with voice waveform while streaming and "Reasoning trace" after completion.
- Auto-expands during streaming and collapses once the answer begins (state managed in ChatViewModel).
- Displays monospaced text with scroll support and a max height constraint.
- Shows word count when collapsed and non-streaming.
- Uses animated visibility transitions for smooth expand/collapse behavior.

```mermaid
sequenceDiagram
participant VM as "ChatViewModel"
participant TS as "ThinkingSection"
VM->>TS : text=streamingThinking, collapsed=false, streaming=true
Note over TS : Render header with voice waveform and expandable body
VM->>TS : text=streamingThinking, collapsed=true, streaming=false
Note over TS : Collapse body after answer starts, show word count
```

**Updated** Enhanced with voice waveform indicators, improved word counting, and better animation transitions.

**Diagram sources**
- [ThinkingSection.kt:47-136](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L47-L136)
- [ChatViewModel.kt:180-206](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L206)

**Section sources**
- [ThinkingSection.kt:1-136](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L1-L136)

## Dependency Analysis
The Thinking Trace System has clear, layered dependencies:
- ChatViewModel depends on ReasoningLevel for sampling and timeouts, and on StreamPartitioner for parsing.
- AppSettings persists the selected reasoning level and exposes it to the UI.
- SettingsScreen binds user choices to AppSettings.
- ThinkingSection consumes streaming state produced by ChatViewModel.

```mermaid
graph LR
RL["ReasoningLevel"] --> VM["ChatViewModel"]
SP["StreamPartitioner"] --> VM
AS["AppSettings"] --> VM
SS["SettingsScreen"] --> AS
VM --> TS["ThinkingSection"]
```

**Diagram sources**
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)
- [StreamPartitioner.kt:14-139](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L139)
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [SettingsScreen.kt:55-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L55-L77)
- [ThinkingSection.kt:47-136](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L47-L136)

**Section sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)

## Performance Considerations
- Wall-clock caps: Each reasoning level sets a timeout (e.g., 15s for QUICK, up to 300s for DEEP). Exceeding the limit produces a timeout error and prevents runaway generation.
- Token budgets: Thinking and answer budgets scale with reasoning depth. Higher budgets increase memory usage and generation time but can improve reasoning quality.
- Sampling parameters: QUICK uses lower temperature and different penalties for faster, more deterministic outputs; other levels use higher temperature and broader top-p/top-k for richer reasoning.
- Streaming deltas: StreamPartitioner emits incremental deltas to minimize UI recomposition overhead.
- Battery-aware downgrade: Automatically reduces complexity under low battery to preserve responsiveness and conserve energy.
- Assistant prefix optimization: New assistantPrefix method ensures proper thinking block formatting without additional processing overhead.

## Troubleshooting Guide
Common issues and resolutions:
- No thinking displayed: Ensure thinkingEnabled is true for the selected level and that the model output includes a closing delimiter. Verify StreamPartitioner is constructed with thinkingEnabled matching the level.
- Partial delimiter flash: StreamPartitioner hides partial delimiters; if you see fragments, confirm chunk sizes and that hidePartialDelimiter is invoked before rendering.
- Timed out generation: Increase wallClockSeconds for the chosen level or reduce token budgets. Check for network or device constraints affecting generation speed.
- Battery downgrade unexpected: If DEEP is selected and battery is below 20% while unplugged, the system downgrades to EXTENDED. Recharge or switch to STANDARD/EXTENDED explicitly.
- XML tag issues: Ensure the model supports XML-style thinking tags (`<think>` and `</think>`) rather than the previous pipe-delimited format.

**Updated** Added guidance for XML tag compatibility and improved troubleshooting for the enhanced delimiter system.

**Section sources**
- [StreamPartitioner.kt:61-119](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L61-L119)
- [ChatViewModel.kt:180-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L234)

## Conclusion
The Thinking Trace System provides a robust, configurable approach to chain-of-thought processing. ReasoningLevel controls depth and performance characteristics with enhanced assistant prefix handling for Qwen3.5-based models, StreamPartitioner reliably separates thinking from answers even under streaming and edge cases with improved delimiter detection, and ChatViewModel integrates battery-aware optimization, timeouts, and UI state management. Users can tailor reasoning depth through SettingsScreen, and the UI presents thinking traces in a clean, collapsible format with voice waveform indicators. Together, these components deliver high-quality, adaptive reasoning traces while respecting device constraints and user preferences.