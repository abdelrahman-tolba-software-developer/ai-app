# Application Settings Management

<cite>
**Referenced Files in This Document**
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [SettingsScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [SpeechController.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt)
- [NaturalVoice.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt)
- [Platform.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
- [ChatRepositoryTest.kt](file://shared/src/commonTest/kotlin/com/bonsai/chat/chat/ChatRepositoryTest.kt)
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
This document explains the application settings management system in Bonsai Chat. It covers the AppSettings data model, persistence via kotlinx.serialization and platform-specific storage backends, reactive updates to the UI, the reasoning level system that controls thinking traces and battery optimization, speech-related preferences including automatic reply reading and voice mode selection, Hugging Face token handling for gated repositories, oversized model acknowledgements, and strategies for adding new fields, validation, defaults, and migration across app versions.

## Project Structure
The settings subsystem spans shared Kotlin code with platform-specific storage roots:
- Shared domain and persistence: AppSettings and SettingsStore
- Reasoning levels: ReasoningLevel enum and chain-of-thought tags
- Speech integration: SpeechController wired through AppGraph
- Voice configuration: VoiceMode enum supporting OS and Natural (Phonon) voices
- UI wiring: SettingsScreen Composable
- Dependency graph and runtime configuration: AppGraph
- Platform primitives: storage root, device facts, memory pressure, battery info

```mermaid
graph TB
subgraph "Shared"
A["AppSettings<br/>data class"]
B["SettingsStore<br/>JSON persistence"]
C["ReasoningLevel<br/>enum + TurnParams"]
D["SettingsScreen<br/>Compose UI"]
E["AppGraph<br/>runtime config"]
F["SpeechController<br/>TTS + STT orchestration"]
G["VoiceMode<br/>OS or NATURAL"]
end
subgraph "Android"
P1["Platform.android.kt<br/>modelRootDir(), batteryInfo()"]
end
subgraph "iOS"
P2["Platform.ios.kt<br/>modelRootDir(), batteryInfo()"]
end
D --> E
E --> B
B --> A
E --> C
E --> F
B --> |"uses FileSystem"| P1
B --> |"uses FileSystem"| P2
A --> G
```

**Diagram sources**
- [AppSettings.kt:11-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L52)
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)
- [SettingsScreen.kt:282-291](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L282-L291)
- [AppGraph.kt:79-164](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L79-L164)
- [SpeechController.kt:29-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L147)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)
- [Platform.android.kt:52-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L52-L111)
- [Platform.ios.kt:34-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L34-L164)

**Section sources**
- [AppSettings.kt:1-76](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L76)
- [ReasoningLevel.kt:1-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L103)
- [SettingsScreen.kt:1-291](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L1-L291)
- [AppGraph.kt:1-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L311)
- [SpeechController.kt:1-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L1-L147)
- [NaturalVoice.kt:1-40](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L1-L40)
- [Platform.kt:1-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L51)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [Platform.ios.kt:1-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L165)

## Core Components
- AppSettings: Serializable data class holding active model ID, reasoning level, web search toggle, large-model visibility, first-launch flag, forced oversized model acknowledgements, Hugging Face token, auto-speak preference, and voice mode selection. Provides derived properties for resolved model, reasoning level, voice mode, trimmed token access, and oversized model allowance checks.
- SettingsStore: JSON-backed persistence using kotlinx.serialization and okio FileSystem. Loads defaults when missing or corrupted; writes atomically under a directory created on demand.
- ReasoningLevel: Enumerated reasoning depth controlling whether chain-of-thought is enabled, token budgets, wall-clock caps, and sampling parameters via toTurnParams().
- VoiceMode: Enumerated voice selection between OS voice (default) and Natural voice (Phonon), with safe fallback behavior when the natural voice is unavailable.
- SpeechController: Orchestrates text-to-speech and speech-to-text engines, enforces barge-in rules, one-reply-at-a-time behavior, mic timeout safety, and mirrors the autoSpeakReplies setting.
- SettingsScreen: Compose UI that binds user interactions to AppGraph.updateSettings and refreshes chat state.
- AppGraph: Central runtime configuration hub that initializes stores, toggles search provider, exposes settings accessors, coordinates model loading, integrates speech controller lifecycle and auto-speak behavior, and manages voice mode routing.

Key responsibilities:
- Data modeling and serialization (AppSettings)
- Persistence and error tolerance (SettingsStore)
- Reasoning control and sampling parameters (ReasoningLevel)
- Voice configuration and routing (VoiceMode, AppGraph)
- Speech orchestration and reactive state (SpeechController)
- Reactive UI binding and side effects (SettingsScreen, AppGraph)

**Section sources**
- [AppSettings.kt:11-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L52)
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)
- [SpeechController.kt:29-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L147)
- [SettingsScreen.kt:282-291](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L282-L291)
- [AppGraph.kt:79-164](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L79-L164)

