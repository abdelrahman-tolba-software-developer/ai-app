package com.bonsai.chat

// Stock llama.cpp Android build: CPU inference (Vulkan via the fork is a
// later, feature-flagged upgrade — plan §Native inference bridge).
internal actual fun platformGpuLayers(): Int = 0

// f16 KV on the CPU path; q8_0 KV is a Metal-side win.
internal actual fun platformQuantizedKv(): Boolean = false
