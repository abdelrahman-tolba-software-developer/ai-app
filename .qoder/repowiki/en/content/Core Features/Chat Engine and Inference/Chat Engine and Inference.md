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
This document explains the Chat Engine and Inference system that powers on-device chat with a native LLM backend. It focuses on:
- The thread-safe Kotlin engine wrapping the native bridge
- Streaming token generation using Kotlin Flow with backpressure handling
- Conversation management, context windowing, and persistence
- Error handling and recovery for model loading, inference failures, and cancellation
- Practical usage patterns for starting sessions, streaming responses, and managing state
- Performance considerations for mobile environments
- Integration points across the JNI boundary to the native C ABI

## Project Structure
The chat engine sits above a thin platform bridge that forwards calls to a stable C ABI implemented by native code. On Android, the bridge is backed by JNI; on iOS, it uses cinterop bindings.

```mermaid
graph TB
subgraph "Kotlin (shared)"
VM["ChatViewModel"]
ENG["LlamaLlmEngine"]
IFACE["LlmEngine interface"]
BRIDGE["LlamaNative (expect)"]
REPO["ChatRepository"]
MODELS["Conversation / StoredMessage"]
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

## Core Components
- LlmEngine interface defines the contract for loading models, streaming turns, cancellation, and unloading.
- LlamaLlmEngine implements the contract, serializing access to the native context and exposing a Flow of GenEvent for streaming tokens.
- LlamaNative is the expect abstraction over platform-specific bridges (JNI on Android, cinterop on iOS).
- ChatViewModel orchestrates conversation lifecycle, search augmentation, reasoning level selection, streaming partitioning, and persistence.
- ChatRepository persists conversations as JSON files.
- ChatModels define serialized message and conversation structures.

Key responsibilities:
- Thread-safety: exactly one inference dispatcher ensures no concurrent decode on the native context.
- Streaming: callbackFlow emits GenEvent.Chunk, GenEvent.Done, or GenEvent.Error; conflate coalesces UI updates.
- Context window: ModelConfig controls n_ctx and KV cache quantization.
- Persistence: ChatRepository writes per-conversation JSON under a root directory.

**Section sources**
- [LlmEngine.kt:33-60](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt#L33-L60)
- [LlamaLlmEngine.kt:26-131](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L26-L131)
- [LlamaNative.kt:35-51](file://shared/src/commonMain/kotlin/com/bonsai/chat/bridge/LlamaNative.kt#L35-L51)
- [ChatViewModel.kt:29-251](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L29-L251)
- [ChatRepository.kt:12-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L12-L55)
- [ChatModels.kt:13-34](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatModels.kt#L13-L34)

## Architecture Overview
The engine wraps a native bridge that exposes a narrow C ABI. On Android, JNI marshals parameters and invokes callbacks; on iOS, cinterop binds directly to the same ABI. The ViewModel composes repository, settings, and optional search augmentation around the engine.

```mermaid
sequenceDiagram
participant UI as "UI Layer"
participant VM as "ChatViewModel"
participant ENG as "LlamaLlmEngine"
participant BR as "LlamaNative (expect)"
participant PLAT as "Platform Bridge"
participant NATIVE as "bonsai_* C ABI"
UI->>VM : send(text)
VM->>VM : build history + system prompt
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
VM->>VM : persist conversation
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

### LlamaLlmEngine: Thread-Safe Native Wrapper
- Serializes all inference work through a single-permit dispatcher so llama contexts are never decoded concurrently.
- Uses a Mutex to guard load/unload transitions and a volatile handle to represent the native session.
- Exposes streamTurn as a Flow that:
  - Builds roles and contents from history
  - Renders the template via the native bridge
  - Calls generate on the inference dispatcher
  - Emits GenEvent.Chunk for each batch, GenEvent.Done when finished, or GenEvent.Error on failure
  - Cancels native generation if the Flow is cancelled
  - Conflates events to reduce UI churn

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
- [LlamaNative.android.kt:38-53](file://shared/src/androidMain/kotlin/com/bonsai/chat/bridge/LlamaNative.android.kt#L38-L53)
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
- Conflation reduces UI frame pressure by emitting only the latest chunk per collector tick.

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
Flow-->>UI : Chunk (conflated)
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
  - Lazy model loading before a turn
  - Optional web search augmentation
  - Building the system prompt and history for the engine
  - Streaming partitioning into thinking and answer sections
  - Persisting messages after each turn
- ChatRepository provides list/save/delete operations over JSON files.
- ChatModels define serialized message and conversation structures.

```mermaid
flowchart TD
Send(["User sends text"]) --> EnsureModel["Ensure model loaded"]
EnsureModel --> Augment["Optional search augmentation"]
Augment --> BuildHistory["Build system + history"]
BuildHistory --> Stream["engine.streamTurn(...)"]
Stream --> Partition["StreamPartitioner.push(delta)"]
Partition --> UpdateState["Update StateFlow"]
UpdateState --> Persist["Save conversation"]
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
- Retry model loading lazily before a turn.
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
  - Call send(text) to start a turn.
- Handle streaming responses:
  - Observe ChatViewModel.state; streamingThinking and streamingAnswer update per chunk.
  - Stop generation with stopGeneration at any time.
- Manage conversation state:
  - Messages are persisted after each turn.
  - List, delete, and reopen conversations via repository-backed methods.

[No sources needed since this section summarizes behavior already analyzed above]

## Dependency Analysis
The engine depends on the platform bridge, which depends on the native C ABI. The ViewModel composes repository, settings, and optional augmentation around the engine.

```mermaid
graph LR
VM["ChatViewModel"] --> ENG["LlamaLlmEngine"]
ENG --> IFACE["LlmEngine"]
ENG --> BR["LlamaNative"]
BR --> ANDR["LlamaNative.android"]
BR --> IOS["LlamaNative.ios"]
ANDR --> JNI["llama_jni.cpp"]
IOS --> ABI["bonsai_bridge.h"]
JNI --> ABI
VM --> REPO["ChatRepository"]
VM --> MODELS["ChatModels"]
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
  - conflate reduces redundant emissions; native batches are already coalesced (~8 tokens / ~25 ms).
- Timeouts:
  - Wall-clock caps prevent long-running generations from blocking UI.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and remedies:
- Model load failed:
  - Check lastError from the native layer; ensure the library is available on the target ABI.
- No model loaded during streaming:
  - Ensure loadModel was called or lazy loading succeeded before sending.
- Generation timed out:
  - Increase wallClockSeconds for deeper reasoning levels or reduce maxTokens.
- Cancellation not taking effect:
  - Verify stopGeneration is invoked; ensure the Flow is cancelled.
- Persistence errors:
  - Validate filesystem permissions and root directory existence.

**Section sources**
- [LlamaLlmEngine.kt:39-59](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L39-L59)
- [LlamaLlmEngine.kt:96-111](file://shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt#L96-L111)
- [ChatViewModel.kt:125-137](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L125-L137)
- [ChatViewModel.kt:180-211](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatViewModel.kt#L180-L211)
- [ChatRepository.kt:19-55](file://shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt#L19-L55)

## Conclusion
The Chat Engine and Inference system provides a robust, thread-safe wrapper around a stable native C ABI. It delivers real-time streaming with backpressure, manages conversation state and persistence, and handles errors gracefully. Platform bridges abstract JNI and cinterop details, while the ViewModel orchestrates search augmentation, reasoning levels, and UI state. For mobile performance, the design emphasizes serialized inference, memory-aware configuration, battery-conscious reasoning, and timely resource cleanup.