## Architecture Overview
The settings architecture follows a layered approach:
- UI layer (SettingsScreen) reads current settings and dispatches changes through AppGraph.
- AppGraph persists changes via SettingsStore and updates runtime components like the search provider, chat view model, speech controller, and voice router.
- SettingsStore serializes AppSettings to a JSON file under a platform-specific root directory provided by Platform primitives.
- ReasoningLevel drives engine turn parameters and stop tags used by the LLM engine.
- VoiceMode controls whether OS voice or Phonon natural voice is used, with AppGraph coordinating the VoiceRouter based on current settings and voice pack availability.
- SpeechController mirrors AppSettings.autoSpeakReplies and reacts immediately when the setting changes.

```mermaid
sequenceDiagram
participant UI as "SettingsScreen"
participant Graph as "AppGraph"
participant Store as "SettingsStore"
participant FS as "FileSystem"
participant Engine as "LlmEngine"
participant Speech as "SpeechController"
participant Router as "VoiceRouter"
UI->>Graph : updateSettings(AppSettings)
Graph->>Store : save(settings)
Store->>FS : write settings.json
Graph->>Speech : autoSpeak = next.autoSpeakReplies
alt next.autoSpeakReplies == false and speech is playing
Graph->>Speech : stopSpeaking()
end
Graph->>Router : useNatural = settings.voice == NATURAL && voicePack.isReady()
UI->>Graph : setSearchEnabled(true/false)
Graph->>Graph : switch SearchProvider
Graph->>UI : chat.refreshSettings()
Note over Graph,Engine : Engine uses ReasoningLevel.toTurnParams() per turn
```

**Diagram sources**
- [SettingsScreen.kt:282-291](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L282-L291)
- [AppGraph.kt:104-112](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L104-L112)
- [AppGraph.kt:207-223](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L207-L223)
- [AppSettings.kt:11-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L52)
- [ReasoningLevel.kt:60-74](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L60-L74)
- [SpeechController.kt:44-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L44-L56)

## Detailed Component Analysis

### AppSettings and SettingsStore
- Fields:
  - activeModelId: String defaulting to BONSAI_4B
  - reasoningLevel: String defaulting to STANDARD
  - webSearchEnabled: Boolean default false
  - showLargeModels: Boolean default false
  - firstLaunchDone: Boolean default false
  - forceAllowedModelIds: List<String> for models explicitly allowed despite RAM constraints
  - hfToken: String for gated Hugging Face repositories
  - autoSpeakReplies: Boolean default false to avoid surprising audio playback
  - voiceMode: String defaulting to VoiceMode.OS.name for OS voice
- Derived properties:
  - activeModel resolves to a typed model id with fallback
  - reasoning resolves to a ReasoningLevel with fallback
  - voice resolves to a VoiceMode with fallback
  - hfAuthToken trims whitespace and returns null when blank
  - allowsOversized checks if a model is explicitly allowed
- Persistence:
  - Uses kotlinx.serialization Json with ignoreUnknownKeys for forward compatibility
  - Pretty-printed JSON for readability
  - load() returns defaults on missing/corrupt files
  - save() creates directories and writes JSON safely

```mermaid
classDiagram
class AppSettings {
+String activeModelId
+String reasoningLevel
+Boolean webSearchEnabled
+Boolean showLargeModels
+Boolean firstLaunchDone
+String[] forceAllowedModelIds
+String hfToken
+Boolean autoSpeakReplies
+String voiceMode
+BonsaiModelId activeModel()
+ReasoningLevel reasoning()
+VoiceMode voice()
+Boolean allowsOversized(id)
+String? hfAuthToken()
}
class SettingsStore {
-Json json
-Path file
+load() AppSettings
+save(settings) void
}
class ReasoningLevel {
<<enumeration>>
+toTurnParams() TurnParams
+stopTags() String[]
}
class VoiceMode {
<<enumeration>>
+OS
+NATURAL
+of(value) VoiceMode
}
AppSettings --> ReasoningLevel : "reasoning()"
AppSettings --> VoiceMode : "voice()"
SettingsStore --> AppSettings : "serializes/deserializes"
```

**Diagram sources**
- [AppSettings.kt:11-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L52)
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)

**Section sources**
- [AppSettings.kt:11-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L52)

