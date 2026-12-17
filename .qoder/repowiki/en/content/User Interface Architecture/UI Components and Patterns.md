# UI Components and Patterns

<cite>
**Referenced Files in This Document**
- [App.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt)
- [ChatScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt)
- [MessageBubble.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt)
- [ThinkingSection.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt)
- [ModelPickerScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt)
- [SettingsScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt)
- [Components.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/common/Components.kt)
- [Format.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/common/Format.kt)
</cite>

## Table of Contents
1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Core Components](#core-components)
4. [Shared Component Library](#shared-component-library)
5. [Architecture Overview](#architecture-overview)
6. [Detailed Component Analysis](#detailed-component-analysis)
7. [Dependency Analysis](#dependency-analysis)
8. [Performance Considerations](#performance-considerations)
9. [Troubleshooting Guide](#troubleshooting-guide)
10. [Conclusion](#conclusion)

## Introduction
This document explains the reusable UI components and design patterns used in Bonsai Chat’s Compose UI layer. It focuses on:
- MessageBubble for chat messages with user/assistant styling, error display, sources, reasoning labels, clock labels, and optional text-to-speech controls
- ThinkingSection for collapsible chain-of-thought traces with streaming indicators
- ModelCard (inside ModelPickerScreen) for model selection, download status, size, RAM requirements, quantization tags, and selection state
- SettingsScreen as a consistent settings surface using FilterChip, Switch, SectionCard, and per-model storage controls
- A shared component library including IconTap, Tag, StatusBadge, SectionCard, DownloadProgressBlock, and TypingDots
- Multiplatform formatting utilities for human-readable sizes, speeds, percentages, ETA, phase labels, quantization tags, and clock labels
- Theming via MaterialTheme, typography usage, layout responsiveness, accessibility considerations, animation patterns, and performance techniques for streaming and large lists

## Project Structure
The UI is organized by feature screens under shared/src/commonMain/kotlin/com/bonsai/chat/ui:
- App.kt: Root navigation and theme wrapper
- chat/: ChatSurface, MessageBubble, ThinkingSection
- model/: ModelPickerScreen (includes ModelCard)
- settings/: SettingsScreen
- common/: Shared visual vocabulary and multiplatform formatting helpers

```mermaid
graph TB
A["App.kt<br/>Root + Navigation"] --> B["ChatScreen.kt<br/>Chat Surface"]
A --> C["ModelPickerScreen.kt<br/>Model Picker + ModelCard"]
A --> D["SettingsScreen.kt<br/>Settings Surface"]
B --> E["MessageBubble.kt<br/>Message Bubble"]
B --> F["ThinkingSection.kt<br/>Thinking Trace"]
E --> G["common/Components.kt<br/>IconTap, Tag, StatusBadge,<br/>SectionCard, DownloadProgressBlock,<br/>TypingDots"]
E --> H["common/Format.kt<br/>clockLabel, humanBytes,<br/>speedLabel, etaLabel"]
C --> G
C --> H
D --> G
D --> H
```

**Diagram sources**
- [App.kt:37-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L37-L100)
- [ChatScreen.kt:53-228](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L228)
- [MessageBubble.kt:23-226](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L23-L226)
- [ThinkingSection.kt:32-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L32-L85)
- [ModelPickerScreen.kt:50-225](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L50-225)
- [SettingsScreen.kt:36-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-156)
- [Components.kt:56-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/common/Components.kt#L56-L367)
- [Format.kt:11-174](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/common/Format.kt#L11-L174)

**Section sources**
- [App.kt:37-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L37-L100)

## Core Components
- MessageBubble: Renders a single message with role-aware styling, optional thinking section, error text, citation chips, reasoning level label, clock label, and optional speaker control.
- ThinkingSection: Collapsible card showing chain-of-thought text with streaming indicator, expand/collapse toggle, and scrollable content.
- ModelCard: Displays model name, size, RAM requirement, speculative-decoding readiness, quantization tag, and dynamic download status with progress and actions.
- SettingsScreen: Provides reasoning defaults, web search toggle, large model visibility, and per-model storage management using SectionCard.

Key responsibilities:
- Role-based visual distinction between user and assistant messages
- Stream-safe rendering for partial answers and thinking traces
- Consistent use of Material3 tokens for colors, shapes, and typography
- Stable keys and minimal recomposition for long lists and streaming updates
- Shared visual primitives for icons, tags, badges, sections, progress blocks, and typing animations

**Section sources**
- [MessageBubble.kt:41-226](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L41-L226)
- [ThinkingSection.kt:32-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L32-L85)
- [ModelPickerScreen.kt:131-208](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L131-L208)
- [SettingsScreen.kt:36-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L156)

## Shared Component Library
The shared library centralizes visual primitives and formatting so screens stay consistent across platforms and themes.

- IconTap: Circular icon button with a 44dp touch target, press scale feedback, and ambient tinting.
- Tag: Compact pill with label, container color, content color, optional leading glyph, and shape.
- StatusBadge: Maps ModelStatus to a readable badge with appropriate colors.
- SectionCard: Reusable settings/picker section with title, optional subtitle, trailing widget, and padded content surface.
- DownloadProgressBlock: Animated determinate or indeterminate bar with phase label, percentage, failure reason, and optional downloaded/speed/remaining stats.
- TypingDots: Three-dot pulsing animation indicating assistant composition.

Formatting utilities are multiplatform-safe and avoid JVM-only APIs:
- humanBytes, percentOf, totalBytesOf, bytesDoneOf, speedOf, etaOf
- progressFraction, percentFor, percentLabel, displayPercent, displayPercentLabel
- speedLabel, etaLabel, phaseLabel
- quantOf for extracting quantization from file names
- clockLabel for localized AM/PM timestamps

```mermaid
flowchart TD
Start(["Use shared library"]) --> Icon["IconTap"]
Start --> TagComp["Tag"]
Start --> Badge["StatusBadge"]
Start --> Section["SectionCard"]
Start --> Progress["DownloadProgressBlock"]
Start --> Dots["TypingDots"]
Start --> Format["Format helpers"]
Icon --> Theme["MaterialTheme colors"]
TagComp --> Theme
Badge --> Theme
Section --> Theme
Progress --> Theme
Dots --> Theme
Format --> Output["Human-readable strings"]
```

**Diagram sources**
- [Components.kt:88-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/common/Components.kt#L88-L367)
- [Format.kt:19-174](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/common/Format.kt#L19-L174)

**Section sources**
- [Components.kt:56-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/common/Components.kt#L56-L367)
- [Format.kt:11-174](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/common/Format.kt#L11-L174)

## Architecture Overview
Navigation is a simple enum-driven state machine at the root. The app initializes global graph dependencies, decides the initial screen based on model readiness, and routes to MODEL, DOWNLOAD, CHAT, or SETTINGS.

```mermaid
sequenceDiagram
participant Root as "App.kt"
participant Picker as "ModelPickerScreen.kt"
participant Chat as "ChatScreen.kt"
participant Settings as "SettingsScreen.kt"
Root->>Root : init()
Root->>Root : decide screen from activeModelReady()
alt not ready
Root->>Picker : render MODEL
Picker-->>Root : onContinue / onOpenSettings
else ready
Root->>Chat : render CHAT
Chat-->>Root : onManageModels / onOpenSettings / onOpenDownloads
end
Root->>Settings : render SETTINGS when requested
```

**Diagram sources**
- [App.kt:37-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L37-L100)
- [ModelPickerScreen.kt:50-129](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L50-L129)
- [ChatScreen.kt:53-228](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L228)
- [SettingsScreen.kt:36-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L156)

## Detailed Component Analysis

### MessageBubble
Purpose:
- Display a persisted message with role-specific layout and styling
- Show optional thinking trace above the answer for assistant messages
- Render errors, citation chips, reasoning level label, clock label, and optional speaker control

Behavior:
- Uses rounded corners and background color based on role
- Aligns user messages to the end and assistant to the start
- Embeds ThinkingSection when present and not user
- Shows error text and up to four source chips
- Displays reasoning level label for non-user, non-error messages with content
- Shows a localized clock label and optional speaker icon for accessible reading

Accessibility and UX:
- Uses semantic roles through Material3 Text and layout primitives
- Error text uses error color for quick recognition
- Citation chips provide concise references
- Speaker control toggles read aloud and supports barge-in behavior

```mermaid
flowchart TD
Start(["Render MessageBubble"]) --> RoleCheck{"Is User?"}
RoleCheck --> |Yes| UserStyle["User style:<br/>end-aligned,<br/>primaryContainer bg"]
RoleCheck --> |No| AssistantStyle["Assistant style:<br/>start-aligned,<br/>surface bg + outline border"]
AssistantStyle --> HasThinking{"Has thinking?"}
HasThinking --> |Yes| ShowThinking["Render ThinkingSection"]
HasThinking --> |No| SkipThinking["Skip"]
ShowThinking --> Content["Render content bubble"]
SkipThinking --> Content
Content --> Empty{"Empty assistant content?"}
Empty --> |Yes| Ellipsis["Render ellipsis"]
Empty --> |No| Text["Render message text"]
Ellipsis --> Footer
Text --> Footer
Footer --> Error{"Has error?"}
Error --> |Yes| ShowError["Render error text"]
Error --> |No| Sources{"Has sources?"}
ShowError --> Sources
Sources --> |Yes| Chips["Render SourceChips"]
Sources --> |No| Reasoning{"Non-user, no error, has content?"}
Chips --> Reasoning
Reasoning --> |Yes| Label["Render reasoning level label"]
Reasoning --> |No| Clock["Render clock label"]
Label --> Clock
Clock --> Speak{"Speakable?"}
Speak --> |Yes| Speaker["Render speaker control"]
Speak --> |No| End(["Done"])
Speaker --> End
```

**Diagram sources**
- [MessageBubble.kt:41-226](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L41-L226)

**Section sources**
- [MessageBubble.kt:41-226](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L41-L226)

### ThinkingSection
Purpose:
- Visualize chain-of-thought reasoning with an expandable area
- Indicate streaming vs completed state
- Provide a toggle to collapse/expand

Behavior:
- Early return if text is empty
- Header shows “Thinking…” while streaming, otherwise “Thought for a while”
- AnimatedVisibility expands/shrinks content with vertical animations
- Monospace font, capped height, and vertical scrolling for long traces

```mermaid
flowchart TD
Enter(["Enter ThinkingSection"]) --> Empty{"Text empty?"}
Empty --> |Yes| Exit(["Exit"])
Empty --> |No| Header["Show header with streaming label"]
Header --> Toggle["Show expand/collapse button"]
Toggle --> Visible{"Collapsed?"}
Visible --> |Yes| Hidden["AnimatedVisibility hidden"]
Visible --> |No| Body["Render scrollable monospace body"]
Hidden --> Exit
Body --> Exit
```

**Diagram sources**
- [ThinkingSection.kt:32-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L32-L85)

**Section sources**
- [ThinkingSection.kt:32-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L32-L85)

### ModelCard (inside ModelPickerScreen)
Purpose:
- Present a model card with name, size, RAM requirement, speculative-decoding readiness, and quantization tag
- Show live download status, progress, and actions (download/resume/pause/delete/use)

Behavior:
- Recommended badge shown for suggested model
- Status branches: READY, DOWNLOADING, PAUSED, TOO_LARGE_FOR_DEVICE, FAILED/CORRUPT
- Progress indicator shows bytes done/total, rate, and ETA when available
- Actions change based on current status
- Uses StatusBadge and DownloadProgressBlock for consistent visuals

```mermaid
flowchart TD
Start(["Render ModelCard"]) --> Info["Display name, size, RAM, MTP flag, quant tag"]
Info --> Status{"Status"}
Status --> |READY| Ready["Show 'Downloaded' + Use/Delete"]
Status --> |DOWNLOADING| Downloading["Progress bar + Pause"]
Status --> |PAUSED| Paused["Paused notice + Resume"]
Status --> |TOO_LARGE| Unsupported["Not supported on this device"]
Status --> |FAILED/CORRUPT| Failed["Show reason + Redownload/Download"]
Ready --> End(["Done"])
Downloading --> End
Paused --> End
Unsupported --> End
Failed --> End
```

**Diagram sources**
- [ModelPickerScreen.kt:131-208](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L131-L208)

**Section sources**
- [ModelPickerScreen.kt:50-225](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L50-L225)

### SettingsScreen
Purpose:
- Configure default reasoning level, internet search, large model visibility
- Manage per-model storage (use, delete, download/resume)

Behavior:
- FilterChip group for reasoning levels
- Switches for features
- List of models with status, size, and action buttons
- Persists changes through AppGraph and refreshes chat settings
- Uses SectionCard for consistent grouping

```mermaid
flowchart TD
Enter(["Enter SettingsScreen"]) --> Defaults["Select reasoning level"]
Defaults --> Features["Toggle Internet search & Large models"]
Features --> Models["List models with status + actions"]
Models --> Persist["Persist via AppGraph.updateSettings"]
Persist --> Refresh["Refresh chat settings"]
Refresh --> Exit(["Back to chat"])
```

**Diagram sources**
- [SettingsScreen.kt:36-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L156)

**Section sources**
- [SettingsScreen.kt:36-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L156)

### ChatScreen Composition and Streaming Flow
Responsibilities:
- Maintain conversation list, streaming state, and input
- Auto-scroll to newest item during generation
- Compose ThinkingSection and MessageBubble for streaming output
- Provide reasoning-level segmented control and search override

```mermaid
sequenceDiagram
participant User as "User"
participant Chat as "ChatScreen.kt"
participant VM as "ViewModel (AppGraph.chat)"
participant Bubble as "MessageBubble.kt"
participant Think as "ThinkingSection.kt"
User->>Chat : Type message + tap Send
Chat->>VM : send(text, overrideSearchEnabled)
VM-->>Chat : streamingThinking / streamingAnswer updates
Chat->>Think : render thinking (streaming=true)
Chat->>Bubble : render partial answer
VM-->>Chat : finished -> append to conversation
Chat->>Bubble : render final message with thinking/sources/reasoning/clock
```

**Diagram sources**
- [ChatScreen.kt:53-228](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L228)
- [MessageBubble.kt:41-226](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L41-L226)
- [ThinkingSection.kt:32-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L32-L85)

**Section sources**
- [ChatScreen.kt:53-228](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L228)

## Dependency Analysis
High-level relationships among UI components:
- App orchestrates navigation and theme
- ChatScreen composes MessageBubble and ThinkingSection
- ModelPickerScreen composes ModelCard
- SettingsScreen provides configuration that affects ChatScreen behavior
- MessageBubble and other screens consume shared components and formatting utilities

```mermaid
graph LR
App["App.kt"] --> Chat["ChatScreen.kt"]
App --> Picker["ModelPickerScreen.kt"]
App --> Settings["SettingsScreen.kt"]
Chat --> Bubble["MessageBubble.kt"]
Chat --> Think["ThinkingSection.kt"]
Picker --> Card["ModelCard (in ModelPickerScreen.kt)"]
Bubble --> Common["common/Components.kt"]
Bubble --> Format["common/Format.kt"]
Picker --> Common
Picker --> Format
Settings --> Common
Settings --> Format
```

**Diagram sources**
- [App.kt:37-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L37-L100)
- [ChatScreen.kt:53-228](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L228)
- [MessageBubble.kt:41-226](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L41-L226)
- [ThinkingSection.kt:32-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L32-L85)
- [ModelPickerScreen.kt:50-225](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L50-L225)
- [SettingsScreen.kt:36-156](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/settings/SettingsScreen.kt#L36-L156)
- [Components.kt:56-367](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/common/Components.kt#L56-L367)
- [Format.kt:11-174](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/common/Format.kt#L11-L174)

**Section sources**
- [App.kt:37-100](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/App.kt#L37-L100)

## Performance Considerations
- Lazy list with stable keys: Conversation items use a composite key to minimize recompositions and preserve state across updates.
- Minimal recomposition for streaming: Streaming row uses two mutableStateOf strings so token deltas only update the affected Text nodes.
- Scroll management: Animate scroll to bottom during generation to keep the latest content visible without full re-layout.
- Animation efficiency: AnimatedVisibility with enter/exit transitions avoids unnecessary layout passes; content is capped in height and scrolled internally.
- Memory footprint: ThinkingSection caps max lines and height to prevent excessive memory usage for very long traces.
- Shared components reuse theme tokens and avoid per-screen branches, reducing redundant calculations.
- Formatting functions are pure and deterministic, avoiding expensive locale-dependent operations.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Thinking trace not appearing: Ensure the message has non-empty thinking content; ThinkingSection returns early when text is empty.
- Streaming answer not updating: Verify the streaming row is rendered and that the underlying state emits updates; ensure the list scrolls to the bottom during generation.
- Download stuck or failed: Check status branch in ModelCard; FAILED/CORRUPT states show reasons and allow redownload; PAUSED allows resume.
- Metered network warning: When on cellular, downloads may prompt confirmation; the banner indicates metered network usage.
- Missing clock label: clockLabel returns empty for sentinel timestamps; ensure valid timestampMs values are passed.
- Incorrect percentage or speed: Use displayPercentLabel, speedLabel, and etaLabel from Format.kt to avoid platform-specific rounding.

**Section sources**
- [ThinkingSection.kt:32-85](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ThinkingSection.kt#L32-L85)
- [ChatScreen.kt:53-228](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L53-L228)
- [ModelPickerScreen.kt:50-225](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/model/ModelPickerScreen.kt#L50-L225)
- [Format.kt:19-174](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/common/Format.kt#L19-L174)

## Conclusion
Bonsai Chat’s UI layer leverages a small set of focused, reusable components:
- MessageBubble for role-aware messaging with optional thinking, citations, reasoning labels, clock labels, and speaker controls
- ThinkingSection for collapsible, animated chain-of-thought visualization
- ModelCard for clear model selection and download lifecycle feedback
- SettingsScreen for consistent configuration and storage management
- A shared component library providing IconTap, Tag, StatusBadge, SectionCard, DownloadProgressBlock, and TypingDots
- Multiplatform formatting utilities ensuring consistent human-readable outputs across platforms

The architecture favors simple navigation, stable keys, and minimal recomposition to deliver smooth streaming experiences. Theming relies on Material3 tokens, ensuring consistency across screens. For future enhancements, consider adding markdown rendering within MessageBubble, expanding responsive layouts for tablets, and introducing custom composables for repeated patterns like settings rows.

[No sources needed since this section summarizes without analyzing specific files]