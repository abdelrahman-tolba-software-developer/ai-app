# Chat Engine and Inference

<cite>
**Referenced Files in This Document**
- [LlamaLlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt)
- [LlmEngine.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt)
- [LlamaNative.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt)
- [LlamaNative.android.kt](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt)
- [LlamaNative.ios.kt](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt)
- [llama_jni.cpp](file://native/jni/llama_jni.cpp)
- [bonsai_bridge.h](file://native/bridge/bonsai_bridge.h)
- [ChatViewModel.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt)
- [ChatRepository.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt)
- [ChatModels.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt)
- [ChatScreen.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt)
- [MessageBubble.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt)
- [ToolStepChips.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ToolStepChips.kt)
- [AppGraph.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt)
- [AppSettings.kt](file://shared/src/commonMain/kotlin/com/bonsai/chat/settings/AppSettings.kt)
</cite>

## Update Summary
**Changes Made**
- Enhanced ChatViewModel with AgentGate integration for agent surface control, including pre-turn hooks and prompt block management
- Added agentNotice field to ChatUiState for displaying agent work status messages that are UI-only and never persisted
- Integrated prompt block management through AgentGate.promptBlocks() for tool catalogue, memory block, and plan state blocks
- Updated system prompt construction to include agent blocks when assistant is enabled
- Modified send() method to set agentNotice based on assistant enablement state (null when enabled, OFF_NOTICE when disabled)
- Enhanced runTurn() with agentGate.preTurn(userText) call for agent pre-turn processing
- Updated AppGraph initialization to wire up AgentGate with settings store and register agent hooks

## Table of Contents
1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Core Components](#core-components)
4. [Architecture Overview](#architecture-overview)
5. [Detailed Component Analysis](#detailed-component-analysis)
6. [Agent Gate Integration](#agent-gate-integration)
7. [Enhanced UI Components](#enhanced-ui-components)
8. [Dependency Analysis](#dependency-analysis)
9. [Performance Considerations](#performance-considerations)
10. [Troubleshooting Guide](#troubleshooting-guide)
11. [Conclusion](#conclusion)

## Introduction
This document explains the Chat Engine and Inference system that powers on-device chat with a native LLM backend. It focuses on:
- The thread-safe Kotlin engine wrapping the native bridge with enhanced streaming capabilities
- Streaming token generation using Kotlin Flow with proper backpressure handling and delta preservation
- Conversation management, context windowing, persistence, and tool step tracking
- Error handling and recovery for model loading, inference failures, and cancellation
- Practical usage patterns for starting sessions, streaming responses, and managing state
- Performance considerations for mobile environments including memory optimization and resource cleanup
- Integration points across the JNI boundary to the native C ABI
- Tool step visualization showing agent work like model loading and web search operations
- Agent gate integration controlling the agent surface with prompt block management and agent notice display

## Project Structure
The chat engine sits above a thin platform bridge that forwards calls to a stable C ABI implemented by native code. On Android, the bridge is backed by JNI; on iOS, it uses cinterop bindings. The system now includes comprehensive tool step tracking, enhanced UI components, and agent gate integration for controlling the agent surface.

```mermaid
graph TB
subgraph "Kotlin (shared)"
VM["ChatViewModel"]
ENG["LlamaLlmEngine"]
IFACE["LlmEngine interface"]
BRIDGE["LlamaNative (expect)"]
REPO["ChatRepository"]
MODELS["Conversation / StoredMessage / ToolStep"]
UI["ChatScreen / MessageBubble / ToolStepChips"]
AG["AgentGate"]
APP["AppGraph"]
end
subgraph "Android"
ANDR["LlamaNative.android"]
JNI["llama_jni.cpp"]
end
subgraph "iOS"
IOS["LlamaNative.ios"]
end
subgraph "Native C ABI"
ABI["bonsai_bridge.h"]
end
VM --> ENG
ENG --> IFACE
ENG --> BRIDGE
BRIDGE --> ANDR
BRIDGE --> IOS
ANDR --> JNI
JNI --> ABI
IOS --> ABI
VM --> REPO
VM --> MODELS
VM --> UI
VM --> AG
APP --> AG
UI --> MODELS
```

**Diagram sources**
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlmEngine.kt:33-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L60)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:32-110](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L32-L110)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:13-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L13-L34)
- [ChatScreen.kt:100-350](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L100-L350)
- [MessageBubble.kt:53-220](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L53-L220)
- [ToolStepChips.kt:52-144](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ToolStepChips.kt#L52-L144)
- [AppGraph.kt:80-87](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L87)

**Section sources**
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlmEngine.kt:33-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L60)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:32-110](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L32-L110)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:13-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L13-L34)
- [ChatScreen.kt:100-350](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L100-L350)
- [MessageBubble.kt:53-220](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L53-L220)
- [ToolStepChips.kt:52-144](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ToolStepChips.kt#L52-L144)
- [AppGraph.kt:80-87](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L87)

## Core Components
- LlmEngine interface defines the contract for loading models, streaming turns, cancellation, and unloading.
- LlamaLlmEngine implements the contract with enhanced streaming using Channel.UNLIMITED buffer for proper delta preservation.
- LlamaNative is the expect abstraction over platform-specific bridges (JNI on Android, cinterop on iOS).
- ChatViewModel orchestrates conversation lifecycle, search augmentation, reasoning level selection, streaming partitioning, persistence, tool step tracking, and agent gate integration.
- ChatRepository persists conversations as JSON files.
- ChatModels define serialized message, conversation, and tool step structures with agent notice support.
- ToolStepChips provides visual representation of agent work progress.
- MessageBubble renders messages with enhanced visual hierarchy and status indicators.
- ChatScreen manages the main chat interface with modernized composer dock and agent notice display.
- AgentGate serves as the single decision point for the agent surface, controlling prompt blocks and pre-turn hooks.

Key responsibilities:
- Thread-safety: exactly one inference dispatcher ensures no concurrent decode on the native context.
- Streaming: callbackFlow emits GenEvent.Chunk, GenEvent.Done, or GenEvent.Error with proper delta preservation using Channel.UNLIMITED buffer.
- Context window: ModelConfig controls n_ctx and KV cache quantization.
- Persistence: ChatRepository writes per-conversation JSON under a root directory.
- Tool tracking: Comprehensive step tracking for model loading, web search, and agent work with status visualization.
- Agent control: AgentGate integration for controlling the agent surface with prompt block management and agent notice display.

**Section sources**
- [LlmEngine.kt:33-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L60)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:13-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L13-L34)
- [ToolStepChips.kt:52-144](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ToolStepChips.kt#L52-L144)
- [MessageBubble.kt:53-220](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L53-L220)
- [ChatScreen.kt:100-350](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L100-L350)
- [AppGraph.kt:80-87](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L87)

## Architecture Overview
The engine wraps a native bridge that exposes a narrow C ABI. On Android, JNI marshals parameters and invokes callbacks; on iOS, cinterop binds directly to the same ABI. The ViewModel composes repository, settings, optional search augmentation, and agent gate around the engine with comprehensive tool step tracking and agent notice display.

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant VM as "ChatViewModel"
participant AG as "AgentGate"
participant ENG as "LlamaLlmEngine"
participant BR as "LlamaNative (expect)"
participant PLAT as "Platform Bridge"
participant NATIVE as "bonsai_* C ABI"
UI->>VM : send(text)
VM->>VM : putStep(LOAD, RUNNING)
VM->>AG : preTurn(userText)
AG-->>VM : agent pre-turn hooks
VM->>AG : promptBlocks()
AG-->>VM : agent blocks (tool/memory/plan)
VM->>VM : build history + system prompt + agent blocks
VM->>ENG : streamTurn(history, params)
ENG->>BR : applyTemplate(...)
BR-->>ENG : prompt string
ENG->>BR : generate(prompt, params, onBatch)
BR->>PLAT : forward to JNI/cinterop
PLAT->>NATIVE : bonsai_generate(...)
NATIVE-->>PLAT : batch_cb(utf8)
PLAT-->>BR : onBatch(bytes)
BR-->>ENG : onBatch(String)
ENG-->>VM : GenEvent.Chunk/Done/Error
VM->>VM : partition + update StateFlow
VM->>VM : persist conversation with steps
VM->>VM : putStep(SEARCH, DONE/FAILED)
```

**Diagram sources**
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
- [LlamaNative.ios.kt:56-99](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L56-L99)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [bonsai_bridge.h:45-56](file://native/bridge/bonsai_bridge.h#L45-L56)

## Detailed Component Analysis

### LlamaLlmEngine: Thread-Safe Native Wrapper with Enhanced Streaming
- Serializes all inference work through a single-permit dispatcher so llama contexts are never decoded concurrently.
- Uses a Mutex to guard load/unload transitions and a volatile handle to represent the native session.
- Exposes streamTurn as a Flow that:
  - Builds roles and contents from history
  - Renders the template via the native bridge with assistant prefix
  - Calls generate on the inference dispatcher
  - Emits GenEvent.Chunk for each batch, GenEvent.Done when finished, or GenEvent.Error on failure
  - Cancels native generation if the Flow is cancelled
  - Uses Channel.UNLIMITED buffer to preserve delta chunks without dropping content

**Updated** Enhanced streaming architecture now uses Channel.UNLIMITED buffer instead of conflate to preserve token deltas and prevent content loss, particularly important for thinking close markers.

```mermaid
classDiagram
class LlmEngine {
+isLoaded : Boolean
+loadModel(modelPath, config)
+streamTurn(history, params) : Flow
+cancel()
+unload()
}
class LlamaLlmEngine {
-inferenceDispatcher
-loadMutex
-handle
+isLoaded
+loadModel(...)
+streamTurn(...)
+cancel()
+unload()
}
class LlamaNative {
<<expect>>
+load(...)
+applyTemplate(...)
+generate(...)
+cancel(...)
+unload(...)
+lastError()
}
LlamaLlmEngine ..|> LlmEngine
LlamaLlmEngine --> LlamaNative : "uses"
```

**Diagram sources**
- [LlmEngine.kt:33-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L60)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)

**Section sources**
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)

### Native Bridge and JNI Marshalling
- Android path:
  - LlamaNative.android loads libbonsai and declares external functions matching JNI signatures.
  - llama_jni.cpp registers natives eagerly and translates Kotlin arrays/strings into C strings, builds bonsai_gen_params, and invokes bonsai_generate.
  - A batch callback attaches/detaches threads as needed, creates byte arrays, and invokes the Kotlin GenerateCallback.onBatch.
- iOS path:
  - LlamaNative.ios uses cinterop to call bonsai_* functions directly, allocating C arrays and freeing strings where required.
  - A heap box carries the Kotlin lambda across the C boundary.

```mermaid
flowchart TD
Start(["Kotlin call generate"]) --> BuildParams["Build NativeGenParams"]
BuildParams --> CallJNI["Call JNI nativeGenerate"]
CallJNI --> ToC["Map to bonsai_gen_params"]
ToC --> Invoke["bonsai_generate(handle, prompt, params, cb)"]
Invoke --> Batch["batch_cb(user, utf8, len)"]
Batch --> Attach{"Thread attached?"}
Attach --> |No| AttachNow["AttachCurrentThread"]
Attach --> |Yes| UseEnv["Use existing JNIEnv"]
AttachNow --> UseEnv
UseEnv --> NewArr["NewByteArray(len)"]
NewArr --> Copy["SetByteArrayRegion"]
Copy --> Callback["Call GenerateCallback.onBatch(bytes)"]
Callback --> Done(["Return to Kotlin"])
```

**Diagram sources**
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-53)
- [llama_jni.cpp:100-149](file://native/jni/llama_jni.cpp#L100-L149)
- [llama_jni.cpp:22-50](file://native/jni/llama_jni.cpp#L22-L50)
- [bonsai_bridge.h:45-56](file://native/bridge/bonsai_bridge.h#L45-L56)

**Section sources**
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [LlamaNative.ios.kt:32-110](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L32-L110)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)

### Streaming Token Generation with Backpressure
- LlamaLlmEngine.streamTurn returns a Flow that:
  - Validates the model handle before starting
  - Applies the chat template and constructs sampling parameters
  - Invokes the native generate on the inference dispatcher
  - Emits GenEvent.Chunk for each UTF-8 batch
  - Emits GenEvent.Done on success or GenEvent.Error on failure
  - Cancels native generation when the Flow is cancelled
- **Updated** Now uses Channel.UNLIMITED buffer instead of conflate to preserve delta chunks and prevent content loss, particularly for thinking close markers.

```mermaid
sequenceDiagram
participant Caller as "Caller"
participant Flow as "callbackFlow"
participant Eng as "LlamaLlmEngine"
participant Native as "LlamaNative.generate"
participant UI as "Collector"
Caller->>Flow : collect {}
Flow->>Eng : validate handle
Eng->>Native : applyTemplate + generate
Native-->>Eng : onBatch(chunk)
Eng-->>Flow : trySend(Chunk)
Flow-->>UI : Chunk (unlimited buffer)
Native-->>Eng : return status
Eng-->>Flow : Done or Error
Flow-->>UI : Done/Error
Caller->>Flow : cancel()
Flow->>Eng : cancel()
```

**Diagram sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

**Section sources**
- [LlamaLlmEngine.kt:61-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L61-L111)

### Conversation Management and State Persistence
- ChatViewModel manages:
  - Lazy model loading before a turn with tool step tracking
  - Optional web search augmentation with step visualization
  - Building the system prompt and history for the engine with agent blocks
  - Streaming partitioning into thinking and answer sections
  - Persisting messages after each turn with embedded steps
- ChatRepository provides list/save/delete operations over JSON files.
- ChatModels define serialized message, conversation, and tool step structures with agent notice support.

```mermaid
flowchart TD
Send(["User sends text"]) --> EnsureModel["Ensure model loaded"]
EnsureModel --> PutLoadStep["putStep(LOAD, RUNNING)"]
PutLoadStep --> PreTurn["agentGate.preTurn(userText)"]
PreTurn --> Augment["Optional search augmentation"]
Augment --> PutSearchStep["putStep(SEARCH, RUNNING)"]
PutSearchStep --> GetBlocks["agentGate.promptBlocks()"]
GetBlocks --> BuildHistory["Build system + history + agent blocks"]
BuildHistory --> Stream["engine.streamTurn(...)"]
Stream --> Partition["StreamPartitioner.push(delta)"]
Partition --> UpdateState["Update StateFlow"]
UpdateState --> Persist["Save conversation with steps"]
Persist --> Settle["Settle UI state"]
```

**Diagram sources**
- [ChatViewModel.kt:119-234](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L119-L234)
- [ChatRepository.kt:19-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L55)
- [ChatModels.kt:13-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L13-L34)

**Section sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:13-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L13-L34)

### Error Handling and Recovery
- Model loading errors:
  - LlamaLlmEngine throws an exception when the native handle is zero; ChatViewModel catches and surfaces an error state.
- Inference errors:
  - Native generate returns negative on error; the engine emits GenEvent.Error with the last error message.
- Cancellation:
  - Cancelling the Flow triggers native cancel and cancels the internal job.
  - stopGeneration cancels both the engine and the turn job.
- Timeouts:
  - ChatViewModel wraps collection with a timeout based on reasoning level; timeouts surface as errors.

Practical recovery strategies:
- Retry model loading lazily before a turn with step tracking.
- Surface user-facing errors without crashing the app.
- Stop generation promptly on user action.

**Section sources**
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:96-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L111)
- [ChatViewModel.kt:125-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L125-L137)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)
- [ChatViewModel.kt:236-239](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L236-L239)

### Practical Usage Examples
- Initiate a chat session:
  - Create or open a conversation via ChatViewModel.newConversation/openConversation.
  - Ensure the model is loaded (lazy loading happens automatically on send).
  - Call send(text) to start a turn with step tracking and agent gate integration.
- Handle streaming responses:
  - Observe ChatViewModel.state; streamingThinking and streamingAnswer update per chunk.
  - Stop generation with stopGeneration at any time.
- Manage conversation state:
  - Messages are persisted after each turn with embedded steps.
  - List, delete, and reopen conversations via repository-backed methods.
- Agent gate integration:
  - Agent notice is displayed when assistant is off, providing honest feedback about agent work.
  - Prompt blocks are managed through AgentGate for tool catalogue, memory, and plan state.

## Agent Gate Integration

### AgentGate Interface and Functionality
The AgentGate serves as the single decision point for the entire agent surface, controlling whether agent features are enabled and managing agent-related functionality:

- **isEnabled**: Returns current agent enablement state from settings
- **preTurn(userText)**: Executes agent pre-turn hooks (memory save, forget, schedule) only when agent is enabled
- **promptBlocks()**: Returns agent prompt blocks (tool catalogue, memory block, plan state) only when agent is enabled
- **registerPreTurnHook(hook)**: Registers hooks that execute during pre-turn processing

Key behaviors:
- When agent is off, preTurn executes no parsers and creates no plans
- When agent is off, promptBlocks returns empty list, providing plain system prompt and history
- All agent entry points are registered on the gate, ensuring consistent behavior
- Settings are read live, so toggling agent enablement affects the next turn immediately

```mermaid
flowchart TD
PreTurn["agentGate.preTurn(userText)"] --> CheckEnabled{"agentGate.isEnabled?"}
CheckEnabled --> |true| ExecuteHooks["Execute registered hooks"]
CheckEnabled --> |false| SkipHooks["Skip all hooks"]
ExecuteHooks --> MemorySave["Memory save hook"]
ExecuteHooks --> MemoryForget["Memory forget hook"]
ExecuteHooks --> Schedule["Schedule hook"]
PromptBlocks["agentGate.promptBlocks()"] --> CheckEnabled2{"agentGate.isEnabled?"}
CheckEnabled2 --> |true| ReturnBlocks["Return agent blocks"]
CheckEnabled2 --> |false| ReturnEmpty["Return empty list"]
```

**Diagram sources**
- [ChatViewModel.kt:192-238](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L192-L238)
- [AppGraph.kt:80-87](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L87)

### Agent Notice System
The agent notice system provides UI-only feedback about agent work without persisting sensitive information:

- **postAgentNotice(text)**: Sets the agent notice in ChatUiState for display
- **agentNotice field**: UI-only field that is never rendered into prompts or persisted to messages
- **OFF_NOTICE constant**: Standard message shown when assistant is off ("the assistant is off — this is plain chat")
- **Display logic**: Shows agent notice below search notice but above composer dock

Implementation details:
- Agent notice is set to null when agent is enabled
- Agent notice is set to OFF_NOTICE when agent is disabled
- Notice is cleared when new turn starts
- Displayed with subtle styling (no warning colors or icons) since off-state is default

**Section sources**
- [ChatViewModel.kt:94-102](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L94-L102)
- [ChatViewModel.kt:141-143](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L141-L143)
- [ChatModels.kt:66-71](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L66-L71)
- [ChatScreen.kt:276-286](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L276-L286)

### Prompt Block Management
Agent prompt blocks provide additional context to the model when agent features are enabled:

- **Tool catalogue**: Available tools and their descriptions
- **Memory block**: Relevant stored memories and context
- **Plan state**: Current execution plan and progress
- **Block assembly**: Blocks are appended to system prompt when agent is enabled

Integration with system prompt:
- Base system prompt: "You are Bonsai, a helpful on-device assistant."
- Search context block added when web search is used
- Agent blocks appended after search context when agent is enabled
- Empty agent blocks when agent is disabled (plain chat mode)

**Section sources**
- [ChatViewModel.kt:225-238](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L225-L238)
- [AppGraph.kt:193-225](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L193-L225)

## Enhanced UI Components

### MessageBubble Enhancements
The MessageBubble component has been significantly improved with better visual hierarchy and status indicators:

- **Agent Work Display**: Shows tool steps first, then reasoning, then answer
- **Visual Status Indicators**: Clear distinction between user and assistant messages
- **Speaking Controls**: Integrated voice playback with speaker icon
- **Source Citation**: Enhanced display of web search sources
- **Error Handling**: Inline error display with warning icons

```mermaid
flowchart TD
Message["StoredMessage"] --> Steps["ToolStepChips"]
Message --> Thinking["ThinkingSection"]
Message --> Content["Message Content"]
Message --> Sources["SourceChips"]
Message --> Controls["Speaking Controls"]
Steps --> Visual["Waveform/Check/Warning Icons"]
Thinking --> Collapsible["Expandable Reasoning"]
Content --> Bubble["Styled Bubble"]
Sources --> Citations["Web Search Results"]
Controls --> Speaker["Speaker Icon Toggle"]
```

**Diagram sources**
- [MessageBubble.kt:53-220](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L53-L220)

### ChatScreen Modernization
The ChatScreen has been modernized with improved layout and user experience:

- **Modernized Composer Dock**: Horizontal divider with scrollable chip row
- **Enhanced Input Field**: Pill-shaped input with border styling
- **Improved Empty State**: Better empty state with voice integration
- **Responsive Layout**: Better spacing and alignment for different screen sizes
- **Settings Integration**: Direct settings updates without toast notifications
- **Agent Notice Display**: Subtle display of agent work status below search notice

**Section sources**
- [MessageBubble.kt:53-220](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L53-L220)
- [ChatScreen.kt:100-350](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L100-L350)

## Dependency Analysis
The engine depends on the platform bridge, which depends on the native C ABI. The ViewModel composes repository, settings, optional augmentation, and agent gate around the engine with comprehensive tool step tracking and agent notice display.

```mermaid
graph LR
VM["ChatViewModel"] --> ENG["LlamaLlmEngine"]
VM --> AG["AgentGate"]
ENG --> IFACE["LlmEngine"]
ENG --> BR["LlamaNative"]
BR --> ANDR["LlamaNative.android"]
BR --> IOS["LlamaNative.ios"]
ANDR --> JNI["llama_jni.cpp"]
IOS --> ABI["bonsai_bridge.h"]
JNI --> ABI
VM --> REPO["ChatRepository"]
VM --> MODELS["ChatModels"]
VM --> UI["ChatScreen"]
UI --> BUBBLE["MessageBubble"]
BUBBLE --> STEPS["ToolStepChips"]
STEPS --> MODELS
APP["AppGraph"] --> AG
APP --> VM
```

**Diagram sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:32-110](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L32-L110)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:13-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L13-L34)
- [ChatScreen.kt:100-350](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L100-L350)
- [MessageBubble.kt:53-220](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L53-L220)
- [ToolStepChips.kt:52-144](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ToolStepChips.kt#L52-L144)
- [AppGraph.kt:80-87](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L87)

**Section sources**
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [LlamaNative.android.kt:6-81](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L6-L81)
- [LlamaNative.ios.kt:32-110](file://shared/src/iosMain/kotlin/com/bonsai/chat/bridge/LlamaNative.ios.kt#L32-L110)
- [llama_jni.cpp:1-191](file://native/jni/llama_jni.cpp#L1-L191)
- [bonsai_bridge.h:14-56](file://native/bridge/bonsai_bridge.h#L14-L56)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:13-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L13-L34)
- [ChatScreen.kt:100-350](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ChatScreen.kt#L100-L350)
- [MessageBubble.kt:53-220](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/MessageBubble.kt#L53-L220)
- [ToolStepChips.kt:52-144](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ToolStepChips.kt#L52-L144)
- [AppGraph.kt:80-87](file://shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt#L80-L87)

## Performance Considerations
- Single inference dispatcher:
  - limitedParallelism(1) guarantees serialized decode, preventing race conditions on the native context.
- Memory optimization:
  - ModelConfig supports quantized KV cache and flash attention toggles to balance memory and speed.
  - iOS offloads more to GPU; Android defaults to CPU-only for now.
- Battery awareness:
  - Deep reasoning downgrades to Extended when battery is low and not charging, surfacing a toast notice.
- Resource cleanup:
  - unload cancels and releases the native handle; load replaces an existing handle safely under a mutex.
- UI efficiency:
  - **Updated** Channel.UNLIMITED buffer preserves delta chunks without conflation overhead while maintaining smooth UI updates.
  - Native batches are already coalesced (~8 tokens / ~25 ms).
- Timeouts:
  - Wall-clock caps prevent long-running generations from blocking UI.
- **New** Tool step tracking:
  - Efficient step management with minimal overhead through putStep method.
  - Animated visibility for step expansion reduces unnecessary recomposition.
- **New** Agent gate efficiency:
  - Agent checks are lightweight boolean operations that don't impact performance when disabled.
  - Prompt blocks are only constructed when agent is enabled, avoiding unnecessary overhead.
  - Agent notices are UI-only state that doesn't affect persistence or prompt construction.

## Troubleshooting Guide
Common issues and remedies:
- Model load failed:
  - Check lastError from the native layer; ensure the library is available on the target ABI.
  - Look for failed step indicators in the tool step chips.
- No model loaded during streaming:
  - Ensure loadModel was called or lazy loading succeeded before sending.
  - Check for loading step status in the UI.
- Generation timed out:
  - Increase wallClockSeconds for deeper reasoning levels or reduce maxTokens.
  - Verify step completion status for troubleshooting.
- Cancellation not taking effect:
  - Verify stopGeneration is invoked; ensure the Flow is cancelled.
  - Check that RUNNING steps are properly converted to FAILED.
- Persistence errors:
  - Validate filesystem permissions and root directory existence.
  - Ensure tool steps are properly serialized with messages.
- **New** Streaming issues:
  - Verify Channel.UNLIMITED buffer is working correctly.
  - Check that delta chunks are not being dropped due to buffer overflow.
- **New** Agent gate issues:
  - Verify agent notice is displaying correctly when assistant is off.
  - Check that prompt blocks are only included when agent is enabled.
  - Ensure agent hooks are not executing when assistant is disabled.

**Section sources**
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:96-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L111)
- [ChatViewModel.kt:125-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L125-L137)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)
- [ChatRepository.kt:19-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L55)
- [ToolStepChips.kt:52-144](file://shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ToolStepChips.kt#L52-L144)

## Conclusion
The Chat Engine and Inference system provides a robust, thread-safe wrapper around a stable native C ABI with enhanced streaming capabilities, comprehensive tool step tracking, and full agent gate integration. It delivers real-time streaming with proper backpressure handling using Channel.UNLIMITED buffer, manages conversation state and persistence, handles errors gracefully, and provides rich visual feedback through tool step chips and agent notices. Platform bridges abstract JNI and cinterop details, while the ViewModel orchestrates search augmentation, reasoning levels, UI state, agent work visualization, and agent gate control. For mobile performance, the design emphasizes serialized inference, memory-aware configuration, battery-conscious reasoning, timely resource cleanup, efficient tool step management, and lightweight agent gate operations. The enhanced UI components provide better user experience with modernized layouts, clear status indicators, and subtle agent notice display. The agent gate integration ensures that agent features are completely disabled when the assistant is off, providing a clean separation between plain chat mode and full agent capabilities.