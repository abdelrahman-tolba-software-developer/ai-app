# Battery Optimization

<cite>
**Referenced Files in This Document**
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [Platform.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
- [SettingsScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt)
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

## Introduction
This document explains the battery-aware optimizations that adapt application behavior based on device power state. It focuses on the reasoning level system that adjusts computational intensity according to battery percentage, charging status, and wall-clock constraints. The documentation covers how the ReasoningLevel enum maps to model configuration parameters, context/token budgets, and sampling settings; platform-specific power monitoring APIs for Android and iOS; automatic downgrades when devices are in low-power conditions; user-configurable settings; and trade-offs between performance and battery life.

## Project Structure
Battery-related logic spans a small set of focused modules:
- Reasoning levels and sampling mapping live in shared common code.
- Platform abstraction exposes battery info across Android and iOS.
- Chat view model applies the battery guard before starting inference.
- Settings persistence and UI expose user controls for reasoning defaults.

```mermaid
graph TB
subgraph "Shared (Kotlin Multiplatform)"
RL["ReasoningLevel.kt"]
AV["AppSettings.kt"]
SS["SettingsScreen.kt"]
VM["ChatViewModel.kt"]
PF["Platform.kt"]
end
subgraph "Android"
PA["Platform.android.kt"]
end
subgraph "iOS"
PI["Platform.ios.kt"]
end
RL --> VM
AV --> VM
SS --> AV
PF --> VM
PF --> PA
PF --> PI
```

**Diagram sources**
- [ReasoningLevel.kt:29-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L29-L82)
- [AppSettings.kt:10-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L20)
- [SettingsScreen.kt:36-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L77)
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [Platform.kt:45-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L51)
- [Platform.android.kt:105-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L111)
- [Platform.ios.kt:154-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L154-L164)

**Section sources**
- [ReasoningLevel.kt:29-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L29-L82)
- [Platform.kt:45-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L51)
- [Platform.android.kt:105-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L111)
- [Platform.ios.kt:154-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L154-L164)
- [AppSettings.kt:10-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L20)
- [SettingsScreen.kt:36-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L77)

## Core Components
- ReasoningLevel: Enumerates reasoning depth with token budgets, wall-clock caps, thinking enablement, and MTP draft knobs. Maps to TurnParams controlling temperature, top-p, top-k, penalties, repeat window, and max tokens.
- Platform.batteryInfo(): Contract returning current battery percentage and charging state, implemented per platform.
- ChatViewModel: Applies the Deep battery guard before streaming generation, downgrading to Extended when below threshold and unplugged.
- AppSettings and SettingsScreen: Persist and expose the default reasoning level; inform users about the Deep battery guard.

Key responsibilities:
- ReasoningLevel defines quality vs. cost trade-offs via token budgets and sampling parameters.
- Platform provides consistent battery telemetry across Android and iOS.
- ChatViewModel enforces runtime battery policy and communicates changes via UI toast.
- Settings allow users to choose their preferred baseline reasoning level.

**Section sources**
- [ReasoningLevel.kt:29-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L29-L82)
- [Platform.kt:45-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L51)
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [AppSettings.kt:10-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L20)
- [SettingsScreen.kt:36-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L77)

## Architecture Overview
The battery-aware flow integrates user preference, platform telemetry, and engine invocation:

```mermaid
sequenceDiagram
participant User as "User"
participant SS as "SettingsScreen"
participant AS as "AppSettings"
participant VM as "ChatViewModel"
participant PL as "Platform.batteryInfo()"
participant RL as "ReasoningLevel"
participant ENG as "LlmEngine"
User->>SS : Select reasoning level
SS->>AS : Save reasoningLevel
User->>VM : send(text)
VM->>AS : Load settings.reasoning
alt level == DEEP
VM->>PL : Query batteryInfo()
PL-->>VM : {levelPercent, charging}
alt levelPercent < 20 AND NOT charging
VM->>VM : Downgrade to EXTENDED<br/>Set toast
end
end
VM->>RL : toTurnParams()
VM->>ENG : streamTurn(history, params)
Note over VM,ENG : Wall-clock cap enforced by timeout
```

**Diagram sources**
- [SettingsScreen.kt:36-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L77)
- [AppSettings.kt:10-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L20)
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [Platform.kt:45-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L51)
- [ReasoningLevel.kt:55-68](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L55-L68)

## Detailed Component Analysis

### ReasoningLevel and Sampling Mapping
ReasoningLevel encodes:
- Whether chain-of-thought is enabled.
- Thinking and answer token budgets.
- Wall-clock seconds cap.
- MTP draft N maximum (no-op until fork build is enabled).

Sampling mapping:
- QUICK uses lower temperature and answer-only budget.
- STANDARD and above use higher temperature, combined thinking + answer budget, and stronger penalties.

Complexity:
- Budgets scale monotonically across levels, ensuring predictable resource growth.
- Sampling parameter selection is O(1) per level.

Validation:
- Tests assert budgets match plan table, monotonicity, reference sampling values, and tag distinctness.

```mermaid
classDiagram
class ReasoningLevel {
+Boolean thinkingEnabled
+Int thinkingBudgetTokens
+Int answerBudgetTokens
+Int wallClockSeconds
+Int mtpDraftNMax
+toTurnParams()
+stopTags() String[]
}
class TurnParams {
+Float temperature
+Float topP
+Int topK
+Float minP
+Float presencePenalty
+Float repeatPenalty
+Int repeatLastN
+Int maxTokens
+String[] stopTags
}
ReasoningLevel --> TurnParams : "creates"
```

**Diagram sources**
- [ReasoningLevel.kt:29-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L29-L82)

**Section sources**
- [ReasoningLevel.kt:29-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L29-L82)
- [ReasoningLevelTest.kt:10-29](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L10-L29)
- [ReasoningLevelTest.kt:31-75](file://shared/src/commonTest/kotlin/com/bonsai/chat/thinking/ReasoningLevelTest.kt#L31-L75)

### Platform Power Monitoring APIs
Contract:
- BatteryInfo carries levelPercent and charging flags.
- batteryInfo() is declared in common and implemented per platform.

Android implementation:
- Uses BatteryManager to read capacity and charging state.
- Defaults to full charge if unavailable.

iOS implementation:
- Enables battery monitoring on UIDevice, reads level and state.
- Treats simulator -1 as 100% and includes Full state as charging.

```mermaid
flowchart TD
Start(["Call batteryInfo()"]) --> CheckPlatform{"Platform?"}
CheckPlatform --> |Android| A1["Query BatteryManager.capacity"]
A1 --> A2["Read isCharging"]
A2 --> A3["Return BatteryInfo(levelPercent, charging)"]
CheckPlatform --> |iOS| I1["Enable UIDevice batteryMonitoring"]
I1 --> I2["Read batteryLevel and batteryState"]
I2 --> I3["Normalize -1 to 100%"]
I3 --> I4["Return BatteryInfo(levelPercent, charging)"]
```

**Diagram sources**
- [Platform.kt:45-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L51)
- [Platform.android.kt:105-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L111)
- [Platform.ios.kt:154-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L154-L164)

**Section sources**
- [Platform.kt:45-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L51)
- [Platform.android.kt:105-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L111)
- [Platform.ios.kt:154-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L154-L164)

### Automatic Adjustments in Low-Power Conditions
Behavior:
- When the selected level is DEEP and battery is below 20% while not charging, the app automatically downgrades to EXTENDED for that reply.
- A toast informs the user of the downgrade and current battery percentage.
- Generation proceeds with EXTENDED’s budgets and sampling parameters.

Wall-clock enforcement:
- Each turn is wrapped with a timeout equal to the level’s wallClockSeconds, preventing runaway generations.

```mermaid
flowchart TD
S(["send(text)"]) --> L["Load settings.reasoning"]
L --> D{"level == DEEP?"}
D -- No --> T["Proceed with selected level"]
D -- Yes --> B["batteryInfo()"]
B --> C{"levelPercent < 20 AND NOT charging?"}
C -- Yes --> X["Downgrade to EXTENDED<br/>Show toast"]
C -- No --> T
T --> E["Run generation with level.toTurnParams()<br/>and wall-clock cap"]
```

**Diagram sources**
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)

**Section sources**
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)

