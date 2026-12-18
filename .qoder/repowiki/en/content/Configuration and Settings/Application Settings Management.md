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

The assistant master switch is now part of AppSettings as `agentEnabled`. It is disabled by default and acts as an opt-in gate: while it is false, the app behaves as a plain chat client with no tool catalogue, memory writes, plans, reminders, or agent rows rendered into prompts. Flipping the switch persists only one boolean; it does not construct services, preload models, request permissions, or delete stored plans, memory items, receipts, grants, or schedules. The change applies on the next turn because the agent surface reads the flag live through the agent gate.

## Project Structure
The settings subsystem spans shared Kotlin code with platform-specific storage roots:
- Shared domain and persistence: AppSettings and SettingsStore
- Assistant gate: AgentGate, MemoryStore, MemorySaveHook, MemoryForgetHook, ScheduleStore, ScheduleService, and their hooks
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
H["AgentGate<br/>assistant master switch"]
I["MemoryStore / MemorySaveHook / MemoryForgetHook"]
J["ScheduleStore / ScheduleService / ScheduleHook"]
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
E --> H
H --> I
H --> J
B --> |"uses FileSystem"| P1
B --> |"uses FileSystem"| P2
A --> G
```

**Diagram sources**
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)
- [AppGraph.kt:80-116](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L116)
- [AppGraph.kt:145-230](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L145-L230)
- [AppGraph.kt:353-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L353-L367)
- [SpeechController.kt:29-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L147)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)
- [Platform.android.kt:52-111](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L52-L111)
- [Platform.ios.kt:34-164](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L34-L164)

**Section sources**
- [AppSettings.kt:1-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L1-L90)
- [ReasoningLevel.kt:1-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L1-L103)
- [SettingsScreen.kt:1-632](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L1-L632)
- [AppGraph.kt:1-426](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L1-L426)
- [SpeechController.kt:1-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L1-L147)
- [NaturalVoice.kt:1-40](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L1-L40)
- [Platform.kt:1-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L1-L51)
- [Platform.android.kt:1-112](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L1-L112)
- [Platform.ios.kt:1-165](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L1-L165)

## Core Components
- AppSettings: Serializable data class holding active model ID, reasoning level, web search toggle, large-model visibility, first-launch flag, forced oversized model acknowledgements, Hugging Face token, auto-speak preference, voice mode selection, and the assistant master switch. Provides derived properties for resolved model, reasoning level, voice mode, trimmed token access, oversized model allowance checks, and the persisted `agentEnabled` flag.
- SettingsStore: JSON-backed persistence using kotlinx.serialization and okio FileSystem. Loads defaults when missing or corrupted; writes atomically under a directory created on demand.
- AgentGate: Single decision point for the agent surface. Reads current AppSettings live so a user toggle from Settings applies to the next turn without constructing services or touching stored data.
- MemoryStore, MemorySaveHook, MemoryForgetHook: Pre-turn hooks registered on AgentGate. They write or tombstone memory items only when the assistant is enabled.
- ScheduleStore, ScheduleService, ScheduleHook: Pre-turn hook and service that create, arm, and fire reminders only when the assistant is enabled.
- ReasoningLevel: Enumerated reasoning depth controlling whether chain-of-thought is enabled, token budgets, wall-clock caps, and sampling parameters via toTurnParams().
- VoiceMode: Enumerated voice selection between OS voice (default) and Natural voice (Phonon), with safe fallback behavior when the natural voice is unavailable.
- SpeechController: Orchestrates text-to-speech and speech-to-text engines, enforces barge-in rules, one-reply-at-a-time behavior, mic timeout safety, and mirrors the autoSpeakReplies setting.
- SettingsScreen: Compose UI that binds user interactions to AppGraph.updateSettings, exposes the Assistant section, and refreshes chat state.
- AppGraph: Central runtime configuration hub that initializes stores, constructs AgentGate before any agent ticket registers, wires memory and schedule hooks onto the gate, toggles search provider, exposes settings accessors, coordinates model loading, integrates speech controller lifecycle and auto-speak behavior, and manages voice mode routing.

Key responsibilities:
- Data modeling and serialization (AppSettings)
- Persistence and error tolerance (SettingsStore)
- Assistant opt-in gating (AgentGate, AppGraph.agentGate)
- Memory and schedule lifecycle behind the gate (MemoryStore, MemorySaveHook, MemoryForgetHook, ScheduleStore, ScheduleService, ScheduleHook)
- Reasoning control and sampling parameters (ReasoningLevel)
- Voice configuration and routing (VoiceMode, AppGraph)
- Speech orchestration and reactive state (SpeechController)
- Reactive UI binding and side effects (SettingsScreen, AppGraph)

**Section sources**
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)
- [AppGraph.kt:80-116](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L116)
- [AppGraph.kt:145-230](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L145-L230)
- [AppGraph.kt:353-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L353-L367)
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)
- [SpeechController.kt:29-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L147)
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)

## Architecture Overview
The settings architecture follows a layered approach:
- UI layer (SettingsScreen) reads current settings and dispatches changes through AppGraph.
- AppGraph persists changes via SettingsStore and updates runtime components like the search provider, chat view model, speech controller, voice router, and agent gate.
- SettingsStore serializes AppSettings to a JSON file under a platform-specific root directory provided by Platform primitives.
- AgentGate provides the single opt-in boundary for all agent features. It is constructed early in AppGraph.init and receives a lambda that reloads AppSettings on every check, so the Assistant toggle takes effect on the next turn without preloading anything.
- Memory and schedule hooks are registered on AgentGate during initialization. When the assistant is off, turns never reach these hooks, so no memory item or schedule is written and no trigger is armed.
- ReasoningLevel drives engine turn parameters and stop tags used by the LLM engine.
- VoiceMode controls whether OS voice or Phonon natural voice is used, with AppGraph coordinating the VoiceRouter based on current settings and voice pack availability.
- SpeechController mirrors AppSettings.autoSpeakReplies and reacts immediately when the setting changes.

```mermaid
sequenceDiagram
participant UI as "SettingsScreen"
participant Graph as "AppGraph"
participant Store as "SettingsStore"
participant Gate as "AgentGate"
participant FS as "FileSystem"
participant Engine as "LlmEngine"
participant Speech as "SpeechController"
participant Router as "VoiceRouter"
UI->>Graph : updateSettings(AppSettings)
Graph->>Store : save(settings)
Store->>FS : write settings.json
Note over Gate : Every agent entry point calls gate.isEnabled,<br/>which reloads settings on each check
UI->>Graph : setSearchEnabled(true/false)
Graph->>Graph : switch SearchProvider
Graph->>UI : chat.refreshSettings()
UI->>Graph : setAgentEnabled(true/false)
Graph->>Store : persist agentEnabled
Note over Gate : Next turn sees the new value; no services are built yet
UI->>Graph : updateSettings(autoSpeakReplies)
Graph->>Speech : autoSpeak = next.autoSpeakReplies
alt next.autoSpeakReplies == false and speech is playing
Graph->>Speech : stopSpeaking()
end
Graph->>Router : useNatural = settings.voice == NATURAL && voicePack.isReady()
Note over Graph,Engine : Engine uses ReasoningLevel.toTurnParams() per turn
```

**Diagram sources**
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)
- [AppGraph.kt:145-230](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L145-L230)
- [AppGraph.kt:306-322](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L306-L322)
- [AppGraph.kt:353-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L353-L367)
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)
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
  - agentEnabled: Boolean default false for the assistant master switch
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
+Boolean agentEnabled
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
class AgentGate {
+isEnabled : Boolean
+registerPreTurnHook(hook) void
}
class MemoryStore
class MemorySaveHook
class MemoryForgetHook
class ScheduleStore
class ScheduleService
class ScheduleHook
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
AgentGate --> AppSettings : "reads settings.live"
MemorySaveHook --> AgentGate : "runs only when enabled"
MemoryForgetHook --> AgentGate : "runs only when enabled"
ScheduleHook --> AgentGate : "runs only when enabled"
```

