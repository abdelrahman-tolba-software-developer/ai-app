# Reasoning Level System

<cite>
**Referenced Files in This Document**
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
- [Platform.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
- [ReasoningLevelTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt)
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
This document explains the Reasoning Level configuration system that controls how deeply the AI thinks before answering, balancing quality, latency, and device constraints. It covers the available levels, their token budgets and timing, battery-aware optimization, integration with user settings, practical usage patterns, performance implications, decision logic for fallbacks, and guidance for extending the system.

## Project Structure
The reasoning level system lives in shared Kotlin code and integrates with platform-specific capabilities (battery, memory pressure) and a simple settings store.

```mermaid
graph TB
subgraph "Shared"
RL["ReasoningLevel<br/>token budgets + sampling"]
AS["AppSettings<br/>reasoningLevel string"]
SS["SettingsStore<br/>load/save settings.json"]
PL["Platform API<br/>batteryInfo(), deviceRamGb()"]
end
subgraph "Android"
PA["Platform.android.kt<br/>BatteryManager"]
end
subgraph "iOS"
PI["Platform.ios.kt<br/>UIDevice battery"]
end
AS --> RL
SS --> AS
PL --> RL
PL --> AS
PA --> PL
PI --> PL
```

**Diagram sources**
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)
- [Platform.kt:45-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L52)
- [Platform.android.kt:105-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L111)
- [Platform.ios.kt:154-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L154-L164)

**Section sources**
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [Platform.ios.kt:1-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L165)

## Core Components
- ReasoningLevel: Enumerates reasoning tiers with token budgets, wall-clock caps, thinking enablement, and MTP draft knobs. Provides TurnParams generation and stop tags.
- AppSettings: Persists the user’s preferred reasoning level as a string and exposes a typed ReasoningLevel accessor.
- Platform API: Supplies BatteryInfo and device facts used by higher layers to adapt behavior under power or resource constraints.

Key characteristics per level (from tests and enum):
- QUICK: No thinking trace; lowest latency; answer-only budget.
- STANDARD: Moderate thinking trace; default level.
- EXTENDED: Longer reasoning for harder questions.
- DEEP: Maximum depth; guarded by battery check at call site.

Sampling parameters differ between QUICK and other levels, aligning with model card references.

**Section sources**
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [ReasoningLevelTest.kt:10-29](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L10-L29)
- [ReasoningLevelTest.kt:41-58](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L41-L58)

## Architecture Overview
The system composes three layers:
- Configuration layer: AppSettings stores the user’s chosen level name and resolves it to a ReasoningLevel.
- Capability layer: Platform provides runtime facts such as battery state and RAM.
- Execution layer: ReasoningLevel produces TurnParams consumed by the chat engine.

```mermaid
sequenceDiagram
participant UI as "UI / Caller"
participant Settings as "AppSettings"
participant Store as "SettingsStore"
participant Platform as "Platform"
participant Engine as "Chat Engine"
UI->>Store : load()
Store-->>Settings : AppSettings
UI->>Settings : reasoning (typed)
Settings-->>UI : ReasoningLevel
UI->>Platform : batteryInfo()
Platform-->>UI : BatteryInfo
UI->>Engine : generate(ReasoningLevel.toTurnParams())
Engine-->>UI : tokens streamed
```

**Diagram sources**
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)
- [ReasoningLevel.kt:55-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L55-L82)
- [Platform.kt:45-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L52)

## Detailed Component Analysis

### ReasoningLevel
- Defines four tiers: QUICK, STANDARD, EXTENDED, DEEP.
- Each tier configures:
  - thinkingEnabled: whether chain-of-thought is produced.
  - thinkingBudgetTokens and answerBudgetTokens: token allocation for reasoning vs final answer.
  - wallClockSeconds: maximum allowed time for the turn.
  - mtpDraftNMax: speculative decoding draft count (no-op until fork build).
- toTurnParams():
  - QUICK uses low temperature and answer-only maxTokens.
  - Other levels use reference sampling and combine thinking + answer budgets into maxTokens.
- stopTags(): includes chain-of-thought close, turn end, EOT, and conversation delimiters.
- of(value): safe parsing from persisted string with fallback to STANDARD.

```mermaid
classDiagram
class ReasoningLevel {
+Boolean thinkingEnabled
+Int thinkingBudgetTokens
+Int answerBudgetTokens
+Int wallClockSeconds
+Int mtpDraftNMax
+toTurnParams() TurnParams
+stopTags() String[]
+of(value : String) ReasoningLevel
}
class CotTags {
+THINK_CLOSE
+TURN_END
+EOT_ID
+THINK_OPEN
}
ReasoningLevel --> CotTags : "uses stop tags"
```

**Diagram sources**
- [ReasoningLevel.kt:10-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L10-L27)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)

**Section sources**
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)
- [ReasoningLevelTest.kt:10-29](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L10-L29)
- [ReasoningLevelTest.kt:41-58](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L41-L58)
- [ReasoningLevelTest.kt:60-64](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L60-L64)

### AppSettings and SettingsStore
- AppSettings holds activeModelId, reasoningLevel (string), and feature flags.
- reasoning getter converts stored string to ReasoningLevel via ReasoningLevel.of().
- SettingsStore persists AppSettings to settings.json using kotlinx.serialization and Okio FileSystem.