### User-Configurable Settings
Controls:
- Default reasoning level persisted in AppSettings and selectable in SettingsScreen.
- Web search toggle and large-model visibility are also exposed but do not directly affect battery policy.

Notes:
- The UI documents the Deep battery guard behavior so users understand automatic downgrades.
- SettingsStore persists choices under the models root directory.

**Section sources**
- [AppSettings.kt:10-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L20)
- [SettingsScreen.kt:36-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L77)

## Dependency Analysis
High-level dependencies relevant to battery optimization:

```mermaid
graph LR
RL["ReasoningLevel.kt"] --> VM["ChatViewModel.kt"]
AS["AppSettings.kt"] --> VM
SS["SettingsScreen.kt"] --> AS
PF["Platform.kt"] --> VM
PF --> PA["Platform.android.kt"]
PF --> PI["Platform.ios.kt"]
```

**Diagram sources**
- [ReasoningLevel.kt:29-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L29-L82)
- [AppSettings.kt:10-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L20)
- [SettingsScreen.kt:36-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L77)
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [Platform.kt:45-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L51)
- [Platform.android.kt:105-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L111)
- [Platform.ios.kt:154-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L154-L164)

**Section sources**
- [ReasoningLevel.kt:29-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L29-L82)
- [AppSettings.kt:10-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L20)
- [SettingsScreen.kt:36-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L77)
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [Platform.kt:45-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L51)
- [Platform.android.kt:105-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L105-L111)
- [Platform.ios.kt:154-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L154-L164)

