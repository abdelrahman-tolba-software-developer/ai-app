# Conversation Management

<cite>
**Referenced Files in This Document**
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
- [ChatModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [ReasoningLevel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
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
This document explains conversation management inside the chat engine. It focuses on how a single turn is orchestrated end-to-end, how message state is managed and persisted, how the LLM engine is integrated, and how memory and context are handled for long conversations. The primary orchestrator is `ChatViewModel`, which coordinates search augmentation, prompt construction, streaming generation, partitioning of thinking versus answer content, UI state updates, and persistence through `ChatRepository`.

## Project Structure
The relevant code lives under the shared Kotlin module:
- Chat domain models and repository: `shared/src/commonMain/kotlin/com/bonsai/chat/chat`
- Engine abstraction and data types: `shared/src/commonMain/kotlin/com/bonsai/chat/engine`
- Reasoning level configuration: `shared/src/commonMain/kotlin/com/bonsai/chat/thinking`
- Application graph wiring: `shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt`

```mermaid
graph TB
subgraph "Chat Domain"
VM["ChatViewModel"]
Repo["ChatRepository"]
Models["Conversation / StoredMessage / ChatUiState"]
end
subgraph "Engine Abstraction"
Engine["LlmEngine"]
Msg["EngineMessage"]
Params["TurnParams"]
end
subgraph "Configuration"
Level["ReasoningLevel"]
end
subgraph "App Wiring"
Graph["AppGraph"]
end
Graph --> VM
VM --> Repo
VM --> Engine
VM --> Level
Engine --> Msg
Engine --> Params
VM --> Models
```

**Diagram sources**
- [ChatViewModel.kt:29-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L250)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:7-49](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L7-L49)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)

**Section sources**
- [ChatViewModel.kt:29-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L250)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:7-49](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L7-L49)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)

## Core Components
- `ChatViewModel`: Orchestrates one chat turn from user input to assistant response, including optional web search augmentation, prompt assembly, streaming, partitioning, UI state updates, and persistence.
- `ChatRepository`: Provides data access patterns for conversation history with JSON files per conversation.
- `EngineMessage` and `ChatRole`: Represent role-based messages exchanged with the template renderer.
- `TurnParams`: Sampling parameters and constraints applied per turn.
- `ReasoningLevel`: Maps reasoning depth to token budgets, wall-clock caps, and sampling parameters.
- `AppGraph`: Wires components together and manages model loading/unloading and memory pressure handling.

**Section sources**
- [ChatViewModel.kt:29-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L250)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [LlmEngine.kt:1-61](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L1-L61)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)

## Architecture Overview
The chat flow is layered:
- UI calls `ChatViewModel.send(...)`.
- `ChatViewModel` persists the user message, builds a system prompt plus history, optionally augments with search results, and streams a turn via `LlmEngine.streamTurn(...)`.
- Streaming events are partitioned into thinking and answer segments; UI state is updated incrementally.
- On completion or error, the assistant message is persisted and UI settles.

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant VM as "ChatViewModel"
participant Repo as "ChatRepository"
participant Rag as "RagAugmentor"
participant Eng as "LlmEngine"
participant Part as "StreamPartitioner"
UI->>VM : send(text, overrideSearchEnabled?)
VM->>Repo : save(user message)
VM->>VM : build system + history
alt search enabled
VM->>Rag : augment(userText)
Rag-->>VM : Augmentation(contextBlock, notice, sources)
end
VM->>Eng : streamTurn(history, TurnParams)
loop GenEvent stream
Eng-->>VM : Chunk(text)
VM->>Part : push(text)
Part-->>VM : currentThinking(), currentAnswer()
VM->>UI : update streaming state
end
Eng-->>VM : Done | Error
VM->>Part : finish()
VM->>Repo : save(assistant message)
VM->>UI : settle state (isGenerating=false)
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)
- [LlmEngine.kt:33-46](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L46)

## Detailed Component Analysis

### ChatViewModel: End-to-End Turn Orchestration
Responsibilities:
- Manage active conversation reference and UI state.
- Create new conversations and open existing ones.
- Persist user messages immediately and assistant responses after generation.
- Build system prompt and history, integrating optional search augmentation.
- Stream generation with a wall-clock cap and partition thinking vs answer.
- Update UI incrementally and settle state on completion or error.
- Provide stop/delete/list operations.

Key behaviors:
- Lazy model loading before first turn if not already loaded.
- Battery-aware downgrade from DEEP to EXTENDED when low battery and unplugged.
- Search augmentation updates a notice shown to the user.
- Thinking section auto-collapses once answer text begins.
- Errors propagate into UI state and assistant message metadata.