**Diagram sources**
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)
- [AppGraph.kt:80-116](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L116)
- [AppGraph.kt:145-230](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L145-L230)
- [ReasoningLevel.kt:39-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L39-L102)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)

**Section sources**
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)

### Assistant Master Switch and Agent Gate
The assistant master switch is represented by `AppSettings.agentEnabled`, which defaults to false. Its behavior is intentionally conservative:
- Default disabled state: the app ships as a plain chat client until the user explicitly enables the assistant.
- Opt-in behavior: enabling the assistant does not construct services, preload models, request permissions, or touch stored plans, memory items, receipts, grants, or schedules. Those remain on disk and become reachable again when the switch is turned back on.
- Live read: AppGraph constructs AgentGate with a lambda that reloads AppSettings on every check. A toggle performed in Settings therefore applies to the next turn rather than requiring a restart.
- Minimal mutation: AppGraph.setAgentEnabled compares the incoming value with the persisted value and returns early when unchanged. Only the boolean is persisted through updateSettings.
- Hook isolation: MemorySaveHook, MemoryForgetHook, and ScheduleHook are registered on AgentGate. Because they run through the gate, an off-state turn reaches no parser and performs no agent-side work.

```mermaid
flowchart TD
Toggle["User toggles Assistant in Settings"] --> Call["AppGraph.setAgentEnabled(enabled)"]
Call --> Compare{"Same as persisted?"}
Compare --> |Yes| Noop["Return without writing"]
Compare --> |No| Persist["updateSettings(current.copy(agentEnabled = enabled))"]
Persist --> Save["SettingsStore.save(settings.json)"]
Save --> GateCheck["Next turn calls AgentGate.isEnabled"]
GateCheck --> Reload["Reload AppSettings"]
Reload --> Decision{"agentEnabled == true?"}
Decision --> |Yes| RunHooks["Run memory and schedule hooks"]
Decision --> |No| PlainChat["Render plain chat prompt only"]
```

