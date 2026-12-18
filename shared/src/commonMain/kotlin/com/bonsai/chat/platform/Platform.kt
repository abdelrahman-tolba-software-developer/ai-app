package com.bonsai.chat.platform

/**
 * Platform primitives the app needs but the shared code cannot express.
 * Deliberately tiny: storage roots, hashing, device facts, network type,
 * memory-pressure callbacks.
 */

data class StorageInfo(
    val freeBytes: Long,
    val totalBytes: Long,
)

/** Root directory for model storage (app-private, see plan rationale). */
expect fun modelRootDir(): String

/** Free bytes available on the volume backing [modelRootDir]. */
expect fun storageInfo(): StorageInfo

/** Approximate total RAM in GB (rounded down). */
expect fun deviceRamGb(): Int

/** True when downloads should warn the user (cellular / restricted network). */
expect fun isNetworkUnmetered(): Boolean

/**
 * Streaming SHA-256. [update] may be called any number of times with
 * arbitrary chunk sizes; [digestHex] finalizes (lowercase hex) and the
 * instance must not be reused afterwards.
 */
expect class Sha256() {
    fun update(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size)
    fun digestHex(): String
}

/**
 * Register a handler invoked under OS memory pressure. The app uses this to
 * unload the model (Android `onTrimMemory`, iOS `didReceiveMemoryWarning`).
 */
expect fun onMemoryPressure(handler: () -> Unit)

/** Milliseconds since epoch (for progress-rate sampling). */
expect fun currentTimeMillis(): Long

/** Local timezone offset from UTC in minutes at [epochMs] (e.g. +120 for UTC+02:00). */
expect fun localTimezoneOffsetMinutes(epochMs: Long = currentTimeMillis()): Int

/** Battery state for the Deep-reasoning guard (plan §Chat engine). */
data class BatteryInfo(
    val levelPercent: Int,
    val charging: Boolean,
)

expect fun batteryInfo(): BatteryInfo
