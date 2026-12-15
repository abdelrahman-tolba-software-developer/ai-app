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

## Introduction
This document explains the conversation persistence flow for chat conversations: how a conversation is created, updated, and deleted; how it is serialized to JSON; and how it is stored on disk under a dedicated directory. It traces the full path from the UI-facing state in ChatViewModel through ChatRepository down to file system writes using okio and kotlinx-serialization. It also documents the Conversation data model, ID generation, timestamps, title management, message history, error handling, corruption recovery, backup strategies, and performance considerations for large histories.

## Project Structure
The persistence logic lives in the shared module under the chat package. The key files are:
- ChatModels.kt: Data classes and enums used by the persistence layer (Conversation, StoredMessage, ChatRoleDto).
- ChatRepository.kt: Persistence API that reads/writes one JSON file per conversation.
- ChatViewModel.kt: Orchestrates user actions, updates in-memory conversation state, and delegates persistence to ChatRepository.
- AppGraph.kt: Wires up FileSystem, root directory, and ChatRepository.
- Platform.*: Provides platform-specific roots and utilities such as currentTimeMillis().

```mermaid
graph TB
VM["ChatViewModel"] --> Repo["ChatRepository"]
Repo --> FS["okio.FileSystem"]
Repo --> JSON["kotlinx.serialization.Json"]
Repo --> Dir["<root>/conversations/"]
VM --> State["ChatUiState"]
Repo --> Models["Conversation / StoredMessage"]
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
- Conversation and StoredMessage: Serializable models representing a conversation and its messages.
- AppGraph: Creates ChatRepository with a shared FileSystem and root directory derived from platform storage.

Key responsibilities:
- ChatViewModel manages UI state and orchestrates persistence calls.
- ChatRepository handles JSON serialization/deserialization and file I/O.
- Platform primitives supply time and root directories.

**Section sources**
- [ChatViewModel.kt:29-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L250)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:7-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L7-L34)
- [AppGraph.kt:32-64](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L32-L64)

## Architecture Overview
The persistence architecture follows a layered approach:
- UI layer observes ChatViewModel.state.
- ChatViewModel updates in-memory Conversation and delegates persistence to ChatRepository.
- ChatRepository serializes Conversation to JSON and writes to <root>/conversations/<id>.json.
- Listing enumerates JSON files, deserializes each, and sorts by creation time.

```mermaid
sequenceDiagram
participant UI as "UI"
participant VM as "ChatViewModel"
participant Repo as "ChatRepository"
participant FS as "FileSystem"
participant JSON as "Json Serializer"
UI->>VM : send(text)
VM->>VM : build user message + update title
VM->>Repo : save(conversation)
Repo->>FS : createDirectories(dir)
Repo->>JSON : encodeToString(Conversation.serializer(), conversation)
Repo->>FS : write(dir / id.json, json)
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

ID generation:
- New conversations get an id composed of a prefix, current epoch milliseconds, and a random integer.

Timestamps:
- Created at conversation level uses platform currentTimeMillis().
- Each message records its own timestamp.

Title management:
- If the conversation has no prior messages, the first user message becomes the title (truncated).

Message history:
- Messages are appended in order; assistant messages include optional thinking, sources, and reasoning metadata.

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
}
class ChatRoleDto {
<<enumeration>>
USER
ASSISTANT
}
Conversation "1" o-- "*" StoredMessage : contains
StoredMessage --> ChatRoleDto : uses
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

### File System Operations and Error Handling
- Listing:
  - Enumerates directory contents, filters .json files, decodes each safely, and sorts by createdAtMs descending.
  - Individual file decoding failures are skipped; the whole list operation returns empty on unexpected errors.
- Saving:
  - Ensures directory exists, then writes the serialized JSON to the id-based filename.
  - Errors are swallowed via runCatching to avoid crashing the UI.
- Deleting:
  - Deletes the id-based JSON file; errors are ignored.

Corruption recovery:
- Malformed JSON files are skipped during listing due to per-file runCatching and getOrNull.
- Top-level catch ensures a corrupted directory listing does not break the app.

Backup strategies:
- The repository itself does not implement backups. A practical strategy is to back up the entire <root>/conversations/ directory periodically (e.g., via OS backup services or app export features). On iOS, the root directory excludes iCloud backup; users can manually back up the app’s sandbox area.

```mermaid
flowchart TD
LStart(["List Conversations"]) --> CheckDir{"Directory exists?"}
CheckDir --> |No| Empty["Return empty list"]
CheckDir --> |Yes| Iterate["Iterate files"]
Iterate --> Filter[".json only"]
Filter --> Decode["Decode JSON per file"]
Decode --> DecodeOK{"Decoded OK?"}
DecodeOK --> |No| Skip["Skip file"]
DecodeOK --> |Yes| Collect["Collect Conversation"]
Collect --> Sort["Sort by createdAtMs desc"]
Sort --> LEnd(["Return list"])
Skip --> Sort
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
- AppGraph wires:
  - FileSystem.SYSTEM and root directory from modelRootDir().
  - ChatRepository(fs, root).

```mermaid
graph LR
VM["ChatViewModel"] --> Engine["LlmEngine"]
VM --> Repo["ChatRepository"]
VM --> Settings["SettingsStore"]
VM --> RAG["RagAugmentor"]
Repo --> FS["okio.FileSystem"]
Repo --> Ser["kotlinx.serialization.Json"]
Repo --> Time["currentTimeMillis()"]
AG["AppGraph"] --> Repo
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
- Storage roots:
  - Android uses app-private external storage; iOS uses Application Support/models with iCloud backup exclusion.
- Memory pressure:
  - Global memory pressure handler unloads the model; this does not affect conversation persistence but reduces memory footprint.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Corrupted JSON files:
  - Decoding errors are caught per file; the file is skipped and the rest of the list continues.
  - If the entire directory listing fails, an empty list is returned.
- Missing directory:
  - Save creates the directory if it does not exist.
- Deletion issues:
  - Delete ignores exceptions; verify permissions and path correctness if files remain.
- Verification:
  - Use the provided test to validate round-trip save/list/delete behavior.

**Section sources**
- [ChatRepository.kt:19-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L47)
- [ChatRepositoryTest.kt:12-42](file://shared/src/commonTest/kotlin/com/bonsai/chat/chat/ChatRepositoryTest.kt#L12-L42)

## Conclusion
The conversation persistence flow integrates cleanly across layers: ChatViewModel manages state and orchestration, ChatRepository handles serialization and file I/O, and platform primitives provide storage roots and timestamps. The design supports schema evolution via ignoreUnknownKeys and default values, isolates file-level errors, and organizes conversations as one JSON file per conversation. For large histories, consider optimizing listing and sorting, and adopt external backup strategies to protect user data.