**Diagram sources**
- [AppSettings.kt:43-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L43-L56)
- [AppGraph.kt:80-116](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L116)
- [AppGraph.kt:145-230](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L145-L230)
- [AppGraph.kt:353-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L353-L367)
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)

**Section sources**
- [AppSettings.kt:43-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L43-L56)
- [AppGraph.kt:80-116](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L116)
- [AppGraph.kt:145-230](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L145-L230)
- [AppGraph.kt:353-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L353-L367)
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)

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
  - updateSettings(next): persists new settings, syncs downloader auth token, applies speech autoSpeak behavior, handles model eviction, and preserves agent-enabled state
  - setSearchEnabled(enabled): switches search provider and persists toggle
  - agentEnabled(): reads current AgentGate.isEnabled
  - setAgentEnabled(enabled): persists only the assistant boolean when it differs from the current value
  - ensureModelLoaded(): lazily loads model based on active model
  - releaseSpeech(): releases OS speech resources when the app leaves the foreground
  - allowOversized(model): records user acknowledgement for oversized models
- SettingsScreen:
  - Reads settings into local state
  - Calls AppGraph.updateSettings on change
  - Triggers chat.refreshSettings() to propagate changes
  - Toggles web search via AppGraph.setSearchEnabled
  - Includes an Assistant section that calls AppGraph.setAgentEnabled and updates local state
  - Includes VoiceModePicker for OS vs Natural voice selection

```mermaid
sequenceDiagram
participant User as "User"
participant Screen as "SettingsScreen"
participant Graph as "AppGraph"
participant Store as "SettingsStore"
participant Gate as "AgentGate"
participant Speech as "SpeechController"
participant Router as "VoiceRouter"
User->>Screen : Toggle "Assistant"
Screen->>Graph : setAgentEnabled(checked)
alt same as persisted
Graph-->>Screen : return without writing
else different
Graph->>Store : save(settings.copy(agentEnabled = checked))
end
User->>Screen : Toggle "Auto speak replies"
Screen->>Graph : updateSettings(settings.copy(autoSpeakReplies=true))
Graph->>Store : save(settings)
Graph->>Speech : autoSpeak = next.autoSpeakReplies
alt previous value was false and speech is playing
Graph->>Speech : stopSpeaking()
end
Graph->>Router : useNatural = settings.voice == NATURAL && voicePack.isReady()
Screen->>Graph : updateSettings(settings)
Graph-->>Screen : persisted
Screen->>Graph : chat.refreshSettings()
Note over Gate : Next turn reloads settings and applies the new agentEnabled value
```

