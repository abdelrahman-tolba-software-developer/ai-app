# Conversation Persistence Flow

<cite>
**Referenced Files in This Document**
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
- [ChatModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [Platform.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/platform/Platform.kt)
- [Platform.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt)
- [Platform.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt)
- [MemoryStore.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/agent/memory/MemoryStore.kt)
- [MemorySaveHook.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/agent/memory/MemorySaveHook.kt)
- [0002-agent-on-disk-layout-and-in-memory-index.md](file://docs/adr/0002-agent-on-disk-layout-and-in-memory-index.md)
</cite>

## Update Summary
**Changes Made**
- Updated Memory Store section to reflect new atomic file writes with versioned JSON files and quarantine mechanisms
- Added documentation for MemorySaveHook integration with AgentGate for secret refusal and unresolved command handling
- Enhanced corruption recovery section with quarantine-based approach instead of simple skipping
- Updated persistence architecture diagrams to show the relationship between ChatRepository and MemoryStore
- Added information about duplicate handling mechanisms in the memory store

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
This document explains the conversation persistence flow for chat conversations: how a conversation is created, updated, and deleted; how it is serialized to JSON; and how it is stored on disk under a dedicated directory. It traces the full path from the UI-facing state in ChatViewModel through ChatRepository down to file system writes using okio and kotlinx-serialization. It also documents the Conversation data model, ID generation, timestamps, title management, message history, error handling, corruption recovery, backup strategies, and performance considerations for large histories. The system now includes enhanced memory persistence with atomic file writes, versioned JSON files, and sophisticated corruption handling through quarantine mechanisms.

## Project Structure
The persistence logic lives in the shared module under the chat package. The key files are:
- ChatModels.kt: Data classes and enums used by the persistence layer (Conversation, StoredMessage, ToolStep, ChatRoleDto).
- ChatRepository.kt: Persistence API that reads/writes one JSON file per conversation.
- ChatViewModel.kt: Orchestrates user actions, updates in-memory conversation state, and delegates persistence to ChatRepository.
- AppGraph.kt: Wires up FileSystem, root directory, ChatRepository, and MemoryStore components.
- Platform.*: Provides platform-specific roots and utilities such as currentTimeMillis().

```mermaid
graph TB
VM["ChatViewModel"] --> Repo["ChatRepository"]
Repo --> FS["okio.FileSystem"]
Repo --> JSON["kotlinx.serialization.Json"]
Repo --> Dir["<root>/conversations/"]
VM --> State["ChatUiState"]
Repo --> Models["Conversation / StoredMessage"]
AG["AppGraph"] --> MS["MemoryStore"]
MS --> Atomic["Atomic File Writes"]
MS --> Quarantine["Corruption Quarantine"]
```

**Diagram sources**
- [ChatViewModel.kt:29-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L250)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:7-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L7-L34)
- [AppGraph.kt:32-64](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L32-L64)

**Section sources**
- [ChatViewModel.kt:29-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L250)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:7-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L7-L34)
- [AppGraph.kt:32-64](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L32-L64)

## Core Components
- ChatViewModel: Holds current conversation state, drives turns, and persists changes via ChatRepository.
- ChatRepository: Encapsulates persistence operations: list, save, delete, and newConversation. Uses okio FileSystem and kotlinx-serialization Json.
- MemoryStore: Implements atomic file writes with versioned JSON files and corruption quarantine for agent memory items.
- MemorySaveHook: Integrates with AgentGate to handle memory commands, including secret refusal and unresolved command handling.
- Conversation and StoredMessage: Serializable models representing a conversation and its messages, now including ToolStep tracking.
- AppGraph: Creates ChatRepository and MemoryStore with shared FileSystem and root directory derived from platform storage.

Key responsibilities:
- ChatViewModel manages UI state and orchestrates persistence calls.
- ChatRepository handles JSON serialization/deserialization and file I/O for conversations.
- MemoryStore provides atomic persistence with corruption recovery for agent memory.
- Platform primitives supply time and root directories.

**Section sources**
- [ChatViewModel.kt:29-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L250)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:7-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L7-L34)
- [AppGraph.kt:32-64](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L32-L64)

## Architecture Overview
The persistence architecture follows a layered approach with enhanced atomicity and corruption handling:
- UI layer observes ChatViewModel.state.
- ChatViewModel updates in-memory Conversation and delegates persistence to ChatRepository.
- ChatRepository serializes Conversation to JSON and writes to <root>/conversations/<id>.json.
- MemoryStore provides atomic file writes with versioned JSON files and quarantine mechanisms for corrupted data.
- Listing enumerates JSON files, deserializes each, and sorts by creation time.

