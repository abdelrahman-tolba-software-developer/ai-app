# Settings Propagation Flow

<cite>
**Referenced Files in This Document**
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [SettingsScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [StreamPartitioner.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt)
- [ChatModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt)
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
This document explains how configuration changes propagate through the application, from the Settings UI to runtime behavior. It focuses on:
- The end-to-end path: Settings UI → AppSettings.update() → SettingsStore.save() → downstream consumers (ChatViewModel and related components).
- How reasoning level changes affect stream partitioning and battery-aware optimizations.
- Validation and default handling for settings.
- Thread-safety considerations for concurrent access and updates.
- Practical guidance for adding new settings and ensuring they propagate correctly.

Note: The current implementation persists settings via a JSON file and does not use reactive streams such as StateFlow. Reactive-like updates are achieved by re-reading settings and refreshing dependent components when values change.

## Project Structure
The settings propagation flow spans several modules:
- Settings model and persistence live under shared settings.
- The dependency graph and global entry points live in AppGraph.
- The Compose Settings screen drives user changes.
- ChatViewModel consumes settings during turn execution and applies battery-aware logic.
- ReasoningLevel defines budgets and sampling parameters; StreamPartitioner splits thinking vs answer based on reasoning mode.

```mermaid
graph TB
subgraph "UI Layer"
SS["SettingsScreen<br/>Compose"]
end
subgraph "Graph & Persistence"
AG["AppGraph<br/>init/updateSettings"]
ST["SettingsStore<br/>load/save"]
AS["AppSettings<br/>data class"]
end
subgraph "Runtime Behavior"
VM["ChatViewModel<br/>send(), refreshSettings()"]
RL["ReasoningLevel<br/>budgets + params"]
SP["StreamPartitioner<br/>thinking vs answer"]
end
SS --> AG
AG --> ST
ST --> AS
AG --> VM
VM --> RL
VM --> SP
```

**Diagram sources**
- [SettingsScreen.kt:37-45](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L37-L45)
- [AppGraph.kt:56-94](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L94)
- [AppSettings.kt:10-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L43)
- [ChatViewModel.kt:73-91](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L73-L91)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)

**Section sources**
- [SettingsScreen.kt:37-45](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L37-L45)
- [AppGraph.kt:56-94](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L94)
- [AppSettings.kt:10-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L43)

## Core Components
- AppSettings: Serializable data class holding active model, reasoning level, web search toggle, large-model visibility, and first-launch flag. Provides safe accessors that fall back to defaults.
- SettingsStore: Reads/writes settings.json using Okio FileSystem and kotlinx.serialization. On load failure, returns defaults.
- AppGraph: Initializes SettingsStore, exposes settings() and updateSettings(next), and coordinates side effects like search provider selection and chat RAG augmentation.
- ChatViewModel: Consumes settings at send time, applies battery guard for DEEP reasoning, and uses StreamPartitioner to split thinking vs answer.
- ReasoningLevel: Enum with token budgets, wall-clock caps, and TurnParams mapping. Unknown names fall back to STANDARD.
- StreamPartitioner: Splits raw assistant output into thinking and answer based on delimiters; behavior depends on whether thinking is enabled.

Key responsibilities:
- Persistence and defaults: AppSettings + SettingsStore.
- Global coordination: AppGraph.
- Runtime behavior: ChatViewModel, ReasoningLevel, StreamPartitioner.

**Section sources**
- [AppSettings.kt:10-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L43)
- [AppGraph.kt:56-94](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L94)
- [ChatViewModel.kt:73-91](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L73-L91)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)

## Architecture Overview
The settings propagation follows a clear write path and a read path:
- Write path: User interacts with SettingsScreen → update(next) → AppGraph.updateSettings(next) → SettingsStore.save(settings).
- Read path: Consumers call AppGraph.settings() or read settings fields directly; ChatViewModel reads settings.reasoning and settings.webSearchEnabled at send time.

There is no reactive stream (e.g., StateFlow) for settings in this codebase. Instead, components re-read settings when needed or explicitly refresh after an update.

```mermaid
sequenceDiagram
participant UI as "SettingsScreen"
participant Graph as "AppGraph"
participant Store as "SettingsStore"
participant Model as "AppSettings"
participant VM as "ChatViewModel"
UI->>Graph : updateSettings(next)
Graph->>Store : save(next)
Store-->>Model : persist AppSettings to settings.json
UI->>VM : refreshSettings()
VM->>Graph : settings()
Graph-->>VM : AppSettings
VM->>VM : apply reasoning + battery guard
VM->>VM : build StreamPartitioner per level
```

**Diagram sources**
- [SettingsScreen.kt:41-45](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L41-L45)
- [AppGraph.kt:92-94](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L92-L94)
- [AppSettings.kt:22-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L22-L43)
- [ChatViewModel.kt:73-91](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L73-L91)

## Detailed Component Analysis