### Reasoning Level System
- Levels: QUICK, STANDARD, EXTENDED, DEEP
- Each level defines:
  - thinkingEnabled: whether chain-of-thought is produced
  - thinkingBudgetTokens and answerBudgetTokens: token budgets
  - wallClockSeconds: latency cap
  - mtpDraftNMax: speculative decoding knob (no-op until fork build)
- Sampling parameters:
  - QUICK uses low temperature and answer-only budget
  - Others combine thinking + answer budgets
- Stop tags include chain-of-thought close and turn-end markers

```mermaid
flowchart TD
Start(["Select ReasoningLevel"]) --> Check{"QUICK?"}
Check --> |Yes| Quick["Use low-temp params<br/>maxTokens = answerBudgetTokens"]
Check --> |No| Deep["Use standard params<br/>maxTokens = thinking + answer"]
Quick --> Tags["Apply stop tags"]
Deep --> Tags
Tags --> End(["Generate turn"])
```

**Diagram sources**
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)

**Section sources**
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)

### Runtime Configuration and Reactive Updates
- AppGraph provides:
  - settings(): loads current AppSettings
  - updateSettings(next): persists new settings, syncs downloader auth token, applies speech autoSpeak behavior, and handles voice mode routing
  - setSearchEnabled(enabled): switches search provider and persists toggle
  - ensureModelLoaded(): lazily loads model based on active model
  - releaseSpeech(): releases OS speech resources when the app leaves the foreground
  - allowOversized(model): records user acknowledgement for oversized models
- SettingsScreen:
  - Reads settings into local state
  - Calls AppGraph.updateSettings on change
  - Triggers chat.refreshSettings() to propagate changes
  - Toggles web search via AppGraph.setSearchEnabled
  - Includes VoiceModePicker for OS vs Natural voice selection

```mermaid
sequenceDiagram
participant User as "User"
participant Screen as "SettingsScreen"
participant Graph as "AppGraph"
participant Store as "SettingsStore"
participant Speech as "SpeechController"
participant Router as "VoiceRouter"
User->>Screen : Toggle "Auto speak replies"
Screen->>Graph : updateSettings(settings.copy(autoSpeakReplies=true))
Graph->>Store : save(settings)
Graph->>Speech : autoSpeak = true
alt previous value was false and speech is playing
Graph->>Speech : stopSpeaking()
end
Graph->>Router : useNatural = settings.voice == NATURAL && voicePack.isReady()
Screen->>Graph : updateSettings(settings)
Graph-->>Screen : persisted
Screen->>Graph : chat.refreshSettings()
```

**Diagram sources**
- [SettingsScreen.kt:282-291](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L282-L291)
- [AppGraph.kt:207-223](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L207-L223)
- [AppGraph.kt:104-112](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L104-L112)

**Section sources**
- [AppGraph.kt:79-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L79-L311)
- [SettingsScreen.kt:282-291](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L282-L291)

### Platform-Specific Storage Backends
- Storage root:
  - Android: app-private external files dir, models subdirectory
  - iOS: Application Support/models, excluded from iCloud backup
- Device facts:
  - RAM detection influences model context size and catalog recommendations
  - Battery info used by deep reasoning guard at call sites
- Memory pressure:
  - Android: onTrimMemory callbacks
  - iOS: didReceiveMemoryWarning notifications
- Network type:
  - Unmetered network check gates first-launch auto-download

```mermaid
graph LR
subgraph "Android"
A1["modelRootDir() -> /external/files/models"]
A2["batteryInfo() -> BatteryManager"]
A3["onMemoryPressure -> onTrimMemory"]
end
subgraph "iOS"
I1["modelRootDir() -> ~/Library/Application Support/models"]
I2["batteryInfo() -> UIDevice"]
I3["onMemoryPressure -> didReceiveMemoryWarning"]
end
Store["SettingsStore"] --> A1
Store --> I1
```

**Diagram sources**
- [Platform.android.kt:52-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L52-L111)
- [Platform.ios.kt:34-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L34-L164)

**Section sources**
- [Platform.kt:14-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L14-L51)
- [Platform.android.kt:52-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L52-L111)
- [Platform.ios.kt:34-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L34-L164)

### Speech Preferences and Voice Configuration Integration
- AppSettings.autoSpeakReplies controls whether finished assistant replies are read aloud automatically.
- AppSettings.voiceMode selects between OS voice (default) and Natural voice (Phonon), with VoiceMode.of() providing safe fallback to OS voice.
- AppGraph.updateSettings synchronizes SpeechController.autoSpeak and stops ongoing speech when autoSpeak is disabled mid-playback.
- AppGraph initializes VoiceRouter with useNatural predicate that checks both voice mode setting and voice pack availability.
- SpeechController exposes isSpeaking and notice StateFlow values consumed by the UI, and enforces safe listening timeouts and barge-in behavior.
- VoiceModePicker in SettingsScreen provides UI for selecting between OS and Natural voice modes.