**Diagram sources**
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)
- [AppGraph.kt:306-322](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L306-L322)
- [AppGraph.kt:353-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L353-L367)
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)
- [ReasoningLevel.kt:60-74](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L60-L74)
- [SpeechController.kt:44-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L44-L56)

**Section sources**
- [AppGraph.kt:135-263](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L135-L263)
- [AppGraph.kt:306-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L306-L367)
- [SettingsScreen.kt:86-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L86-L90)
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)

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
- [AppGraph.kt:306-322](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L306-L322)
- [AppGraph.kt:164-172](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L164-L172)
- [SpeechController.kt:44-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L44-L56)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)

**Section sources**
- [AppSettings.kt:33-42](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L33-L42)
- [AppGraph.kt:164-172](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L164-L172)
- [AppGraph.kt:306-322](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L306-L322)
- [SpeechController.kt:29-147](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/SpeechController.kt#L29-L147)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)
- [SettingsScreen.kt:239-258](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L239-L258)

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
- For opt-in features such as the assistant switch, follow the minimal-mutation pattern: persist only the boolean, gate all side effects behind AgentGate, and let the next turn observe the updated value.

**Section sources**
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)
- [SettingsScreen.kt:86-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L86-L90)
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)
- [AppGraph.kt:135-263](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L135-L263)
- [AppGraph.kt:306-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L306-L367)

### Implementing Validation Rules
- Validate at the UI boundary before calling updateSettings.
- For numeric ranges, clamp or reject invalid values.
- For string-based identifiers (e.g., model IDs), resolve via known catalogs and fall back to safe defaults.
- Persist only validated states to avoid corrupting settings.json.
- For boolean flags that gate expensive or permission-requiring behavior, prefer a minimal setter that compares against the current persisted value and returns early when unchanged.

Patterns:
- Use companion object helpers for parsing and validation.
- Provide clear error messages in the UI.
- Ensure backward compatibility by ignoring unknown keys during deserialization.

**Section sources**
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)
- [SettingsScreen.kt:86-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L86-L90)
- [AppGraph.kt:353-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L353-L367)

### Handling Default Values
- Defaults are defined directly in AppSettings properties.
- SettingsStore.load() returns a fresh AppSettings instance when no file exists or deserialization fails.
- Tests verify round-trip persistence and default behavior.

Best practices:
- Choose defaults that keep the app functional out of the box.
- Avoid expensive features (e.g., web search, auto-speak, natural voice, agent tools) by default.
- Document defaults in UI tooltips or help text.
- Treat opt-in switches such as agentEnabled as disabled by default unless there is a strong reason to enable them.

**Section sources**
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)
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
- AppGraph composes SettingsStore, DownloadRepository, ChatRepository, LlmEngine, SpeechController, AgentGate, MemoryStore, MemorySaveHook, MemoryForgetHook, ScheduleStore, ScheduleService, and ScheduleHook.
- SettingsStore depends on FileSystem and kotlinx.serialization.
- Platform primitives supply storage roots and device facts.
- VoiceMode integrates with VoiceRouter for voice selection logic.
- AgentGate is constructed before any agent ticket registers hooks, making it the single opt-in boundary for memory, scheduling, and other agent behaviors.

```mermaid
graph TB
SS["SettingsScreen"] --> AG["AppGraph"]
AG --> ST["SettingsStore"]
AG --> DR["DownloadRepository"]
AG --> CR["ChatRepository"]
AG --> LE["LlmEngine"]
AG --> SC["SpeechController"]
AG --> AGATE["AgentGate"]
AG --> MS["MemoryStore"]
AG --> MSH["MemorySaveHook"]
AG --> MFH["MemoryForgetHook"]
AG --> SSCH["ScheduleStore"]
AG --> SSV["ScheduleService"]
AG --> SH["ScheduleHook"]
ST --> FS["okio.FileSystem"]
ST --> KS["kotlinx.serialization.Json"]
AG --> PL["Platform.*"]
AG --> VM["VoiceMode"]
VM --> VR["VoiceRouter"]
MSH --> AGATE
MFH --> AGATE
SH --> AGATE
```

**Diagram sources**
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)
- [AppGraph.kt:135-263](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L135-L263)
- [AppGraph.kt:306-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L306-L367)
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)
- [NaturalVoice.kt:15-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L15-L27)
- [Platform.kt:14-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt#L14-L51)

**Section sources**
- [AppGraph.kt:135-263](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L135-L263)
- [AppGraph.kt:306-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L306-L367)
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)