### Settings UI to Persistence Path
- SettingsScreen maintains a local mutableStateOf(AppGraph.settings()) for display.
- When a user selects a new value, update(next) writes the new state locally, calls AppGraph.updateSettings(next), and triggers AppGraph.chat.refreshSettings().
- AppGraph.updateSettings delegates to SettingsStore.save, which serializes AppSettings to settings.json.

Implications:
- UI reflects changes immediately via local state.
- Persistence happens synchronously on the calling thread.
- Downstream components must refresh to pick up new values.

```mermaid
flowchart TD
Start(["User taps setting"]) --> UpdateLocal["Update local settings state"]
UpdateLocal --> Persist["AppGraph.updateSettings(next)"]
Persist --> Save["SettingsStore.save(settings)"]
Save --> Refresh["AppGraph.chat.refreshSettings()"]
Refresh --> End(["Consumers re-read settings"])
```

**Diagram sources**
- [SettingsScreen.kt:41-45](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L41-L45)
- [AppGraph.kt:92-94](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L92-L94)
- [AppSettings.kt:22-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L22-L43)

**Section sources**
- [SettingsScreen.kt:37-45](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L37-L45)
- [AppGraph.kt:92-94](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L92-L94)
- [AppSettings.kt:22-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L22-L43)

### Reactive Settings Architecture Note
- The current design does not use StateFlow or other reactive streams for settings.
- Updates are persisted and then consumed by explicit refresh or re-read patterns.
- For real-time propagation today, components should:
  - Re-read settings via AppGraph.settings() where appropriate.
  - Call refresh hooks (e.g., ChatViewModel.refreshSettings) when settings change.

[No sources needed since this section clarifies architecture without analyzing specific files]

### Reasoning Level Changes and Stream Partitioning
- SettingsScreen allows selecting a default reasoning level stored in AppSettings.reasoningLevel.
- ChatViewModel.send() reads settings.reasoning and applies a battery guard: if DEEP and battery < 20% while unplugged, it downgrades to EXTENDED and shows a toast.
- StreamPartitioner receives thinkingEnabled derived from the effective reasoning level to decide whether to split output into thinking vs answer.

```mermaid
flowchart TD
A["SettingsScreen sets reasoningLevel"] --> B["AppGraph.updateSettings -> SettingsStore.save"]
B --> C["ChatViewModel.send() reads settings.reasoning"]
C --> D{"Is level DEEP?"}
D --> |Yes| E["Check battery < 20% and not charging"]
E --> |True| F["Downgrade to EXTENDED + show toast"]
E --> |False| G["Keep DEEP"]
D --> |No| G
F --> H["Build StreamPartitioner(thinkingEnabled = true/false)"]
G --> H
H --> I["Split tokens into thinking vs answer"]
```

**Diagram sources**
- [SettingsScreen.kt:55-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L55-L77)
- [ChatViewModel.kt:73-91](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L73-L91)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)

**Section sources**
- [SettingsScreen.kt:55-77](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L55-L77)
- [ChatViewModel.kt:73-91](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L73-L91)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)

### Settings Validation and Default Handling
- AppSettings provides safe accessors that fall back to known defaults:
  - activeModel falls back to BONSAI_4B if parsing fails.
  - reasoning falls back to STANDARD if the name is unknown.
- SettingsStore.load() returns a fresh AppSettings() on any exception, ensuring the app never starts with null or invalid settings.
- ReasoningLevel.of(name) returns STANDARD for unknown names.

Validation summary:
- Serialization ignores unknown keys.
- File-level errors degrade to defaults.
- Enum resolution degrades to STANDARD.

**Section sources**
- [AppSettings.kt:10-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L43)
- [ReasoningLevel.kt:78-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L78-L82)

### Settings Change Listeners and Component Reconfiguration Patterns
Current pattern:
- SettingsScreen.update(next) performs three steps:
  1) Update local UI state.
  2) Persist via AppGraph.updateSettings(next).
  3) Trigger AppGraph.chat.refreshSettings() so the ViewModel can re-read settings and adjust behavior.

For components that need to react to settings changes:
- Re-read settings via AppGraph.settings() where appropriate.
- Use explicit refresh methods exposed by view models (e.g., refreshSettings).
- Avoid relying on implicit reactivity; ensure each consumer knows when to refresh.

Example references:
- SettingsScreen.update(next) and refreshSettings call.
- ChatViewModel.reads settings.reasoning and settings.webSearchEnabled at send time.

**Section sources**
- [SettingsScreen.kt:41-45](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L41-L45)
- [ChatViewModel.kt:73-91](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L73-L91)

### Thread Safety Considerations
- SettingsStore.save() writes to disk synchronously on the caller’s thread.
- SettingsStore.load() reads from disk synchronously.
- AppGraph.settings() calls load() on demand.
- There is no explicit locking or coroutine scoping around settings I/O in the current code.