```mermaid
flowchart TD
Start([Load]) --> Exists{"settings.json exists?"}
Exists --> |Yes| Decode["Deserialize AppSettings"]
Exists --> |No| Default["Create default AppSettings"]
Decode --> Ready(["AppSettings"])
Default --> Ready
```

**Diagram sources**
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)

**Section sources**
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)

### Platform Integration (Battery-Aware Optimization)
- Platform.batteryInfo() returns current battery level and charging state on Android and iOS.
- The DEEP level is documented as guarded by a battery check at the call site; callers should consult BatteryInfo before selecting DEEP.
- Device facts like deviceRamGb() can be used to constrain maximum reasoning depth on lower-memory devices.

```mermaid
flowchart TD
A["Select candidate level"] --> B{"Is DEEP requested?"}
B --> |No| C["Use selected level"]
B --> |Yes| D["Read BatteryInfo(levelPercent, charging)"]
D --> E{"Charging OR level >= threshold?"}
E --> |Yes| F["Allow DEEP"]
E --> |No| G["Fallback to EXTENDED or STANDARD"]
```

[No sources needed since this diagram shows conceptual workflow, not actual code structure]

**Section sources**
- [Platform.kt:45-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L52)
- [Platform.android.kt:105-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L111)
- [Platform.ios.kt:154-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L154-L164)
- [ReasoningLevel.kt:52-53](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L52-L53)

## Dependency Analysis
- AppSettings depends on ReasoningLevel for type-safe access to the configured level.
- ReasoningLevel depends on TurnParams (external to this snippet) and CotTags for stop sequences.
- Platform provides runtime context (battery, RAM) that higher layers may use to adjust the effective level.

```mermaid
graph LR
AS["AppSettings"] --> RL["ReasoningLevel"]
RL --> CT["CotTags"]
AS --> SS["SettingsStore"]
RL -.->|"consumed by"| ENG["Chat Engine (external)"]
PL["Platform"] -.->|"used by caller"| AS
```

**Diagram sources**
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [Platform.kt:45-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L52)

**Section sources**
- [AppSettings.kt:1-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L44)
- [ReasoningLevel.kt:1-83](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L83)
- [Platform.kt:1-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L52)

## Performance Considerations
- Latency and throughput:
  - QUICK minimizes latency by skipping thinking traces and using a smaller maxTokens.
  - STANDARD balances thinking and answer budgets for typical use.
  - EXTENDED increases both thinking and answer budgets, raising latency and memory footprint.
  - DEEP maximizes depth and time allowance; best suited when charging and sufficient resources are available.
- Sampling differences:
  - QUICK uses lower temperature and different penalties compared to other levels.
  - Non-QUICK levels follow reference sampling parameters aligned with model card guidance.
- Token budgets:
  - maxTokens equals answerBudgetTokens for QUICK, and thinkingBudgetTokens + answerBudgetTokens for other levels.
- Wall-clock caps:
  - Each level declares a maximum duration to prevent long-running turns.

Practical guidance:
- Prefer QUICK for quick responses and constrained environments.
- Use STANDARD as the default for general tasks.
- Choose EXTENDED for complex reasoning where extra time is acceptable.
- Reserve DEEP for detailed analysis when charging and adequate memory are present.

**Section sources**
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [ReasoningLevelTest.kt:10-29](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L10-L29)
- [ReasoningLevelTest.kt:41-58](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L41-L58)

## Troubleshooting Guide
- Unknown reasoning level name:
  - ReasoningLevel.of("BOGUS") falls back to STANDARD. Ensure persisted values match known names.
- Unexpected behavior after upgrade:
  - Verify settings.json contains a valid reasoningLevel string.
- High latency or timeouts:
  - Confirm wallClockSeconds for the selected level matches expectations.
  - On low battery, ensure DEEP is not selected unless charging.
- Memory pressure:
  - Use Platform.onMemoryPressure to unload models or downgrade reasoning level when needed.

**Section sources**
- [ReasoningLevelTest.kt:60-64](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L60-L64)
- [Platform.kt:37-40](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L37-L40)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

## Conclusion
The Reasoning Level system provides a clear, test-backed mapping from user preference to concrete generation parameters. It supports battery-aware adaptation and integrates cleanly with a simple settings store. By choosing appropriate levels and guarding DEEP with battery checks, apps can balance response quality, speed, and resource usage across diverse devices.

## Appendices

### Practical Examples

- Configure programmatically:
  - Read AppSettings.reasoning to get the current ReasoningLevel.
  - Convert a string to a level using ReasoningLevel.of(name).
  - Generate TurnParams via level.toTurnParams() before calling the chat engine.

- Respond to low battery warnings:
  - Query Platform.batteryInfo() before selecting DEEP.
  - If not charging and below a threshold, fall back to EXTENDED or STANDARD.

- Adapt to use cases:
  - Quick replies: select QUICK for minimal latency.
  - Detailed analysis: select EXTENDED or DEEP when time and power allow.

- Extend with custom tiers:
  - Add new entries to ReasoningLevel with appropriate budgets and wall-clock caps.
  - Update toTurnParams() if sampling differs from existing branches.
  - Persist new names via AppSettings and handle unknowns gracefully.

- Integrate new device capability detection:
  - Implement additional Platform methods (e.g., thermal state) and use them in selection logic alongside BatteryInfo and deviceRamGb().

[No sources needed since this section provides general guidance]