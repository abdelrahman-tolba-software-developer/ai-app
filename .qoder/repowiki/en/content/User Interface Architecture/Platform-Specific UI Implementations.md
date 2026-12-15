# Platform-Specific UI Implementations

<cite>
**Referenced Files in This Document**
- [MainActivity.kt](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt)
- [iOSApp.swift](file://iosApp/iosApp/iOSApp.swift)
- [MainViewController.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [AppGraph.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt)
- [AppGraph.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
- [App.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt)
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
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
This document explains the platform-specific UI implementations for Bonsai Chat on Android and iOS. It covers:
- The Android bootstrap process through `MainActivity`, including Activity lifecycle integration, memory pressure handling, and Android-specific configuration.
- The iOS SwiftUI wrapper in `iOSApp.swift`, including view controller hosting, memory management, and iOS-specific optimizations.
- The platform-specific `AppGraph` implementations that resolve dependency injection differences between platforms using Kotlin Multiplatform expect/actual declarations.
- Practical guidelines for adding platform-specific UI features, handling system notifications, managing app lifecycle events, and accessing platform capabilities.
- Cross-platform compatibility considerations, debugging techniques per platform, and deployment notes for both Android and iOS.

The shared Compose UI lives under `shared/src/commonMain`. Platform entry points are thin shells that initialize native bridges, configure platform behavior, and render the shared application graph.

## Project Structure
The relevant structure for this documentation is:
- Android shell: `androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt`
- iOS shell: `iosApp/iosApp/iOSApp.swift`
- Shared UI root: `shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt`
- Dependency graph: `shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt` with platform actuals:
  - Android: `shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt`
  - iOS: `shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt`
- Platform bridge and capabilities:
  - Android: `shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt`
  - iOS: `shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt`
- iOS UIKit bridge: `shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt`
- Settings model: `shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt`

```mermaid
graph TB
subgraph "Android"
A_Main["MainActivity<br/>Activity lifecycle"]
A_Platform["Platform.android.kt<br/>Bootstrap + platform APIs"]
end
subgraph "iOS"
I_Swift["iOSApp.swift<br/>SwiftUI App + UIViewRepresentable"]
I_VC["MainViewController.kt<br/>ComposeUIViewController host"]
I_Platform["Platform.ios.kt<br/>Storage, network, memory, battery"]
end
subgraph "Shared"
S_App["ui/App.kt<br/>Root Composable"]
S_Graph["AppGraph.kt<br/>DI + engine config"]
S_Settings["settings/AppSettings.kt<br/>Serializable settings"]
end
A_Main --> A_Platform
A_Main --> S_App
I_Swift --> I_VC
I_Swift --> I_Platform
I_VC --> S_App
S_App --> S_Graph
S_Graph --> S_Settings
S_Graph --> A_Platform
S_Graph --> I_Platform
```

**Diagram sources**
- [MainActivity.kt:10-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L34)
- [iOSApp.swift:4-30](file://iosApp/iosApp/iOSApp.swift#L4-L30)
- [MainViewController.kt:7-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L7-L24)
- [App.kt:31-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L100)
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [Platform.android.kt:12-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L12-L112)
- [Platform.ios.kt:28-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L28-L165)

**Section sources**
- [MainActivity.kt:10-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L34)
- [iOSApp.swift:4-30](file://iosApp/iosApp/iOSApp.swift#L4-L30)
- [MainViewController.kt:7-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L7-L24)
- [App.kt:31-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L100)
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [Platform.android.kt:12-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L12-L112)
- [Platform.ios.kt:28-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L28-L165)

## Core Components
- Android bootstrap: `MainActivity` initializes the Android bootstrap object, enables edge-to-edge display, and renders the shared `App` composable. It forwards critical memory pressure signals to the shared layer.
- iOS SwiftUI wrapper: `iOSApp` registers a system memory warning observer and hosts the shared Compose UI via a UIKit view controller created by `MainViewController`.
- Shared dependency graph: `AppGraph` constructs repositories, the LLM engine, search provider, and chat view model. It wires memory-pressure handling and exposes platform-specific configuration through expect/actual functions.
- Platform capabilities: `Platform.android.kt` and `Platform.ios.kt` provide storage roots, device RAM, network metering, SHA-256 hashing, time, battery info, and memory pressure hooks.

Key responsibilities:
- Entry points initialize platform services before rendering.
- Memory pressure triggers engine unload to free GPU/CPU memory; models reload lazily on next turn.
- Network metering gates automatic large downloads on first launch.
- Platform-specific GPU offload and KV cache quantization are resolved at runtime.

**Section sources**
- [MainActivity.kt:10-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L34)
- [iOSApp.swift:4-30](file://iosApp/iosApp/iOSApp.swift#L4-L30)
- [MainViewController.kt:7-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L7-L24)
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [Platform.android.kt:12-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L12-L112)
- [Platform.ios.kt:28-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L28-L165)

## Architecture Overview
The app follows a thin-shell architecture:
- Android: `MainActivity` bootstraps Android services and renders the shared Compose UI.
- iOS: `iOSApp` observes system memory warnings and hosts a `UIViewController` created from Kotlin code, which renders the shared Compose UI.
- Shared: `AppGraph` builds the dependency graph once per platform entry point and exposes state to the UI. Platform-specific behaviors are injected via expect/actual functions.

```mermaid
sequenceDiagram
participant Android as "Android MainActivity"
participant iOS as "iOS SwiftUI App"
participant VC as "MainViewController (Kotlin)"
participant Graph as "AppGraph (common)"
participant PlatformA as "Platform.android"
participant PlatformI as "Platform.ios"
participant UI as "ui/App"
Android->>PlatformA : init(applicationContext)
Android->>UI : setContent { App() }
iOS->>PlatformI : observe didReceiveMemoryWarning
iOS->>VC : create UIViewController
VC->>Graph : init()
VC->>UI : ComposeUIViewController { App() }
UI->>Graph : init() (idempotent)
Graph->>PlatformA : modelRootDir(), deviceRamGb(), isNetworkUnmetered()
Graph->>PlatformI : modelRootDir(), deviceRamGb(), isNetworkUnmetered()
Graph-->>UI : settings, download states, active model
```

**Diagram sources**
- [MainActivity.kt:17-33](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L17-L33)
- [iOSApp.swift:6-30](file://iosApp/iosApp/iOSApp.swift#L6-L30)
- [MainViewController.kt:11-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L11-L24)
- [App.kt:38-66](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L38-L66)
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

## Detailed Component Analysis

### Android Bootstrap and Lifecycle Integration
`MainActivity` performs three essential steps:
- Enables edge-to-edge display for modern Android UI chrome.
- Initializes the Android bootstrap object with the application context so platform actuals can access system services.
- Renders the shared `App` composable.

It also overrides `onTrimMemory` and forwards severe memory pressure signals to the shared layer, ensuring the engine releases resources even if the component callback arrives late.

```mermaid
flowchart TD
Start(["onCreate"]) --> EdgeToEdge["enableEdgeToEdge()"]
EdgeToEdge --> Bootstrap["AndroidBootstrap.init(context)"]
Bootstrap --> Render["setContent { App() }"]
Render --> End(["UI Ready"])
Start2(["onTrimMemory(level)"]) --> Check{"level >= TRIM_MEMORY_COMPLETE?"}
Check --> |Yes| Raise["AndroidPressureSignal.raise()"]
Check --> |No| Skip["No action"]
Raise --> End2(["Resources Released"])
Skip --> End2
```

**Diagram sources**
- [MainActivity.kt:17-33](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L17-L33)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)

Implementation highlights:
- Edge-to-edge ensures full-screen content without status bar insets interfering with Compose layout.
- Bootstrap initialization must precede any platform API usage that requires an Application Context.
- Memory pressure forwarding complements the registered `ComponentCallbacks2` handler inside the bootstrap object.

**Section sources**
- [MainActivity.kt:10-34](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L10-L34)
- [Platform.android.kt:12-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L12-L43)

### iOS SwiftUI Wrapper and View Controller Hosting
`iOSApp` is the SwiftUI entry point. It:
- Registers an observer for `UIApplication.didReceiveMemoryWarningNotification` and forwards it to the shared bridge.
- Hosts the shared Compose UI via `UIViewRepresentable`, which creates a `UIViewController` from Kotlin.

`MainViewController` is the Kotlin side that:
- Initializes `AppGraph` exactly once.
- Creates a `ComposeUIViewController` that renders the shared `App` composable.
- Exposes a stable Swift-visible helper for memory pressure.

```mermaid
sequenceDiagram
participant Swift as "iOSApp (SwiftUI)"
participant Bridge as "SharedSwiftBridge"
participant VC as "MainViewController"
participant Graph as "AppGraph"
participant Compose as "ComposeUIViewController"
Swift->>Swift : addObserver(didReceiveMemoryWarning)
Note over Swift : On memory warning, call bridge
Swift->>Bridge : onMemoryWarning()
Bridge->>VC : fireMemoryPressure()
VC->>Graph : init()
VC->>Compose : create { App() }
Compose-->>Swift : UIViewController hosted in WindowGroup
```

**Diagram sources**
- [iOSApp.swift:6-30](file://iosApp/iosApp/iOSApp.swift#L6-L30)
- [MainViewController.kt:11-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L11-L24)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

Memory management and optimization:
- The Swift observer ensures the app responds to low-memory conditions early.
- The shared layer unloads the model on memory pressure, reducing resident memory footprint.
- Models reload lazily on the next chat turn, keeping the app responsive during backgrounding or memory pressure.

**Section sources**
- [iOSApp.swift:4-30](file://iosApp/iosApp/iOSApp.swift#L4-L30)
- [MainViewController.kt:7-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L7-L24)
- [Platform.ios.kt:133-148](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L133-L148)

### Platform-Specific AppGraph Implementations
`AppGraph` defines the shared dependency graph and uses expect/actual functions to inject platform-specific behavior:
- `platformGpuLayers()` returns zero on Android (CPU inference) and a high value on iOS (Metal offload).
- `platformQuantizedKv()` returns false on Android (f16 KV cache) and true on iOS (q8_0 KV cache for long contexts).

These values influence `ModelConfig` when loading the model, balancing performance and memory usage per platform.

```mermaid
classDiagram
class AppGraph {
+init()
+settings()
+updateSettings(next)
+setSearchEnabled(enabled)
+activeModelReady()
+activeModel()
+ensureModelLoaded(model)
+firstLaunchAutoStart()
+scope
+searchProvider
}
class PlatformAndroid {
+platformGpuLayers() Int
+platformQuantizedKv() Boolean
}
class PlatformIOS {
+platformGpuLayers() Int
+platformQuantizedKv() Boolean
}
AppGraph ..> PlatformAndroid : "expect/actual"
AppGraph ..> PlatformIOS : "expect/actual"
```

**Diagram sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

Behavioral implications:
- Android runs CPU-only inference with f16 KV cache to avoid unsupported GPU paths until a future fork upgrade.
- iOS offloads layers to Metal and uses q8_0 KV cache to halve memory usage for long contexts.

**Section sources**
- [AppGraph.kt:115-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L115-L156)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)

### Shared UI Root and Navigation Flow
The shared `App` composable:
- Initializes `AppGraph` idempotently.
- Observes download states and navigates between MODEL, DOWNLOAD, CHAT, and SETTINGS screens.
- Auto-starts a recommended model download on first launch when on unmetered networks.
- Unlocks the CHAT screen automatically when the active model download completes.

```mermaid
flowchart TD
Init(["App()"]) --> GraphInit["AppGraph.init()"]
GraphInit --> States["Collect download states"]
States --> Decide{"activeModelReady()?"}
Decide --> |Yes| Chat["Show CHAT"]
Decide --> |No| Model["Show MODEL picker"]
Model --> DownloadCheck{"Download started?"}
DownloadCheck --> |Yes| Download["Show DOWNLOAD progress"]
DownloadCheck --> |No| Wait["Wait for user action"]
Download --> Ready{"status == READY?"}
Ready --> |Yes| Delay["Delay briefly"]
Delay --> Chat
Ready --> |No| Download
```

**Diagram sources**
- [App.kt:38-66](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L38-L66)
- [App.kt:76-96](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L76-L96)

**Section sources**
- [App.kt:31-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L31-L100)

### Platform Capabilities and Expect/Actual Declarations
Common platform capabilities include:
- Storage root selection (`modelRootDir`)
- Device RAM detection (`deviceRamGb`)
- Network metering check (`isNetworkUnmetered`)
- SHA-256 streaming hash (`Sha256`)
- Time source (`currentTimeMillis`)
- Battery information (`batteryInfo`)
- Memory pressure hooks (`onMemoryPressure`)

Android specifics:
- Uses external app-private files directory for models, avoiding permissions and preserving data across updates.
- Detects unmetered connectivity via `ConnectivityManager` and `NetworkCapabilities`.
- Reads total memory via `ActivityManager.MemoryInfo`.
- Provides battery level and charging state via `BatteryManager`.

iOS specifics:
- Stores models under Application Support with iCloud backup exclusion.
- Queries preferred usage capacity for realistic free space.
- Uses `NWPathMonitor` to determine Wi-Fi/Ethernet availability with a short blocking wait.
- Implements SHA-256 via CoreCrypto with proper arena lifetime management.
- Monitors battery level and state via `UIDevice`.

```mermaid
graph LR
Common["Common Expect/Actual"] --> Android["Android Actuals"]
Common --> iOS["iOS Actuals"]
Android --> StorageA["modelRootDir -> ExternalFilesDir/models"]
Android --> NetA["isNetworkUnmetered -> ConnectivityManager"]
Android --> RamA["deviceRamGb -> ActivityManager"]
Android --> HashA["Sha256 -> MessageDigest"]
Android --> PowerA["batteryInfo -> BatteryManager"]
iOS --> StorageI["modelRootDir -> Application Support/models"]
iOS --> NetI["isNetworkUnmetered -> NWPathMonitor"]
iOS --> RamI["deviceRamGb -> NSProcessInfo"]
iOS --> HashI["Sha256 -> CoreCrypto"]
iOS --> PowerI["batteryInfo -> UIDevice"]
```

**Diagram sources**
- [Platform.android.kt:50-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L50-L112)
- [Platform.ios.kt:33-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L33-L165)

**Section sources**
- [Platform.android.kt:50-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L50-L112)
- [Platform.ios.kt:33-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L33-L165)

## Dependency Analysis
The dependency relationships center around `AppGraph`:
- `AppGraph` depends on platform capabilities for storage, RAM, network, and GPU/KV configuration.
- Android and iOS provide different actuals for GPU offload and KV quantization.
- The shared UI reads settings and download states exposed by `AppGraph`.

```mermaid
graph TB
UI["ui/App.kt"] --> Graph["AppGraph.kt"]
Graph --> Settings["settings/AppSettings.kt"]
Graph --> PlatformA["Platform.android.kt"]
Graph --> PlatformI["Platform.ios.kt"]
Graph --> Engine["LLM Engine (via AppGraph)"]
Graph --> Repo["Repositories (Chat, Download)"]
```

**Diagram sources**
- [App.kt:38-66](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L38-L66)
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)
- [Platform.android.kt:50-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L50-L112)
- [Platform.ios.kt:33-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L33-L165)

**Section sources**
- [AppGraph.kt:28-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L28-L156)
- [AppSettings.kt:10-44](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L10-L44)

## Performance Considerations
- Android CPU path:
  - Zero GPU layers and f16 KV cache minimize unsupported operations and ensure stability on stock builds.
  - Memory pressure unloads the model; lazy reload avoids cold starts on every turn.
- iOS Metal path:
  - High GPU layer count offloads computation to the GPU.
  - q8_0 KV cache reduces memory footprint for long contexts.
- Network-aware downloads:
  - First-launch auto-download only starts on unmetered networks to prevent unexpected data usage.
- Storage strategy:
  - Android stores models in app-private external files to avoid permission overhead.
  - iOS excludes models from iCloud backups to keep backups small.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Android memory pressure not triggering unload:
  - Ensure `AndroidBootstrap.init` is called before `AppGraph.init`.
  - Verify `onTrimMemory` forwards severe levels to `AndroidPressureSignal.raise()`.
- iOS memory warnings not reaching shared layer:
  - Confirm the `didReceiveMemoryWarning` observer is registered in `iOSApp`.
  - Ensure `SharedSwiftBridge.onMemoryWarning()` calls into the shared bridge.
- Unexpected downloads on metered networks:
  - Validate `isNetworkUnmetered()` returns false on cellular; iOS implementation blocks briefly and defaults to metered if unknown.
- Incorrect GPU/KV configuration:
  - Check platform actuals for `platformGpuLayers()` and `platformQuantizedKv()`.
  - Android should return zero GPU layers and false for quantized KV; iOS should return high GPU layers and true for quantized KV.
- Settings persistence failures:
  - Inspect `SettingsStore.load/save` error handling; it falls back to defaults on exceptions.

**Section sources**
- [MainActivity.kt:26-33](file://androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt#L26-L33)
- [Platform.android.kt:23-43](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L23-L43)
- [iOSApp.swift:6-15](file://iosApp/iosApp/iOSApp.swift#L6-L15)
- [MainViewController.kt:17-24](file://shared/src/iosMain/kotlin/com/bonsai/chat/MainViewController.kt#L17-L24)
- [Platform.ios.kt:79-101](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L79-L101)
- [AppGraph.android.kt:1-9](file://shared/src/androidMain/kotlin/com/bonsai/chat/AppGraph.android.kt#L1-L9)
- [AppGraph.ios.kt:1-8](file://shared/src/iosMain/kotlin/com/bonsai/chat/AppGraph.ios.kt#L1-L8)
- [AppSettings.kt:27-42](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L27-L42)

## Conclusion
Bonsai Chat’s platform-specific UI implementations follow a consistent pattern:
- Thin platform shells initialize bootstrap services and host the shared Compose UI.
- `AppGraph` centralizes dependency wiring and delegates platform differences to expect/actual functions.
- Memory pressure and network metering are handled consistently across platforms to optimize performance and user experience.
- Android targets CPU inference with conservative settings, while iOS leverages Metal and quantized KV cache for better performance and memory efficiency.

For future enhancements:
- Add platform-specific UI features within the shared Compose UI where possible, using expect/actual for platform capabilities.
- Extend lifecycle hooks to handle backgrounding and foregrounding events consistently.
- Continue validating GPU/KV configurations against hardware capabilities and update platform actuals accordingly.

[No sources needed since this section summarizes without analyzing specific files]