```mermaid
flowchart TD
Save["updateSettings(AppSettings)"] --> Persist["Persist settings.json"]
Save --> Sync["Sync downloader.authToken"]
Save --> AutoSpeak{"autoSpeakReplies == false<br/>and speech is speaking?"}
AutoSpeak --> |Yes| Stop["speech.stopSpeaking()"]
AutoSpeak --> |No| Skip["No action"]
Save --> Apply["speech.autoSpeak = next.autoSpeakReplies"]
Save --> VoiceRoute["VoiceRouter.useNatural = settings.voice == NATURAL && voicePack.isReady()"]
```

**Diagram sources**
- [AppGraph.kt:207-223](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L207-L223)
- [AppGraph.kt:104-112](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L104-L112)
- [SpeechController.kt:44-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L44-L56)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)

**Section sources**
- [AppSettings.kt:33-42](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L33-L42)
- [AppGraph.kt:104-112](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L104-L112)
- [AppGraph.kt:207-223](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L207-L223)
- [SpeechController.kt:29-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L147)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)
- [SettingsScreen.kt:282-291](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L282-L291)

### Adding New Settings Fields
Recommended steps:
- Add a field to AppSettings with a sensible default value.
- If the field affects behavior beyond UI, wire it into AppGraph initialization or runtime methods.
- Update SettingsScreen to expose the new setting and persist changes via AppGraph.updateSettings.
- If the field impacts reasoning or model selection, integrate with ReasoningLevel or ModelCatalog accordingly.
- Validate inputs where necessary before calling updateSettings.

Guidelines:
- Keep defaults conservative to avoid breaking existing users.
- Use ignoreUnknownKeys to tolerate older serialized formats.
- For complex values, prefer enums or small data classes annotated with @Serializable.

**Section sources**
- [AppSettings.kt:11-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L20)
- [SettingsScreen.kt:282-291](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L282-L291)
- [AppGraph.kt:79-164](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L79-L164)

### Implementing Validation Rules
- Validate at the UI boundary before calling updateSettings.
- For numeric ranges, clamp or reject invalid values.
- For string-based identifiers (e.g., model IDs), resolve via known catalogs and fall back to safe defaults.
- Persist only validated states to avoid corrupting settings.json.

Patterns:
- Use companion object helpers for parsing and validation.
- Provide clear error messages in the UI.
- Ensure backward compatibility by ignoring unknown keys during deserialization.

**Section sources**
- [AppSettings.kt:11-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L52)
- [SettingsScreen.kt:282-291](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L282-L291)

### Handling Default Values
- Defaults are defined directly in AppSettings properties.
- SettingsStore.load() returns a fresh AppSettings instance when no file exists or deserialization fails.
- Tests verify round-trip persistence and default behavior.

Best practices:
- Choose defaults that keep the app functional out of the box.
- Avoid expensive features (e.g., web search, auto-speak, natural voice) by default.
- Document defaults in UI tooltips or help text.

**Section sources**
- [AppSettings.kt:11-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L20)
- [ChatRepositoryTest.kt:54-70](file://shared/src/commonTest/kotlin/com/bonsai/chat/chat/ChatRepositoryTest.kt#L54-L70)

### Reasoning Level System Details
- Controls whether chain-of-thought is generated and how much budget is allocated.
- QUICK minimizes latency; others provide progressively deeper reasoning.
- Wall-clock seconds cap ensures responsiveness.
- Stop tags coordinate with templates to delimit thinking sections.

Battery optimization:
- DEEP level includes a battery guard at the call site; under low battery and unplugged, it falls back to a lower level.

**Section sources**
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)
- [Platform.kt:45-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L45-L51)

### Settings Migration Strategies
Current design favors forward compatibility:
- ignoreUnknownKeys allows newer serialized formats to be read by older code paths.
- Safe defaults prevent crashes when files are missing or malformed.

Recommended migration patterns:
- Introduce versioned migration functions invoked on load if schema changes significantly.
- Map legacy field names to new ones and preserve user intent.
- Log migration events for observability without leaking sensitive data.
- Test migrations with representative old payloads to ensure preservation.

Example strategy outline:
- On load, detect version or presence of legacy keys.
- Apply transformations to produce a valid AppSettings.
- Save the migrated result immediately.
- Remove legacy keys after successful migration.

