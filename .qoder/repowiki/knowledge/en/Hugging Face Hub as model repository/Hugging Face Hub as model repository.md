---
kind: external_dependency
name: Hugging Face Hub as model repository
slug: huggingface-hub
category: external_dependency
scope:
    - '**'
---

### Identity & role
The Bonsai GGUF models are hosted on **Hugging Face Hub** under the `prism-ml` organization (`prism-ml/Ternary-Bonsai-2-4B-gguf`), which also publishes the `USAGE.md` describing required llama.cpp fork, quantization formats, chat template, and speculative decoding options.

### Stable usage model
- Model selection is driven by the catalog of GGUF variants (Q2_0, PQ2_0, PTQ1_0, MTP); the download subsystem resolves the correct file name per platform/backend.
- The hub is consulted for model metadata and file listing during first-launch orchestration.

### Notes
- This is an external content host, not a runtime SDK dependency; verify exact artifact URLs and authentication requirements against the repository.