Recommendations:
- Perform heavy I/O off the main thread.
- If multiple threads may update settings concurrently, serialize writes (e.g., a single writer coroutine) and avoid concurrent reads/writes to the same file.
- Keep UI updates on the main thread; do blocking I/O elsewhere.

[No sources needed since this section provides general guidance]

### Adding New Settings: Step-by-Step Guidance
To add a new setting and ensure proper propagation:
1. Define the field in AppSettings with a sensible default.
2. Ensure SettingsStore.load() and save() handle the new field (serialization handles it automatically).
3. Expose a UI control in SettingsScreen that calls update(next) with the new field.
4. Identify all consumers that depend on the new setting:
   - Add refresh logic in those consumers (e.g., call refreshSettings or re-read settings).
   - If the setting affects runtime behavior (like reasoning or search), ensure ChatViewModel or relevant services reconfigure accordingly.
5. Validate defaults and unknown values:
   - Provide fallbacks in accessors similar to activeModel and reasoning.
6. Test:
   - Verify persistence across restarts.
   - Verify that changing the setting updates behavior without crashes.

**Section sources**
- [AppSettings.kt:10-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L43)
- [SettingsScreen.kt:41-45](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L41-L45)
- [ChatViewModel.kt:73-91](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L73-L91)

## Dependency Analysis
High-level dependencies among settings-related components:

```mermaid
classDiagram
class AppSettings {
+activeModelId : String
+reasoningLevel : String
+webSearchEnabled : Boolean
+showLargeModels : Boolean
+firstLaunchDone : Boolean
+activeModel : BonsaiModelId
+reasoning : ReasoningLevel
}
class SettingsStore {
+load() AppSettings
+save(settings) void
}
class AppGraph {
+settings() AppSettings
+updateSettings(next) void
+setSearchEnabled(enabled) void
}
class ChatViewModel {
+send(text, overrideSearchEnabled) void
+refreshSettings() void
}
class ReasoningLevel {
+toTurnParams() TurnParams
+of(value) ReasoningLevel
}
class StreamPartitioner {
+push(chunk) Delta
+finish() Pair<String,String>
}
AppGraph --> SettingsStore : "uses"
AppGraph --> ChatViewModel : "owns"
ChatViewModel --> ReasoningLevel : "reads"
ChatViewModel --> StreamPartitioner : "builds"
SettingsStore --> AppSettings : "serializes"
```

**Diagram sources**
- [AppSettings.kt:10-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L43)
- [AppGraph.kt:56-94](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L94)
- [ChatViewModel.kt:73-91](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L73-L91)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)

**Section sources**
- [AppSettings.kt:10-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L43)
- [AppGraph.kt:56-94](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L94)
- [ChatViewModel.kt:73-91](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L73-L91)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)

## Performance Considerations
- Disk I/O: SettingsStore.load/save perform synchronous file operations. Avoid calling these on the main thread in tight loops.
- StreamPartitioner rescans accumulated text per chunk; keep chunk sizes small and avoid excessive recomposition in UI.
- Battery guard checks occur at send time; they are lightweight but should not be called unnecessarily outside send flows.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Settings not applied after restart:
  - Verify SettingsStore.save() completes without exceptions.
  - Confirm AppSettings serialization includes the new field.
- Reasoning level appears wrong:
  - Check ReasoningLevel.of(name) fallback to STANDARD for unknown names.
  - Ensure SettingsScreen stores the correct enum name string.
- Battery downgrade not happening:
  - Confirm ChatViewModel.apply battery guard logic before sending.
  - Verify platform battery info availability.
- Thinking vs answer not splitting:
  - Ensure StreamPartitioner is constructed with thinkingEnabled matching the effective reasoning level.
  - Verify delimiter detection in StreamPartitioner.

**Section sources**
- [AppSettings.kt:22-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L22-L43)
- [ReasoningLevel.kt:78-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L78-L82)
- [ChatViewModel.kt:73-91](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L73-L91)
- [StreamPartitioner.kt:14-138](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L14-L138)

## Conclusion
The settings propagation flow is straightforward and robust:
- UI changes are persisted immediately and reflected locally.
- Consumers re-read settings or call refresh hooks to adopt new values.
- Reasoning levels influence token budgets, sampling parameters, and stream partitioning.
- Battery-aware logic ensures safer operation on low power.
- Defaults and validation provide resilience against malformed or missing settings.

For future enhancements, consider introducing reactive streams (e.g., StateFlow) to eliminate manual refresh calls and reduce coupling between UI and consumers.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Data Models Summary
- AppSettings fields:
  - activeModelId: String (default BONSAI_4B)
  - reasoningLevel: String (default STANDARD)
  - webSearchEnabled: Boolean (default false)
  - showLargeModels: Boolean (default false)
  - firstLaunchDone: Boolean (default false)
- StoredMessage includes reasoningLevel for auditability.

**Section sources**
- [AppSettings.kt:10-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L20)
- [ChatModels.kt:14-25](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L14-L25)