## Performance Considerations
- Token budgets and wall-clock caps scale with reasoning level. Higher levels increase compute and memory usage proportionally.
- QUICK minimizes latency and energy by disabling thinking and using a smaller answer budget.
- STANDARD balances quality and efficiency for typical usage.
- EXTENDED and DEEP provide deeper reasoning at higher cost; DEEP is guarded against low-battery scenarios.
- Sampling parameters influence output diversity and repetition; QUICK uses lower temperature for deterministic responses, while others use higher temperature and penalties.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- If DEEP appears to “not work” on low battery, verify the battery guard is active: below 20% and unplugged triggers an automatic downgrade to EXTENDED and shows a toast.
- If generation times out unexpectedly, check the level’s wallClockSeconds; longer levels have longer timeouts.
- On iOS simulators, battery level may report -1; the implementation normalizes it to 100%, so the guard will not trigger there.
- If settings do not persist, ensure SettingsStore writes succeed under the models root directory.

**Section sources**
- [ChatViewModel.kt:77-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L117)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)
- [Platform.ios.kt:154-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L154-L164)
- [AppSettings.kt:22-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L22-L43)

## Conclusion
The battery-aware optimization centers on a clear separation of concerns:
- ReasoningLevel defines explicit, testable trade-offs between quality and resource use.
- Platform.batteryInfo() abstracts OS-specific power telemetry.
- ChatViewModel enforces runtime policy, automatically downgrading from DEEP to EXTENDED under low-battery conditions and communicating changes to the user.
- Settings expose user control over the default reasoning level, with UI copy explaining the guard.

For optimal outcomes:
- Use QUICK for fast, low-energy replies.
- Use STANDARD for balanced everyday interactions.
- Reserve EXTENDED/DEEP for complex tasks when plugged in or with sufficient battery.
- Keep wall-clock caps aligned with user expectations; longer levels require more time and energy.

[No sources needed since this section summarizes without analyzing specific files]