package com.bonsai.chat

// iOS: Metal offloads every layer (plan §Performance contract).
internal actual fun platformGpuLayers(): Int = 99

// q8_0 KV cache halves the memory footprint of long contexts on Metal.
internal actual fun platformQuantizedKv(): Boolean = true