```mermaid
flowchart TD
Start([send(text)]) --> EnsureConv["Ensure conversation exists"]
EnsureConv --> SaveUser["Persist user message"]
SaveUser --> SetGen["Set isGenerating=true<br/>clear streaming fields"]
SetGen --> LoadModel{"engine.isLoaded?"}
LoadModel --> |No| TryLoad["ensureModelLoaded()"]
TryLoad --> ModelOk{"Loaded?"}
ModelOk --> |No| ShowError["Show load error<br/>stop generation"]
ModelOk --> |Yes| MaybeRag["If searchOn: rag.augment()"]
LoadModel --> |Yes| MaybeRag
MaybeRag --> BuildPrompt["Build system + history"]
BuildPrompt --> Stream["streamTurn(history, TurnParams)"]
Stream --> Events{"GenEvent"}
Events --> |Chunk| Partition["partitioner.push(text)<br/>update streaming state"]
Events --> |Error| ShowError
Events --> |Done| Finish["partitioner.finish()"]
Finish --> SaveAssistant["Persist assistant message"]
SaveAssistant --> Settle["Settle UI state"]
Settle --> End([done])
ShowError --> End
```

**Diagram sources**
- [ChatViewModel.kt:77-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L77-L234)

**Section sources**
- [ChatViewModel.kt:29-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L250)

### ChatRepository: Data Access Patterns and History Management
Responsibilities:
- List conversations sorted by creation time.
- Save a conversation as a JSON file under `<root>/conversations/<id>.json`.
- Delete a conversation by id.
- Create a new conversation with a generated id, default title, and model id.

Design notes:
- Uses okio FileSystem and kotlinx.serialization.
- Decoding errors are swallowed to keep listing resilient.
- Directory creation is attempted on save.

```mermaid
classDiagram
class ChatRepository {
-FileSystem fs
-String rootDir
-Json json
+list() Conversation[]
+save(conversation) void
+delete(id) void
+newConversation(modelId) Conversation
}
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
+String error
}
ChatRepository --> Conversation : "persists"
Conversation --> StoredMessage : "contains"
```

**Diagram sources**
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:7-49](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L7-L49)

**Section sources**
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:7-49](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L7-L49)

### EngineMessage and Role-Based Messages
- `EngineMessage` pairs a `ChatRole` with string content.
- Roles include SYSTEM, USER, and ASSISTANT.
- During turn execution, `ChatViewModel` maps stored messages to engine roles and constructs a system prompt that may include search context and chain-of-thought instructions.

```mermaid
classDiagram
class ChatRole {
<<enumeration>>
SYSTEM
USER
ASSISTANT
}
class EngineMessage {
+ChatRole role
+String content
}
ChatRole <.. EngineMessage : "role"
```

**Diagram sources**
- [LlmEngine.kt:3-10](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L3-L10)
- [ChatViewModel.kt:148-178](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L148-L178)

**Section sources**
- [LlmEngine.kt:3-10](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L3-L10)
- [ChatViewModel.kt:148-178](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L148-L178)

### TurnParams Configuration
`TurnParams` encapsulates sampling parameters and constraints for a single turn:
- Temperature, topP, topK, minP control probability shaping.
- PresencePenalty and RepeatPenalty with repeatLastN control repetition behavior.
- maxTokens sets the generation budget.
- stopTags define delimiters that end generation and are trimmed from accumulated text.

Mapping from `ReasoningLevel`:
- QUICK uses lower temperature and answer-only budget.
- STANDARD/EXTENDED/DEEP enable thinking traces and combine thinking + answer budgets.
- Stop tags include chain-of-thought close markers and turn terminators.

```mermaid
classDiagram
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
class ReasoningLevel {
+Boolean thinkingEnabled
+Int thinkingBudgetTokens
+Int answerBudgetTokens
+Int wallClockSeconds
+Int mtpDraftNMax
+toTurnParams() TurnParams
+stopTags() String[]
}
ReasoningLevel --> TurnParams : "creates"
```

**Diagram sources**
- [LlmEngine.kt:48-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L48-L60)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)

**Section sources**
- [LlmEngine.kt:48-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L48-L60)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)

### Conversation Lifecycle
Lifecycle stages:
1. Setup: AppGraph initializes components and wires `ChatViewModel` with engine, repository, settings, RAG, and scope.
2. New conversation: `newConversation(...)` creates an empty conversation and updates UI state.
3. Open conversation: `openConversation(id)` loads a saved conversation into memory and updates UI state.
4. Send message: `send(...)` persists user message, sets generating state, and launches turn execution.
5. Turn execution: `runTurn(...)` ensures model loaded, augments with search, builds prompt, streams generation, partitions output, and persists assistant message.
6. State updates: UI observes `state` and reflects streaming thinking/answer, collapse behavior, notices, and errors.
7. Cleanup: `stopGeneration()` cancels engine and turn job; `deleteConversation(...)` removes file and resets UI.

```mermaid
stateDiagram-v2
[*] --> Idle
Idle --> Creating : "newConversation()"
Idle --> Opening : "openConversation(id)"
Creating --> Ready : "conversation set"
Opening --> Ready : "conversation set"
Ready --> Generating : "send(text)"
Generating --> Streaming : "engine.streamTurn()"
Streaming --> Settled : "finish() + persist"
Generating --> Error : "timeout/failure"
Error --> Ready : "show error"
Settled --> Ready : "reset flags"
Ready --> Stopped : "stopGeneration()"
Stopped --> Ready : "cancel jobs"
```

