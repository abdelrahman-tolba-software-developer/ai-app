---
kind: business_term
name: Business Glossary
category: business_term
scope:
    - '**'
---

### Bonsai
- Definition：The product name of the Kotlin Multiplatform chat application (`com.bonsai.chat`), whose on-device reasoning engine is backed by the Ternary-Bonsai family of GGUF language models published by PrismML.
- Aliases：bonsai-chat、bonsai2

### Bonsai Bridge
- Definition：The thin native C/C++ layer (`native/bridge/bonsai_bridge.{h,cpp}`) that exposes a stable C ABI between the Kotlin/KMP side and the underlying llama.cpp engine; it is the boundary rebuilt whenever the llama.cpp submodule is swapped between the stock ggml-org and PrismML forks.
- Aliases：bonsai-bridge、bonsai_bridge.h

### Thinking Mode
- Definition：A native chain-of-thought capability of the Bonsai models, exposed through the `enable_thinking` chat-template keyword; the UI renders the intermediate reasoning steps in a collapsible section before showing the final answer.
- Aliases：thinking、reasoning mode

### Quantization Packing
- Definition：The GGUF quantization format variant of a Bonsai model file. Q2_0 runs on mainline llama.cpp; PQ2_0 and PTQ1_0 require the PrismML fork; MTP denotes multi-token prediction (speculative decoding). `ModelCatalog.quantFor` selects the packing per platform/backend.
- Aliases：quant、quantization、Q2_0、PQ2_0、PTQ1_0、MTP

### Stock Path / Fork Path
- Definition：Two mutually exclusive llama.cpp backends: the **stock path** uses `ggml-org/llama.cpp` and loads Q2_0 models (the default, MVP-supported path); the **fork path** uses `PrismML-Eng/llama.cpp` branch `prism` and is required for PQ2_0/PTQ1_0/MTP. Upgrading is gated by running the stock smoke test, then rebuilding and re-running the same smoke test on both platforms before flipping the catalog.
- Aliases：stock llama.cpp、PrismML fork、fork upgrade

### Model Catalog
- Definition：The shared component (`ModelCatalog`) that maps a requested model name to its concrete GGUF file name and quantization packing, and chooses the appropriate file per platform/backend. Its `quantFor` selector is the switch point between the stock and fork model paths.
- Aliases：model catalog、ModelCatalog

### Model Downloader
- Definition：The shared download subsystem responsible for fetching GGUF model files from Hugging Face, tracking progress, handling resume/retry on interrupted transfers, and storing each model in a dedicated folder keyed by model version.
- Aliases：downloader、ModelDownloader

### RAG Augmentor
- Definition：The shared component that performs web search and augments the prompt context with retrieved results before the model generates an answer; the user can toggle internet search on/off.
- Aliases：rag、RagAugmentor

### Stream Partitioner
- Definition：The shared state machine that splits the continuous token stream from the native engine into chunks suitable for UI rendering, recomputing its partition boundaries on each update.
- Aliases：partitioner、StreamPartitioner

### AppGraph
- Definition：The shared dependency-injection graph that wires together the engine, downloader, RAG augmentor, settings store, and other components; it owns the ViewModel scope and is implemented per platform.
- Aliases：AppGraph