## Performance Considerations
- Serialization overhead is minimal due to small settings payload.
- File I/O is wrapped in runCatching to avoid blocking the UI thread with exceptions.
- Reasoning levels balance quality vs. latency via token budgets and wall-clock caps.
- Web search provider is lazily instantiated to avoid idle HTTP costs.
- Memory pressure handlers unload the model to free resources promptly.
- SpeechController enforces a hard listen timeout to prevent hot microphones from draining battery.
- Natural voice (Phonon) is loaded only while speaking and trimmed on memory pressure.
- Assistant gating avoids unnecessary work: when agentEnabled is false, no plan, memory, receipt, grant, or schedule is touched, and no trigger is armed.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Settings not persisting:
  - Verify platform storage root exists and is writable.
  - Check filesystem permissions on Android and iCloud exclusion on iOS.
- Corrupted settings.json:
  - Load() falls back to defaults; inspect logs around load/save boundaries.
- Assistant toggle appears ineffective:
  - Confirm AppGraph.setAgentEnabled is called and SettingsScreen updates local state.
  - Remember the change applies on the next turn because AgentGate reloads settings live.
  - Verify that no earlier code path bypasses the gate when checking agent capabilities.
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
- Inspect settings.json content for expected keys, including agentEnabled.
- Use tests similar to round-trip checks to validate persistence.
- For opt-in features, assert that turning the feature off does not mutate unrelated stored data.

**Section sources**
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)
- [ReasoningLevel.kt:98-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L98-L102)
- [AppGraph.kt:306-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L306-L367)
- [NaturalVoice.kt:24-27](file://shared/src/commonMain/kotlin/com/bonsai/chat/speech/NaturalVoice.kt#L24-L27)
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)

## Conclusion
The settings management system in Bonsai Chat combines a simple, robust data model with resilient persistence and reactive UI updates. The reasoning level system provides fine-grained control over thinking traces and performance characteristics. Speech preferences are integrated through SpeechController and synchronized by AppGraph so that enabling or disabling auto-speak has immediate, predictable behavior. Voice configuration supports both OS voice (default) and Natural voice (Phonon) with safe fallback behavior.

The assistant master switch adds a deliberate opt-in boundary. It is disabled by default, persists only a boolean, and lets AgentGate decide whether memory, scheduling, plans, reminders, and agent rows participate in the next turn. Because the gate reloads settings live, the switch applies without preloading services or touching stored data. By following the recommended patterns for adding fields, validating inputs, handling defaults, and planning migrations, teams can evolve the settings schema safely while preserving user preferences.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Example: Adding a New Setting Field
Steps:
- Add a nullable or defaulted property to AppSettings.
- Expose a control in SettingsScreen and call AppGraph.updateSettings with the updated object.
- If the setting affects runtime behavior, update AppGraph initialization or relevant services.
- Add tests to verify default and round-trip behavior.
- For opt-in features, follow the assistant switch pattern: persist only the boolean, gate side effects behind AgentGate, and apply the change on the next turn.

**Section sources**
- [AppSettings.kt:11-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L11-L56)
- [SettingsScreen.kt:86-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L86-L90)
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)
- [AppGraph.kt:135-263](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L135-L263)
- [AppGraph.kt:306-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L306-L367)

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

### Example: Adding an Opt-In Feature Like the Assistant Switch
Approach:
- Add a Boolean field to AppSettings with a disabled default.
- Create or reuse a gate such as AgentGate that reloads AppSettings on every check.
- Construct the gate early in AppGraph.init and register all related hooks behind it.
- Expose a minimal setter that compares the requested value with the persisted value and returns early when unchanged.
- Wire a SettingsScreen toggle that calls the setter and updates local state.
- Assert that turning the feature off does not construct services, preload models, request permissions, or modify unrelated stored data.

**Section sources**
- [AppSettings.kt:43-56](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt#L43-L56)
- [AppGraph.kt:80-116](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L116)
- [AppGraph.kt:145-230](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L145-L230)
- [AppGraph.kt:353-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L353-L367)
- [SettingsScreen.kt:112-134](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L112-L134)