**Diagram sources**
- [ChatViewModel.kt:57-249](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L57-L249)
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)

**Section sources**
- [ChatViewModel.kt:57-249](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L57-L249)
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)

### Examples of Usage Patterns
- Creating a conversation: Call `newConversation(model)` to create an empty conversation and update UI state.
- Adding a message: Call `send(text)` to append a user message, persist it, and start generation.
- Executing a turn: Internally handled by `runTurn(...)`, which builds history, streams tokens, partitions output, and persists the assistant message.
- Managing state transitions: Observe `state` to react to `isGenerating`, `streamingThinking`, `streamingAnswer`, `searchNotice`, and `error`. Use `setThinkingCollapsed(...)` and `consumeToast()` to manage UI interactions.

**Section sources**
- [ChatViewModel.kt:57-249](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L57-L249)

## Dependency Analysis
Component dependencies:
- `ChatViewModel` depends on `LlmEngine`, `ChatRepository`, `SettingsStore`, `RagAugmentor`, and a coroutine scope.
- `ChatRepository` depends on `FileSystem` and serialization.
- `ReasoningLevel` produces `TurnParams` consumed by `LlmEngine.streamTurn(...)`.
- `AppGraph` wires everything and handles model lifecycle and memory pressure.

```mermaid
graph LR
AppGraph["AppGraph"] --> ChatViewModel["ChatViewModel"]
ChatViewModel --> LlmEngine["LlmEngine"]
ChatViewModel --> ChatRepository["ChatRepository"]
ChatViewModel --> ReasoningLevel["ReasoningLevel"]
ChatViewModel --> SettingsStore["SettingsStore"]
ChatViewModel --> RagAugmentor["RagAugmentor"]
LlmEngine --> TurnParams["TurnParams"]
ChatRepository --> FileSystem["FileSystem"]
```

**Diagram sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [ChatViewModel.kt:29-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L250)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [LlmEngine.kt:33-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L60)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)

**Section sources**
- [AppGraph.kt:56-90](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L56-L90)
- [ChatViewModel.kt:29-250](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L250)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [LlmEngine.kt:33-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L60)
- [ReasoningLevel.kt:35-82](file://shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt#L35-L82)

## Performance Considerations
- Context window: `ModelConfig.contextTokens` is selected based on device RAM (8192 for >= 8 GB, otherwise 4096). This controls the maximum prompt/response window.
- KV cache quantization: `quantizedKvCache` reduces KV memory usage on supported platforms.
- GPU offload: `gpuLayers` is platform-specific; iOS Metal offloads all layers, Android stock build stays CPU.
- Wall-clock caps: Each `ReasoningLevel` defines a timeout; generation is wrapped with a timeout to prevent runaway turns.
- Memory pressure: On memory pressure, the engine is unloaded; models reload lazily on next turn.
- Prompt size: Assistant thinking traces are excluded from history sent to the engine to keep prompt tokens low; only content is replayed.

Recommendations:
- Prefer shorter histories or truncate older messages for very long conversations to stay within context limits.
- Use appropriate `ReasoningLevel` to balance quality and latency.
- Monitor device RAM and adjust context tokens accordingly.
- Avoid unnecessary search augmentation on constrained devices.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and resolutions:
- Model not loaded: If `engine.isLoaded` is false and loading fails, an error is shown and generation stops. Ensure the model file exists and is downloadable.
- Generation timeout: A timeout exception sets an error message indicating the configured seconds; consider lowering `ReasoningLevel.wallClockSeconds` or reducing context size.
- Empty assistant response: If generation stopped mid-thinking, the assistant content may be blank; check `thinking` field and error metadata.
- Search failures: Augmentation errors are caught and ignored; a notice may still be shown. Verify network connectivity and provider availability.
- Persistence errors: Repository methods wrap filesystem operations in `runCatching`; ensure storage permissions and disk space are available.

Operational tips:
- Use `stopGeneration()` to cancel ongoing work.
- Observe `state.error` and `state.searchNotice` for immediate feedback.
- Refresh settings via `refreshSettings()` to pick up changes without recreating the view model.

**Section sources**
- [ChatViewModel.kt:125-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L125-L234)
- [ChatRepository.kt:19-47](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L47)

## Conclusion
Conversation management centers on `ChatViewModel`, which coordinates search augmentation, prompt construction, streaming generation, partitioning, UI updates, and persistence. `ChatRepository` provides simple JSON-backed persistence for conversation history. `EngineMessage` and `TurnParams` define the contract with the LLM engine, while `ReasoningLevel` configures sampling and budgets. For long conversations, manage context window size, leverage KV cache quantization, and rely on lazy model loading and memory-pressure eviction to maintain performance.

[No sources needed since this section summarizes without analyzing specific files]