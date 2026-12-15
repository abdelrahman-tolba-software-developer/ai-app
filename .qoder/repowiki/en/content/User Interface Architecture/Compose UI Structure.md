# Compose UI Structure

<cite>
**Referenced Files in This Document**
- [App.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt)
- [MainActivity.kt](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt)
- [ChatScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt)
- [MessageBubble.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt)
- [ThinkingSection.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt)
- [ModelPickerScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt)
- [DownloadProgressScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/DownloadProgressScreen.kt)
- [SettingsScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [StreamPartitioner.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt)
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
This document explains the Jetpack Compose UI structure for Bonsai Chat, focusing on the composable hierarchy rooted at App.kt, screen routing via a simple state machine, and the chat, model management, and settings screens. It also documents streaming message display, thinking trace visualization with partitioned content rendering, user interaction patterns, reactive state updates, and performance considerations for smooth scrolling and real-time updates.

## Project Structure
The UI lives in shared code and is rendered by platform entry points. The Android entry point initializes platform bootstrap and sets the Compose content to the shared App composable.

```mermaid
graph TB
MainActivity["Android MainActivity<br/>initializes platform and renders App"] --> App["App (root navigation container)"]
App --> ModelPicker["ModelPickerScreen"]
App --> DownloadProgress["DownloadProgressScreen"]
App --> Chat["ChatScreen"]
App --> Settings["SettingsScreen"]
Chat --> MessageBubble["MessageBubble"]
Chat --> ThinkingSection["ThinkingSection"]
Chat --> StreamingRow["StreamingRow (internal)"]
```

**Diagram sources**
- [MainActivity.kt:17-23](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L17-L23)
- [App.kt:37-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L37-L100)
- [ChatScreen.kt:53-228](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L228)
- [MessageBubble.kt:23-96](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L23-L96)
- [ThinkingSection.kt:32-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L32-L85)

**Section sources**
- [MainActivity.kt:1-35](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L35)
- [App.kt:1-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L1-L107)

## Core Components
- Root navigation container: App composable holds a single enum-based screen state and renders one of four screens: MODEL, DOWNLOAD, CHAT, SETTINGS. It also wires first-launch auto-download and automatic unlock of CHAT when the active model download completes.
- Chat screen: Displays conversation history, streaming assistant output, reasoning-level selection, per-message search override, and stop generation. Uses LazyColumn with stable keys and targeted recomposition discipline.
- Thinking trace: Partitioned into a collapsible “thinking” section and the final answer using StreamPartitioner logic; ThinkingSection renders it with animated visibility and scrollable content.
- Model management: ModelPickerScreen lists models filtered by device RAM, shows live download states, and supports pausing/resuming downloads. DownloadProgressScreen provides detailed progress, pause/resume/retry, and discard controls.
- Settings: Reasoning level default, global web search toggle, large-model visibility, and per-model storage management.

Key reactive state flows are driven by StateFlow from repositories and view models exposed through AppGraph.

**Section sources**
- [App.kt:29-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L29-L100)
- [ChatScreen.kt:45-228](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L45-L228)
- [ThinkingSection.kt:27-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L27-L85)
- [ModelPickerScreen.kt:44-129](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L44-L129)
- [DownloadProgressScreen.kt:28-123](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/DownloadProgressScreen.kt#L28-L123)
- [SettingsScreen.kt:32-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L32-L156)

## Architecture Overview
At runtime, the Android shell boots the shared App graph and renders the root composable. App observes repository StateFlows and drives a simple screen state machine. Screens call back into AppGraph services (settings, download repo, chat view model) to mutate state and trigger side effects.

```mermaid
sequenceDiagram
participant Shell as "MainActivity"
participant App as "App (root)"
participant Graph as "AppGraph"
participant Repo as "Repositories / VMs"
participant Screen as "Screens"
Shell->>App : setContent { App() }
App->>Graph : init()
App->>Repo : collectAsState(downloadRepo.states)
App->>Repo : collectAsState(activeModel)
App->>Screen : render current AppScreen
Screen->>Graph : updateSettings / refreshSettings
Screen->>Repo : start/pause/delete downloads
Screen->>Repo : send(message), stopGeneration
Repo-->>Screen : StateFlow updates -> recomposition
```

**Diagram sources**
- [MainActivity.kt:17-23](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L17-L23)
- [App.kt:37-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L37-L100)
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [ChatScreen.kt:53-228](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L228)

## Detailed Component Analysis

### Root Navigation Container: App
- Maintains a single `screen` variable of type `AppScreen`.
- Initializes AppGraph once, collects download states and active model, and decides initial screen based on whether the active model is ready.
- Auto-starts download on first launch over unmetered networks and transitions to DOWNLOAD.
- When the active model becomes READY, automatically navigates to CHAT after a short delay to let the Completed state render.
- Delegates to ModelPickerScreen, DownloadProgressScreen, ChatScreen, and SettingsScreen with appropriate callbacks.

```mermaid
flowchart TD
Start([App]) --> Init["Init AppGraph<br/>collect download states + active model"]
Init --> Decide{"Active model ready?"}
Decide --> |Yes| ShowChat["Show CHAT"]
Decide --> |No| ShowModel["Show MODEL"]
ShowModel --> Continue{"User taps Continue"}
Continue --> |Ready| ShowChat
Continue --> |Not ready| ShowDownload["Show DOWNLOAD"]
ShowDownload --> Ready{"Status == READY?"}
Ready --> |Yes| Delay["Delay briefly"] --> ShowChat
Ready --> |No| StayDownload["Stay on DOWNLOAD"]
ShowChat --> Settings["Open Settings"]
ShowChat --> Downloads["Open Downloads"]
ShowChat --> Models["Manage Models"]
```

**Diagram sources**
- [App.kt:37-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L37-L100)

**Section sources**
- [App.kt:29-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L29-L100)

### Chat Screen: Streaming Messages and Thinking Trace
- Reads UI state from the chat view model via StateFlow and keeps the newest row visible during streaming by animating to the last item.
- Renders finished messages as immutable items keyed by timestamp, role, and content length to minimize recompositions.
- Streaming row displays thinking and answer segments; toggles thinking collapse state and shows error text if present.
- Provides reasoning level chips that update settings and refresh the chat configuration.
- Per-chat web search override toggled via an AssistChip; input field and Send/Stop buttons control sending and stopping generation.

```mermaid
classDiagram
class ChatScreen {
+onManageModels()
+onOpenSettings()
+onOpenDownloads()
}
class StreamingRow {
+thinking : String
+answer : String
+collapsed : Boolean
+onToggleThinking()
+error : String?
}
class ThinkingSection {
+text : String
+collapsed : Boolean
+streaming : Boolean
+onToggle()
}
class MessageBubble {
+message : StoredMessage
+thinkingCollapsed : Boolean
+onToggleThinking()
}
ChatScreen --> StreamingRow : "renders while generating"
StreamingRow --> ThinkingSection : "shows thinking"
StreamingRow --> MessageBubble : "shows answer"
```

**Diagram sources**
- [ChatScreen.kt:53-228](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L228)
- [ThinkingSection.kt:32-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L32-L85)
- [MessageBubble.kt:23-96](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L23-L96)

**Section sources**
- [ChatScreen.kt:45-228](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L45-L228)
- [ThinkingSection.kt:27-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L27-L85)
- [MessageBubble.kt:19-118](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L19-L118)

### Thinking Trace Partitioning
- StreamPartitioner splits a raw token stream into a reasoning trace and the final answer. It tracks delimiters and maintains last known partitions so each chunk can be processed incrementally.
- Tests verify behavior for plain thinking then answer, marker split across chunks, open tag stripping, and delta reassembly.

```mermaid
flowchart TD
Push(["push(chunk)"]) --> Accumulate["Append to buffer"]
Accumulate --> Scan["Scan for delimiter(s)"]
Scan --> Found{"Delimiter found?"}
Found --> |Yes| Split["Compute new thinking/answer deltas"]
Found --> |No| Wait["Wait for more chunks"]
Split --> Emit["Emit Delta(thinking, answer)"]
Emit --> Update["Update lastThinking/lastAnswer"]
Update --> Push
Wait --> Push
```

**Diagram sources**
- [StreamPartitioner.kt:1-38](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L38)

**Section sources**
- [StreamPartitioner.kt:1-38](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L38)

### Model Management: Picker and Progress
- ModelPickerScreen lists models filtered by device RAM, shows recommended badge, size, RAM requirement, and speculative-decoding readiness. Each card shows live download status, progress, pause/resume/retry actions, and preflight errors. A switch toggles visibility of large models.
- DownloadProgressScreen shows determinate or indeterminate progress, MB/s, ETA, verification status, failure details, and controls to pause/resume/retry/cancel-and-delete.

```mermaid
sequenceDiagram
participant User as "User"
participant Picker as "ModelPickerScreen"
participant Repo as "DownloadRepository"
participant Progress as "DownloadProgressScreen"
User->>Picker : Select model
Picker->>Repo : start(model)
Repo-->>Picker : states flow updates
User->>Picker : Tap Continue
Picker->>Progress : Navigate (if not ready)
Progress->>Repo : pause/resume/retry/discard
Repo-->>Progress : events -> progress/ETA/status
```

**Diagram sources**
- [ModelPickerScreen.kt:44-129](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L44-L129)
- [DownloadProgressScreen.kt:28-123](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/DownloadProgressScreen.kt#L28-L123)

**Section sources**
- [ModelPickerScreen.kt:44-225](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L44-L225)
- [DownloadProgressScreen.kt:28-141](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/DownloadProgressScreen.kt#L28-L141)

### Settings Screen
- Allows changing default reasoning level, enabling/disabling internet search, showing large models, and managing per-model storage (use, delete, download/resume).
- Updates settings through AppGraph and refreshes chat configuration accordingly.

**Section sources**
- [SettingsScreen.kt:32-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L32-L156)

## Dependency Analysis
UI components depend on AppGraph for settings, download repository, and chat view model. AppGraph wires repositories, engine, and search provider, and exposes convenience functions used by screens.

```mermaid
graph LR
App["App"] --> ModelPicker["ModelPickerScreen"]
App --> DownloadProgress["DownloadProgressScreen"]
App --> Chat["ChatScreen"]
App --> Settings["SettingsScreen"]
Chat --> MessageBubble["MessageBubble"]
Chat --> ThinkingSection["ThinkingSection"]
ModelPicker --> AppGraph["AppGraph"]
DownloadProgress --> AppGraph
Settings --> AppGraph
Chat --> AppGraph
AppGraph --> Repos["DownloadRepository / ChatRepository / SettingsStore"]
AppGraph --> Engine["LlmEngine"]
```

**Diagram sources**
- [App.kt:37-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L37-L100)
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)

## Performance Considerations
- Stable keys and immutability: Finished messages use stable keys derived from timestamp, role, and content length, ensuring only changed rows recompose.
- Targeted streaming recomposition: Streaming row uses two mutable strings for thinking and answer so token deltas only rebuild the affected Text nodes.
- Scroll-to-bottom during streaming: Animated scroll to the last item ensures the newest content stays visible without full list recomposition.
- Collapsible thinking: ThinkingSection collapses by default and expands on demand, limiting layout cost for long traces.
- Lazy lists: Conversation list uses LazyColumn to virtualize items for large histories.
- Memory pressure handling: AppGraph unloads the model on memory pressure to keep the app responsive under low memory conditions.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- First launch does not auto-download: Ensure network is unmetered and firstLaunchDone flag is false; check AppGraph.firstLaunchAutoStart behavior.
- Chat remains locked after download: Verify active model status reaches READY; App transitions to CHAT after a brief delay.
- Streaming text not updating: Confirm StateFlow emissions from the chat view model and that StreamingRow receives updated thinking/answer strings.
- Thinking trace not collapsing/expanding: Check ThinkingSection collapsed state and toggle callback wiring in ChatScreen and MessageBubble.
- Download stuck or failed: Inspect DownloadEvent types (Progress, Verifying, Failed) and retryable flag; use pause/resume/retry controls.

**Section sources**
- [App.kt:51-66](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L51-L66)
- [DownloadProgressScreen.kt:50-123](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/DownloadProgressScreen.kt#L50-L123)
- [ChatScreen.kt:67-79](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L67-L79)

## Conclusion
Bonsai Chat’s Compose UI follows a simple, robust pattern: a single-state root container routes between four screens, screens observe repository StateFlows, and interactions mutate state through AppGraph services. Streaming and thinking traces are optimized for frequent updates, while lazy lists and stable keys ensure smooth scrolling for large conversations. The design scales cleanly for additional screens and custom composables.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Guidelines for Adding New Screens
- Add a new enum value to AppScreen and a branch in App’s when expression.
- Create a composable in the appropriate ui package folder.
- Use AppGraph to read/write settings and trigger side effects.
- Keep local UI state minimal; prefer StateFlow-backed state from repositories/view models.
- Provide clear callbacks for navigation and actions.

**Section sources**
- [App.kt:29-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L29-L100)

### Implementing Custom Composables
- Prefer small, focused composables (e.g., ThinkingSection, MessageBubble).
- Use Material3 components consistently.
- Animate visibility changes where appropriate (e.g., expand/collapse).
- Avoid heavy work in composition; delegate to view models or coroutines.

**Section sources**
- [ThinkingSection.kt:32-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L32-L85)
- [MessageBubble.kt:23-96](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L23-L96)

### Handling Reactive State Updates
- Observe StateFlow with collectAsState in composables.
- Trigger side effects with LaunchedEffect keyed on relevant state.
- Persist settings via AppGraph.updateSettings and refresh dependent components.

**Section sources**
- [App.kt:41-66](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L41-L66)
- [SettingsScreen.kt:37-45](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L37-L45)

### Consistent Design Patterns
- Enum-driven navigation with explicit callbacks.
- Centralized dependency access via AppGraph.
- Clear separation between UI state and business logic.
- Reusable visual primitives for consistent look and feel.

**Section sources**
- [App.kt:29-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L29-L100)
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)