[No sources needed since this section provides general guidance]

## Dependency Analysis
Settings-related dependencies:
- SettingsScreen depends on AppGraph for persistence and runtime updates.
- AppGraph composes SettingsStore, DownloadRepository, ChatRepository, LlmEngine, and SpeechController.
- SettingsStore depends on FileSystem and kotlinx.serialization.
- Platform primitives supply storage roots and device facts.
- VoiceMode integrates with VoiceRouter for voice selection logic.

```mermaid
graph TB
SS["SettingsScreen"] --> AG["AppGraph"]
AG --> ST["SettingsStore"]
AG --> DR["DownloadRepository"]
AG --> CR["ChatRepository"]
AG --> LE["LlmEngine"]
AG --> SC["SpeechController"]
ST --> FS["okio.FileSystem"]
ST --> KS["kotlinx.serialization.Json"]
AG --> PL["Platform.*"]
AG --> VM["VoiceMode"]
VM --> VR["VoiceRouter"]
```

**Diagram sources**
- [SettingsScreen.kt:282-291](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L282-L291)
- [AppGraph.kt:79-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L79-L311)
- [AppSettings.kt:11-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L52)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)
- [Platform.kt:14-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L14-L51)

**Section sources**
- [AppGraph.kt:79-311](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L79-L311)
- [AppSettings.kt:11-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L52)

## Performance Considerations
- Serialization overhead is minimal due to small settings payload.
- File I/O is wrapped in runCatching to avoid blocking the UI thread with exceptions.
- Reasoning levels balance quality vs. latency via token budgets and wall-clock caps.
- Web search provider is lazily instantiated to avoid idle HTTP costs.
- Memory pressure handlers unload the model to free resources promptly.
- SpeechController enforces a hard listen timeout to prevent hot microphones from draining battery.
- Natural voice (Phonon) is loaded only while speaking and trimmed on memory pressure.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Settings not persisting:
  - Verify platform storage root exists and is writable.
  - Check filesystem permissions on Android and iCloud exclusion on iOS.
- Corrupted settings.json:
  - Load() falls back to defaults; inspect logs around load/save boundaries.
- Reasoning level not applied:
  - Ensure ReasoningLevel.of() resolves correctly; unexpected strings fall back to STANDARD.
- Web search toggle ineffective:
  - Confirm setSearchEnabled updates both provider and persisted settings.
- Auto-speak not taking effect:
  - Ensure updateSettings sets SpeechController.autoSpeak and stops ongoing speech when disabling mid-playback.
- Voice mode not working:
  - Verify VoiceMode.of() resolves correctly; unexpected values fall back to OS voice.
  - Check that Natural voice requires downloaded voice pack and available Phonon backend.

Validation tips:
- Inspect settings.json content for expected keys.
- Use tests similar to round-trip checks to validate persistence.

**Section sources**
- [AppSettings.kt:11-52](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L52)
- [ReasoningLevel.kt:98-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L98-L102)
- [AppGraph.kt:207-223](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L207-L223)
- [NaturalVoice.kt:24-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L24-L27)

## Conclusion
The settings management system in Bonsai Chat combines a simple, robust data model with resilient persistence and reactive UI updates. The reasoning level system provides fine-grained control over thinking traces and performance characteristics. Speech preferences are integrated through SpeechController and synchronized by AppGraph so that enabling or disabling auto-speak has immediate, predictable behavior. Voice configuration supports both OS voice (default) and Natural voice (Phonon) with safe fallback behavior. By following the recommended patterns for adding fields, validating inputs, handling defaults, and planning migrations, teams can evolve the settings schema safely while preserving user preferences.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Example: Adding a New Setting Field
Steps:
- Add a nullable or defaulted property to AppSettings.
- Expose a control in SettingsScreen and call AppGraph.updateSettings with the updated object.
- If the setting affects runtime behavior, update AppGraph initialization or relevant services.
- Add tests to verify default and round-trip behavior.

**Section sources**
- [AppSettings.kt:11-20](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L20)
- [SettingsScreen.kt:282-291](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L282-L291)
- [AppGraph.kt:207-223](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L207-L223)

### Example: Validating a Numeric Range
Approach:
- Clamp values within allowed bounds before updating settings.
- Reject negative or excessively large numbers.
- Provide immediate feedback in the UI.

[No sources needed since this section provides general guidance]

### Example: Migrating Legacy Keys
Approach:
- Detect legacy keys during load.
- Transform them into new schema fields.
- Save the migrated settings and remove legacy keys.
- Add unit tests for migration scenarios.

[No sources needed since this section provides general guidance]