package com.bonsai.chat.platform

import kotlinx.cinterop.Arena
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256_CTX
import platform.CoreCrypto.CC_SHA256_Final
import platform.CoreCrypto.CC_SHA256_Init
import platform.CoreCrypto.CC_SHA256_Update
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURL
import platform.Foundation.NSApplicationDidReceiveMemoryWarningNotification
import platform.darwin.NSObject
import platform.Network.NWPathMonitor
import platform.Network.NWInterfaceTypeWired
import platform.Network.NWInterfaceTypeWirelessLAN

/**
 * iOS actuals. Model storage lives in Application Support/models with the
 * iCloud-backup exclusion flag (plan §Storage decision).
 */

@OptIn(ExperimentalForeignApi::class)
actual fun modelRootDir(): String {
    val appSupport = NSHomeDirectory() + "/Library/Application Support"
    val root = "$appSupport/models"
    val fm = NSFileManager.defaultManager
    if (!fm.fileExistsAtPath(root)) {
        fm.createDirectoryAtPath(root, withIntermediateDirectories = true, attributes = null, error = null)
    }
    // multi-GB weights must never enter iCloud backup
    runCatching {
        NSURL.fileURLWithPath(root).setValue(true, forKey = "NSURLIsExcludedFromBackupKey")
    }
    return root
}

@OptIn(ExperimentalForeignApi::class)
actual fun storageInfo(): StorageInfo {
    var free = 0L
    var total = 0L
    runCatching {
        // preferred-usage capacity: what the device reports as realistically free
        val values = NSURL.fileURLWithPath(modelRootDir())
            .getResourceValuesForKeys(listOf("NSURLVolumeAvailableCapacityForImportantUsageKey"), null)
        free = (values["NSURLVolumeAvailableCapacityForImportantUsageKey"] as? platform.darwin.NSNumber)
            ?.longLongValue ?: 0L
    }
    runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfFileSystemForPath(NSHomeDirectory(), null)
        total = (attrs[platform.Foundation.NSFileSystemSizeKey] as? platform.darwin.NSNumber)?.longLongValue ?: 0L
        if (free == 0L) {
            free = (attrs[platform.Foundation.NSFileSystemFreeSizeKey] as? platform.darwin.NSNumber)?.longLongValue ?: 0L
        }
    }
    return StorageInfo(freeBytes = free, totalBytes = total)
}

actual fun deviceRamGb(): Int {
    val bytes = runCatching { NSProcessInfo.processInfo.physicalMemory.toLong() }.getOrNull()
    return if (bytes != null && bytes > 0) (bytes / (1024L * 1024L * 1024L)).toInt() else 4
}

/**
 * True on Wi-Fi/Ethernet (unmetered). Blocks briefly (<= 1 s) for the first
 * NWPathMonitor update; unknown state is treated as *metered* so the UI
 * surfaces the big-download confirmation rather than silently burning data.
 */
@OptIn(ExperimentalForeignApi::class)
actual fun isNetworkUnmetered(): Boolean = runCatching {
    val monitor = NWPathMonitor()
    val queue = platform.darwin.dispatch_get_global_queue(0.convert<Long>(), 0u)
    var answered = false
    var unmetered = false
    monitor.pathUpdateHandler = { path ->
        if (!answered) {
            answered = true
            unmetered = path.status == platform.Network.NWPathStatus.NWPathStatusAvailable &&
                path.availableInterfaces.map { it }.any {
                    it.type == NWInterfaceTypeWired || it.type == NWInterfaceTypeWirelessLAN
                }
        }
    }
    monitor.start(queue = queue)
    val deadline = kotlin.system.getTimeMillis() + 1000
    while (!answered && kotlin.system.getTimeMillis() < deadline) {
        platform.posix.usleep(20_000u)
    }
    monitor.cancel()
    answered && unmetered
}.getOrDefault(false)

@OptIn(ExperimentalForeignApi::class)
actual class Sha256 actual constructor() {
    // streaming context must outlive individual update() calls
    private val arena = Arena()
    private val ctx = arena.alloc<CC_SHA256_CTX>()

    init {
        CC_SHA256_Init(ctx.ptr)
    }

    actual fun update(bytes: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        bytes.usePinned { pinned ->
            CC_SHA256_Update(ctx.ptr, pinned.addressOf(offset), length.convert())
        }
    }

    actual fun digestHex(): String = memScoped {
        val out = allocArray<kotlinx.cinterop.ByteVar>(64)
        CC_SHA256_Final(out, ctx.ptr)
        arena.clear()
        buildString {
            for (i in 0 until 32) {
                val v = out[i].toInt() and 0xFF
                append(v.toString(16).padStart(2, '0'))
            }
        }
    }
}

private val pressureHandlers = mutableListOf<() -> Unit>()

/** Called from the Swift entry point on UIApplication.didReceiveMemoryWarningNotification. */
fun fireMemoryPressure() = pressureHandlers.toList().forEach { it() }

@OptIn(ExperimentalForeignApi::class)
actual fun onMemoryPressure(handler: () -> Unit) {
    pressureHandlers += handler
    NSNotificationCenter.defaultCenter.addObserverForName(
        name = NSApplicationDidReceiveMemoryWarningNotification,
        `object` = null,
        queue = NSOperationQueue.mainQueue,
    ) { _: NSNotification? ->
        fireMemoryPressure()
    }
}

actual fun currentTimeMillis(): Long =
    (platform.Foundation.NSDate().timeIntervalSince1970 * 1000.0).toLong()

@OptIn(ExperimentalForeignApi::class)
actual fun batteryInfo(): BatteryInfo {
    val dev = platform.UIKit.UIDevice.currentDevice
    if (!dev.isBatteryMonitoringEnabled) dev.batteryMonitoringEnabled = true
    val level = dev.batteryLevel // -1 on simulators
    val state = dev.batteryState
    return BatteryInfo(
        levelPercent = if (level < 0) 100 else (level * 100).toInt(),
        charging = state == platform.UIKit.UIDeviceBatteryStateCharging ||
            state == platform.UIKit.UIDeviceBatteryStateFull,
    )
}
