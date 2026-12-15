# User Interface Architecture

<cite>
**Referenced Files in This Document**
- [MainActivity.kt](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt)
- [iOSApp.swift](file://iosApp/iosApp/iOSApp.swift)
- [MainViewController.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt)
- [App.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt)
- [ChatScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt)
- [MessageBubble.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt)
- [ThinkingSection.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt)
- [ModelPickerScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt)
- [DownloadProgressScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/DownloadProgressScreen.kt)
- [SettingsScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [StreamPartitioner.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt)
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
10. [Appendices](#appendices)

## Introduction
This document explains the user interface architecture of Bonsai Chat, focusing on the Jetpack Compose-based UI that runs on both Android and iOS through a shared Kotlin module. It covers cross-platform screen navigation, StateFlow-driven state management, composables hierarchy, theme system, responsive design patterns, platform-specific bootstrap code, and the chat screen implementation with streaming messages and thinking trace visualization. It also provides guidelines for adding screens, customizing themes, handling platform-specific requirements, accessibility considerations, and performance optimization for smooth scrolling and real-time updates.

## Project Structure
The UI lives primarily in the shared module under `shared/src/commonMain/kotlin/com/bonsai/chat/ui`. Platform entry points are thin shells:
- Android: `MainActivity` initializes the platform bootstrap and renders the shared `App` composable.
- iOS: SwiftUI app hosts a `UIViewRepresentable` wrapping `MainViewController`, which creates the Compose UI.

```mermaid
graph TB
subgraph "Android"
A_Main["MainActivity<br/>Android shell"]
end
subgraph "iOS"
I_App["iOSApp (SwiftUI)"]
I_VC["MainViewController<br/>ComposeUIViewController"]
end
subgraph "Shared UI"
S_App["App<br/>Navigation + Theme"]
S_Chat["ChatScreen"]
S_Bubble["MessageBubble"]
S_Think["ThinkingSection"]
S_Model["ModelPickerScreen"]
S_Download["DownloadProgressScreen"]
S_Settings["SettingsScreen"]
end
A_Main --> S_App
I_App --> I_VC --> S_App
S_App --> S_Chat
S_App --> S_Model
S_App --> S_Download
S_App --> S_Settings
S_Chat --> S_Bubble
S_Chat --> S_Think
```

**Diagram sources**
- [MainActivity.kt:1-35](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L35)
- [iOSApp.swift:1-31](file://iosApp/iosApp/iOSApp.swift#L1-L31)
- [MainViewController.kt:1-25](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L1-L25)
- [App.kt:1-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L1-L107)
- [ChatScreen.kt:1-278](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L1-L278)
- [MessageBubble.kt:1-118](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L1-L118)
- [ThinkingSection.kt:1-86](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L1-L86)
- [ModelPickerScreen.kt:1-225](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L1-L225)
- [DownloadProgressScreen.kt:1-141](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/DownloadProgressScreen.kt#L1-L141)
- [SettingsScreen.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L1-L156)

**Section sources**
- [MainActivity.kt:1-35](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L35)
- [iOSApp.swift:1-31](file://iosApp/iosApp/iOSApp.swift#L1-L31)
- [MainViewController.kt:1-25](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L1-L25)
- [App.kt:1-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L1-L107)

## Core Components
- App root and navigation:
  - Root composable sets up the dependency graph, observes download states, selects the initial screen based on model readiness, and routes to MODEL, DOWNLOAD, CHAT, or SETTINGS using a simple enum state.
  - Provides a neutral Material3 theme wrapper.
- Chat screen:
  - Streams assistant tokens, partitions them into thinking and answer, shows per-message thinking sections, supports reasoning level selection, web search override, stop generation, and auto-scrolling during streaming.
- Message bubble:
  - Renders user and assistant bubbles, integrates thinking section inside assistant bubbles, displays error text and source chips for RAG citations.
- Thinking section:
  - Collapsible chain-of-thought card with animated visibility, monospace text, scrollable content, and toggle behavior.
- Model picker and download progress:
  - Catalog picker with RAM-aware recommendations, live download states, pause/resume/retry, and cellular network warnings.
  - Dedicated download surface with determinate progress, MB/s, ETA, and discard option.
- Settings:
  - Reasoning default, global web search toggle, large-model visibility, and per-model storage management.

**Section sources**
- [App.kt:1-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L1-L107)
- [ChatScreen.kt:1-278](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L1-L278)
- [MessageBubble.kt:1-118](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L1-L118)
- [ThinkingSection.kt:1-86](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L1-L86)
- [ModelPickerScreen.kt:1-225](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L1-L225)
- [DownloadProgressScreen.kt:1-141](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/DownloadProgressScreen.kt#L1-L141)
- [SettingsScreen.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L1-L156)

## Architecture Overview
The UI is driven by a hand-wired dependency graph (`AppGraph`) that exposes repositories, settings, and a chat view model. Screens observe StateFlow via `collectAsState`, ensuring reactive updates without manual listeners. Navigation is a single enum state within the root composable; no back-stack complexity is required.

```mermaid
sequenceDiagram
participant Android as "Android MainActivity"
participant iOS as "iOS SwiftUI App"
participant VC as "MainViewController"
participant App as "App (root)"
participant VM as "ChatViewModel"
participant Graph as "AppGraph"
Android->>App : setContent { App() }
iOS->>VC : MainViewController()
VC->>App : ComposeUIViewController { App() }
App->>Graph : init()
App->>Graph : collectAsState(downloadRepo.states)
App->>Graph : activeModel()
App->>VM : send(text, overrideSearchEnabled)
VM->>Graph : ensureModelLoaded()
VM-->>App : StateFlow updates (streamingThinking, streamingAnswer, isThinkingCollapsed)
App-->>Android : Render ChatScreen
App-->>iOS : Render ChatScreen
```

**Diagram sources**
- [MainActivity.kt:1-35](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L35)
- [iOSApp.swift:1-31](file://iosApp/iosApp/iOSApp.swift#L1-L31)
- [MainViewController.kt:1-25](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L1-L25)
- [App.kt:1-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L1-L107)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [ChatViewModel.kt:173-206](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L173-L206)

## Detailed Component Analysis

### Root App and Navigation
- Initializes `AppGraph` once per composition.
- Observes download repository states and active model to compute initial screen.
- Auto-starts first-launch download on unmetered networks and transitions to DOWNLOAD screen.
- On completion, transitions to CHAT after a short delay to render Completed state briefly.
- Wraps all screens in a Material3 Scaffold with SnackbarHost and a neutral theme.

```mermaid
flowchart TD
Start(["App()"]) --> Init["AppGraph.init()"]
Init --> Observe["Observe downloadRepo.states and activeModel()"]
Observe --> Decide{"activeModelReady()?"}
Decide --> |Yes| ShowChat["Show CHAT"]
Decide --> |No| ShowModel["Show MODEL"]
ShowModel --> AutoStart{"firstLaunchAutoStart()?"}
AutoStart --> |Yes| ShowDownload["Show DOWNLOAD"]
AutoStart --> |No| Wait["Wait for user action"]
ShowDownload --> Ready{"status == READY?"}
Ready --> |Yes| Delay["Delay 400ms"]
Delay --> ShowChat
Ready --> |No| Stay["Stay on DOWNLOAD"]
ShowChat --> End(["Render ChatScreen"])
```

**Diagram sources**
- [App.kt:1-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L1-L107)

**Section sources**
- [App.kt:1-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L1-L107)

### Chat Screen Implementation
- Reads chat view model state via `collectAsState`.
- Maintains local input text, per-message thinking expand/collapse set, and lazy list state.
- Auto-scrolls to the newest item while streaming.
- Displays empty state, message list, streaming row, search notice, reasoning level chips, web search override chip, input field, and Stop/Send buttons.
- StreamingRow composes ThinkingSection and an assistant bubble for the current answer, plus error display.

```mermaid
classDiagram
class ChatScreen {
+onManageModels()
+onOpenSettings()
+onOpenDownloads()
-input : String
-searchOverride : Boolean?
-expandedThinking : List<String>
-listState : LazyListState
-settings : AppSettings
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
+onToggleThinking()
+thinkingCollapsed : Boolean
}
ChatScreen --> StreamingRow : "renders"
StreamingRow --> ThinkingSection : "shows thinking"
StreamingRow --> MessageBubble : "shows answer"
```

**Diagram sources**
- [ChatScreen.kt:1-278](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L1-L278)
- [ThinkingSection.kt:1-86](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L1-L86)
- [MessageBubble.kt:1-118](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L1-L118)

**Section sources**
- [ChatScreen.kt:1-278](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L1-L278)

### Thinking Trace Visualization
- The stream partitioner splits incoming tokens into thinking and answer segments based on delimiters and markers.
- The view model streams chunks, updates streaming fields, and auto-collapses thinking once the answer begins.
- The UI renders thinking as a collapsible monospace block with animation and scroll.

```mermaid
flowchart TD
Chunk["GenEvent.Chunk received"] --> Push["partitioner.push(text)"]
Push --> UpdateState["Update streamingThinking / streamingAnswer"]
UpdateState --> CollapseCheck{"answer not empty?"}
CollapseCheck --> |Yes| SetCollapsed["isThinkingCollapsed = true"]
CollapseCheck --> |No| KeepCollapsed["Keep previous collapse state"]
SetCollapsed --> Render["Render ThinkingSection + Answer Bubble"]
KeepCollapsed --> Render
```

**Diagram sources**
- [StreamPartitioner.kt:1-38](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L38)
- [ChatViewModel.kt:173-206](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L173-L206)
- [ThinkingSection.kt:1-86](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L1-L86)

**Section sources**
- [StreamPartitioner.kt:1-38](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/StreamPartitioner.kt#L1-L38)
- [ChatViewModel.kt:173-206](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L173-L206)
- [ThinkingSection.kt:1-86](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L1-L86)

### Model Picker and Download Progress
- ModelPickerScreen lists models filtered by device RAM, shows recommended badge, size/RAM info, and live download states.
- Handles cellular network confirmation before starting downloads.
- DownloadProgressScreen shows determinate progress, MB/s, ETA, pause/resume/retry, and discard options.

```mermaid
sequenceDiagram
participant User as "User"
participant Picker as "ModelPickerScreen"
participant Repo as "DownloadRepository"
participant Progress as "DownloadProgressScreen"
User->>Picker : Select model
Picker->>Repo : start(model)
Repo-->>Picker : states.collectAsState updates
Picker->>Progress : Navigate to DOWNLOAD
Progress->>Repo : pause/resume/discard
Repo-->>Progress : events (Progress, Verifying, Failed)
Progress-->>User : Updated progress and controls
```

**Diagram sources**
- [ModelPickerScreen.kt:1-225](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L1-L225)
- [DownloadProgressScreen.kt:1-141](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/DownloadProgressScreen.kt#L1-L141)

**Section sources**
- [ModelPickerScreen.kt:1-225](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L1-L225)
- [DownloadProgressScreen.kt:1-141](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/DownloadProgressScreen.kt#L1-L141)

### Settings Screen
- Allows configuring default reasoning level, enabling/disabling internet search, toggling large model visibility, and managing per-model storage (use/delete/download).

**Section sources**
- [SettingsScreen.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L1-L156)

### Platform-Specific UI Implementations
- Android:
  - `MainActivity` enables edge-to-edge, initializes `AndroidBootstrap`, and sets Compose content to `App()`.
  - Forwards memory pressure signals when the activity receives trim memory at critical levels.
- iOS:
  - `iOSApp` observes system memory warnings and calls into the shared bridge.
  - `MainViewController` initializes `AppGraph` and returns a `ComposeUIViewController` hosting `App()`.
  - `SharedSwiftBridge` exposes a stable Swift-visible helper for memory pressure.

```mermaid
sequenceDiagram
participant OS as "OS Memory Warning"
participant iOSApp as "iOSApp"
participant Bridge as "SharedSwiftBridge"
participant VC as "MainViewController"
participant Graph as "AppGraph"
OS->>iOSApp : didReceiveMemoryWarningNotification
iOSApp->>Bridge : onMemoryWarning()
Bridge->>Graph : fireMemoryPressure()
Graph->>Graph : engine.cancel() / unload()
VC->>Graph : init()
VC-->>iOSApp : ComposeUIViewController { App() }
```

**Diagram sources**
- [MainActivity.kt:1-35](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L35)
- [iOSApp.swift:1-31](file://iosApp/iosApp/iOSApp.swift#L1-L31)
- [MainViewController.kt:1-25](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L1-L25)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)

**Section sources**
- [MainActivity.kt:1-35](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L35)
- [iOSApp.swift:1-31](file://iosApp/iosApp/iOSApp.swift#L1-L31)
- [MainViewController.kt:1-25](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L1-L25)

## Dependency Analysis
The UI depends on a central object graph that wires repositories, settings, downloader, engine, and chat view model. Platform-specific expectations control GPU offload and KV cache quantization.

```mermaid
graph TB
UI["UI Screens"] --> AG["AppGraph"]
AG --> SS["SettingsStore"]
AG --> DR["DownloadRepository"]
AG --> CR["ChatRepository"]
AG --> ENG["LlamaLlmEngine"]
AG --> SP["SearchProvider"]
AG --> CVM["ChatViewModel"]
AG -.expect.-> PLAndroid["platformGpuLayers()<br/>platformQuantizedKv()"]
AG -.expect.-> PLIos["platformGpuLayers()<br/>platformQuantizedKv()"]
```

**Diagram sources**
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

**Section sources**
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

## Performance Considerations
- Streaming efficiency:
  - Streaming rows use two mutable strings so token deltas recompose only the affected Text components; finished messages are immutable and keyed for stable list items.
- Scrolling:
  - LazyColumn with `animateScrollToItem` keeps the newest row visible during streaming.
- Real-time updates:
  - StateFlow observed via `collectAsState` ensures minimal recomposition scope.
- Memory pressure:
  - Android forwards trim memory signals; iOS observes system memory warnings and triggers engine unload to free resources.
- Platform optimizations:
  - iOS uses Metal offloading for every layer and quantized KV cache to reduce memory footprint; Android runs CPU inference with f16 KV until fork upgrades.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Model not downloaded:
  - Ensure the active model is selected and downloaded; the app gates sending until `activeModelReady()` is true.
- Download failures:
  - Check preflight errors and retry options; failed events indicate whether retries continue automatically or if catalog entries may be stale.
- Streaming errors:
  - Errors appear inline in the streaming row; the view model sets an error field that the UI displays.
- Memory pressure:
  - On iOS, system memory warnings trigger engine unload; on Android, critical trim memory levels forward signals to release resources.

**Section sources**
- [App.kt:1-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L1-L107)
- [ChatScreen.kt:1-278](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L1-L278)
- [DownloadProgressScreen.kt:1-141](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/DownloadProgressScreen.kt#L1-L141)
- [MainActivity.kt:1-35](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L35)
- [iOSApp.swift:1-31](file://iosApp/iosApp/iOSApp.swift#L1-L31)
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)

## Conclusion
Bonsai Chat’s UI is built around a shared Compose layer with simple enum-based navigation and reactive StateFlow state. The chat screen delivers streaming responses with thinking trace visualization, while model management and settings provide full lifecycle control. Platform-specific bootstraps keep native concerns isolated, and performance-conscious patterns ensure smooth scrolling and efficient real-time updates. Following the guidelines below will help extend the UI consistently across platforms.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Guidelines for Adding New Screens
- Add a new composable under `shared/src/commonMain/kotlin/com/bonsai/chat/ui/<feature>/`.
- Extend the `AppScreen` enum and add a branch in the root `when (screen)` block.
- Wire navigation callbacks from existing screens to transition to the new screen.
- If the screen needs data, read from `AppGraph` repositories/settings via `collectAsState`.

**Section sources**
- [App.kt:1-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L1-L107)

### Implementing Custom Themes
- The root composable wraps content in a neutral Material3 theme.
- To customize colors, typography, or shapes, replace the theme wrapper with a custom `MaterialTheme` configuration while keeping the same structure.

**Section sources**
- [App.kt:1-107](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L1-L107)

### Handling Platform-Specific UI Requirements
- Use `expect/actual` functions in `AppGraph` for platform-specific engine configuration (GPU layers, KV cache quantization).
- For platform UI hooks (e.g., memory pressure), expose stable helpers in `MainViewController` and call them from platform shells (`MainActivity`, `iOSApp`).

**Section sources**
- [AppGraph.kt:1-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)
- [MainViewController.kt:1-25](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L1-L25)
- [MainActivity.kt:1-35](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L1-L35)
- [iOSApp.swift:1-31](file://iosApp/iosApp/iOSApp.swift#L1-L31)

### Accessibility Considerations
- Use semantic labels for interactive elements (chips, switches, buttons) and ensure sufficient contrast with Material3 color schemes.
- Provide meaningful content descriptions for icons and images where applicable.
- Ensure focus order and keyboard navigation paths are logical in list-heavy screens like ChatScreen and ModelPickerScreen.

[No sources needed since this section provides general guidance]

### Performance Optimization Checklist
- Prefer immutable data for list items and key them uniquely to avoid unnecessary recompositions.
- Keep streaming updates scoped to minimal Text nodes; avoid rebuilding entire rows on token deltas.
- Use LazyColumn for long lists and animate scrolling to the latest item during streaming.
- Offload heavy work to background scopes and respect memory pressure signals to prevent OOM.

[No sources needed since this section provides general guidance]