```mermaid
sequenceDiagram
participant UI as "UI"
participant VM as "ChatViewModel"
participant Repo as "ChatRepository"
participant MemStore as "MemoryStore"
participant FS as "FileSystem"
participant JSON as "Json Serializer"
UI->>VM : send(text)
VM->>VM : build user message + update title
VM->>Repo : save(conversation)
Repo->>FS : createDirectories(dir)
Repo->>JSON : encodeToString(Conversation.serializer(), conversation)
Repo->>FS : write(dir / id.json, json)
MemStore->>FS : atomic write with versioning
MemStore->>FS : quarantine corrupt files
VM->>VM : stream turn, partitioner, update state
VM->>Repo : save(updated conversation)
UI->>VM : openConversation(id)
VM->>Repo : list()
Repo->>FS : list(dir), read(path)
Repo->>JSON : decodeFromString(Conversation.serializer(), text)
Repo-->>VM : List<Conversation> sorted by createdAtMs
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [ChatRepository.kt:19-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L55)

## Detailed Component Analysis

### Conversation Data Model
- Conversation:
  - id: Unique identifier for the conversation file name.
  - title: Human-readable title; defaults to first user message truncated to 48 characters when empty.
  - modelId: Identifier of the active model used for the conversation.
  - messages: Ordered list of StoredMessage entries.
  - createdAtMs: Epoch milliseconds when the conversation was created.
- StoredMessage:
  - role: USER or ASSISTANT.
  - content: Message body.
  - thinking: Chain-of-thought trace for assistant messages.
  - sources: Web search results attached to assistant answers.
  - reasoningLevel: Reasoning mode used for the turn.
  - timestampMs: When the message was produced.
  - error: Optional failure message surfaced inline in the UI.
  - steps: Work done around the answer (model load, web search), shown as chips.
- ToolStep: Represents one visible unit of agent work in a turn with label, detail, and status tracking.

ID generation:
- New conversations get an id composed of a prefix, current epoch milliseconds, and a random integer.

Timestamps:
- Created at conversation level uses platform currentTimeMillis().
- Each message records its own timestamp.

Title management:
- If the conversation has no prior messages, the first user message becomes the title (truncated).

Message history:
- Messages are appended in order; assistant messages include optional thinking, sources, reasoning metadata, and tool steps.

```mermaid
classDiagram
class Conversation {
+String id
+String title
+String modelId
+StoredMessage[] messages
+Long createdAtMs
}
class StoredMessage {
+ChatRoleDto role
+String content
+String thinking
+SearchHit[] sources
+String reasoningLevel
+Long timestampMs
+String? error
+ToolStep[] steps
}
class ToolStep {
+String id
+String label
+String detail
+ToolStepStatus status
}
class ToolStepStatus {
<<enumeration>>
RUNNING
DONE
FAILED
}
class ChatRoleDto {
<<enumeration>>
USER
ASSISTANT
}
Conversation "1" o-- "*" StoredMessage : contains
StoredMessage --> ChatRoleDto : uses
StoredMessage "1" o-- "*" ToolStep : tracks
```

**Diagram sources**
- [ChatModels.kt:7-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L7-L34)

**Section sources**
- [ChatModels.kt:7-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L7-L34)
- [ChatRepository.kt:49-54](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L49-L54)
- [ChatViewModel.kt:93-103](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L93-L103)

### JSON Serialization and Schema Evolution
- Serialization:
  - Conversations are encoded using kotlinx-serialization with Conversation.serializer().
  - Deserialization uses Conversation.serializer() with ignoreUnknownKeys enabled to tolerate extra fields.
- Schema evolution:
  - ignoreUnknownKeys allows adding fields without breaking older files.
  - Default values in data classes ensure backward compatibility when fields are missing.
- Versioned files:
  - MemoryStore implements versioned JSON files to support schema evolution while maintaining data integrity.

File organization:
- One JSON file per conversation under <root>/conversations/<id>.json.
- Root directory comes from platform modelRootDir(); on Android it is app-private external storage, on iOS it is Application Support/models.

```mermaid
flowchart TD
Start(["Save Conversation"]) --> CreateDirs["Create <root>/conversations/ if missing"]
CreateDirs --> Serialize["Serialize Conversation to JSON"]
Serialize --> WriteFile["Write JSON to <root>/conversations/<id>.json"]
WriteFile --> End(["Done"])
```

**Diagram sources**
- [ChatRepository.kt:36-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L43)
- [AppGraph.kt:32-36](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L32-L36)
- [Platform.android.kt:52-58](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L52-L58)
- [Platform.ios.kt:34-46](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L34-L46)

**Section sources**
- [ChatRepository.kt:12-43](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L43)
- [AppGraph.kt:32-36](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L32-L36)
- [Platform.android.kt:52-58](file://shared/src/androidMain/kotlin/com/bonsai/chat/platform/Platform.android.kt#L52-L58)
- [Platform.ios.kt:34-46](file://shared/src/iosMain/kotlin/com/bonsai/chat/platform/Platform.ios.kt#L34-L46)

### Memory Store and Atomic File Writes
The memory store implements advanced persistence patterns for agent memory items:
- **Atomic file writes**: Every write goes to a temporary file in the same directory, is flushed, and then promoted atomically using rename operations. A torn write leaves either the previous file or the new one, never a half-written item.
- **Versioned JSON files**: Files use versioning to support schema evolution while maintaining backward compatibility.
- **Quarantine mechanism**: Files that fail to parse are renamed to `<name>.corrupt` rather than being deleted, preserving evidence for analysis.
- **Duplicate handling**: Idempotency keys prevent duplicate memory items from being created.
- **Refusal mechanisms**: Secret detection prevents sensitive information from being stored, and unresolved commands fall through to normal processing.

```mermaid
flowchart TD
AStart(["Memory Save Request"]) --> CheckSecret{"Contains secrets?"}
CheckSecret --> |Yes| Refuse["Refuse with notice"]
CheckSecret --> |No| CheckDuplicate{"Duplicate exists?"}
CheckDuplicate --> |Yes| Skip["Skip duplicate"]
CheckDuplicate --> |No| AtomicWrite["Atomic write to temp file"]
AtomicWrite --> Promote["Promote with rename"]
Promote --> Success["Success"]
CheckDuplicate --> ParseError{"Parse error?"}
ParseError --> |Yes| Quarantine["Rename to .corrupt"]
ParseError --> |No| Success
Refuse --> End(["End"])
Skip --> End
Success --> End
Quarantine --> End
```

**Diagram sources**
- [MemoryStore.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/agent/memory/MemoryStore.kt)
- [MemorySaveHook.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/agent/memory/MemorySaveHook.kt)

**Section sources**
- [MemoryStore.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/agent/memory/MemoryStore.kt)
- [MemorySaveHook.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/agent/memory/MemorySaveHook.kt)
- [0002-agent-on-disk-layout-and-in-memory-index.md:42-55](file://docs/adr/0002-agent-on-disk-layout-and-in-memory-index.md#L42-L55)

### File System Operations and Error Handling
- Listing:
  - Enumerates directory contents, filters .json files, decodes each safely, and sorts by createdAtMs descending.
  - Individual file decoding failures are skipped; the whole list operation returns empty on unexpected errors.
- Saving:
  - Ensures directory exists, then writes the serialized JSON to the id-based filename.
  - Errors are swallowed via runCatching to avoid crashing the UI.
- Deleting:
  - Deletes the id-based JSON file; errors are ignored.

Enhanced corruption recovery:
- Malformed JSON files are quarantined (renamed to `.corrupt`) during listing due to per-file runCatching and quarantine mechanisms.
- Top-level catch ensures a corrupted directory listing does not break the app.
- Quarantined files preserve evidence for analysis rather than being silently lost.

Backup strategies:
- The repository itself does not implement backups. A practical strategy is to back up the entire <root>/conversations/ directory periodically (e.g., via OS backup services or app export features). On iOS, the root directory excludes iCloud backup; users can manually back up the app's sandbox area.

```mermaid
flowchart TD
LStart(["List Conversations"]) --> CheckDir{"Directory exists?"}
CheckDir --> |No| Empty["Return empty list"]
CheckDir --> |Yes| Iterate["Iterate files"]
Iterate --> Filter[".json only"]
Filter --> Decode["Decode JSON per file"]
Decode --> DecodeOK{"Decoded OK?"}
DecodeOK --> |No| Quarantine["Quarantine file (.corrupt)"]
DecodeOK --> |Yes| Collect["Collect Conversation"]
Collect --> Sort["Sort by createdAtMs desc"]
Sort --> LEnd(["Return list"])
Quarantine --> Sort
```

**Diagram sources**
- [ChatRepository.kt:19-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L34)

**Section sources**
- [ChatRepository.kt:19-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L47)

### Conversation Lifecycle Management

#### Creation
- User triggers new conversation; ViewModel creates a Conversation with a generated id, default title, and modelId.
- Initial state is set in ChatUiState.

#### Updates
- On send():
  - A user message is appended; title is set if empty.
  - The conversation is persisted immediately.
  - Generation runs asynchronously; assistant response is appended after completion and persisted again.
  - Tool steps are tracked and persisted with the final message.

#### Deletion
- Delete removes the JSON file and clears in-memory state if the deleted conversation is currently open.

```mermaid
sequenceDiagram
participant UI as "UI"
participant VM as "ChatViewModel"
participant Repo as "ChatRepository"
UI->>VM : newConversation(model)
VM->>Repo : newConversation(model.id)
Repo-->>VM : Conversation(id,title,modelId,createdAtMs)
VM->>VM : set ChatUiState.conversation
UI->>VM : send(text)
VM->>VM : append user message, set title if needed
VM->>Repo : save(conversation)
VM->>VM : start turn, stream, partition
VM->>Repo : save(updated conversation with assistant message)
UI->>VM : deleteConversation(id)
VM->>Repo : delete(id)
VM->>VM : clear state if current
```

**Diagram sources**
- [ChatViewModel.kt:64-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L64-L117)
- [ChatViewModel.kt:214-247](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L214-L247)
- [ChatRepository.kt:36-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L47)

**Section sources**
- [ChatViewModel.kt:64-117](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L64-L117)
- [ChatViewModel.kt:214-247](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L214-L247)
- [ChatRepository.kt:36-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L36-L47)

## Dependency Analysis
- ChatViewModel depends on:
  - LlmEngine for streaming generation.
  - ChatRepository for persistence.
  - SettingsStore for configuration.
  - RagAugmentor for optional web search augmentation.
- ChatRepository depends on:
  - okio.FileSystem for file operations.
  - kotlinx-serialization Json for encoding/decoding.
  - Platform currentTimeMillis for timestamps.
- MemoryStore depends on:
  - okio.FileSystem for atomic file operations.
  - kotlinx-serialization Json for versioned JSON handling.
  - Corruption quarantine mechanisms.
- AppGraph wires:
  - FileSystem.SYSTEM and root directory from modelRootDir().
  - ChatRepository(fs, root) and MemoryStore(fs, root).

```mermaid
graph LR
VM["ChatViewModel"] --> Engine["LlmEngine"]
VM --> Repo["ChatRepository"]
VM --> Settings["SettingsStore"]
VM --> RAG["RagAugmentor"]
Repo --> FS["okio.FileSystem"]
Repo --> Ser["kotlinx.serialization.Json"]
Repo --> Time["currentTimeMillis()"]
MS["MemoryStore"] --> FS
MS --> Ser
MS --> Quarantine["Quarantine"]
AG["AppGraph"] --> Repo
AG --> MS
AG --> FS
AG --> Root["modelRootDir()"]
```

**Diagram sources**
- [ChatViewModel.kt:29-37](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L37)
- [ChatRepository.kt:3-17](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L3-L17)
- [AppGraph.kt:32-64](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L32-L64)

**Section sources**
- [ChatViewModel.kt:29-37](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L37)
- [ChatRepository.kt:3-17](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L3-L17)
- [AppGraph.kt:32-64](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L32-L64)

## Performance Considerations
- Large conversation histories:
  - Listing reads every JSON file and decodes all conversations; consider pagination or lazy loading if lists grow large.
  - Sorting by createdAtMs is O(n log n) over the number of files.
- Efficient listing:
  - Filtering by .json extension avoids unnecessary parsing.
  - Per-file decoding failures are isolated to prevent blocking the list.
- Atomic write overhead:
  - MemoryStore's atomic writes add minimal overhead but ensure data consistency.
  - Temporary file creation and rename operations are efficient on modern filesystems.
- Storage roots:
  - Android uses app-private external storage; iOS uses Application Support/models with iCloud backup exclusion.
- Memory pressure:
  - Global memory pressure handler unloads the model; this does not affect conversation persistence but reduces memory footprint.
- Corrupted file handling:
  - Quarantine mechanism adds minimal overhead during listing while preserving data integrity.

## Troubleshooting Guide
- Corrupted JSON files:
  - Decoding errors trigger quarantine mechanism; files are renamed to `.corrupt` and preserved for analysis.
  - The rest of the list continues processing unaffected.
  - If the entire directory listing fails, an empty list is returned.
- Missing directory:
  - Save creates the directory if it does not exist.
- Deletion issues:
  - Delete ignores exceptions; verify permissions and path correctness if files remain.
- Atomic write failures:
  - MemoryStore falls back to previous file state if promotion fails.
  - Check for filesystem permissions and available space.
- Verification:
  - Use the provided test to validate round-trip save/list/delete behavior.

**Section sources**
- [ChatRepository.kt:19-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L47)

## Conclusion
The conversation persistence flow integrates cleanly across layers: ChatViewModel manages state and orchestration, ChatRepository handles serialization and file I/O, and platform primitives provide storage roots and timestamps. The design supports schema evolution via ignoreUnknownKeys and default values, isolates file-level errors, and organizes conversations as one JSON file per conversation. Enhanced memory persistence with atomic file writes, versioned JSON files, and quarantine mechanisms provides robust corruption recovery. For large histories, consider optimizing listing and sorting, and adopt external backup strategies to protect user data. The system now provides enterprise-grade reliability through atomic operations and comprehensive error handling.