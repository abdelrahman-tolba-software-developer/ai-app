package com.bonsai.chat.platform

import kotlinx.cinterop.Arena
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.UByteVar
import platform.CoreCrypto.CC_SHA256_CTX
import platform.CoreCrypto.CC_SHA256_Final
import platform.CoreCrypto.CC_SHA256_Init
import platform.CoreCrypto.CC_SHA256_Update
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURL
import platform.Network.nw_interface_get_type
import platform.Network.nw_interface_type_wired
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_path_enumerate_interfaces
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.UIKit.UIDevice
import platform.UIKit.UIDeviceBatteryState
import platform.UIKit.UIApplicationDidReceiveMemoryWarningNotification
import platform.darwin.dispatch_get_global_queue
import platform.posix.timeval
import platform.posix.usleep

/**
 * iOS actuals. Model storage lives in Application Support/models with the
 * iCloud-backup exclusion flag (plan §Storage decision).
 *
 * Note: Kotlin/Native exposes Network.framework's C surface (nw_path_*), not
 * the NWPathMonitor Objective-C class, so the path probe below is the C API.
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
        NSURL.fileURLWithPath(root)
            .setResourceValue(true, forKey = "NSURLIsExcludedFromBackupKey", error = null)
    }
    return root
}

@OptIn(ExperimentalForeignApi::class)
actual fun storageInfo(): StorageInfo {
    var free = 0L
    var total = 0L
    runCatching {
        // preferred-usage capacity: what the device reports as realistically free
        val url = NSURL.fileURLWithPath(modelRootDir())
        val values = url.resourceValuesForKeys(
            listOf("NSURLVolumeAvailableCapacityForImportantUsageKey"),
            null,
        )
        free = (values?.get("NSURLVolumeAvailableCapacityForImportantUsageKey") as? NSNumber)
            ?.longLongValue ?: 0L
    }
    runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfFileSystemForPath(NSHomeDirectory(), null)
        total = (attrs?.get(platform.Foundation.NSFileSystemSize) as? NSNumber)?.longLongValue ?: 0L
        if (free == 0L) {
            free = (attrs?.get(platform.Foundation.NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: 0L
        }
    }
    return StorageInfo(freeBytes = free, totalBytes = total)
}

actual fun deviceRamGb(): Int {
    // iOS reports the memory an app may actually use, not the hardware size: a
    // 4 GB iPhone14,4 returns ~3.5 GiB here. Truncating that to 3 GB would push
    // the 2B (minRamGb = 4) through the TOO_LARGE_FOR_DEVICE gate, so round up
    // to the hardware RAM class the catalog constants were written against.
    val bytes = runCatching { NSProcessInfo.processInfo.physicalMemory.toLong() }.getOrNull()
    if (bytes != null && bytes > 0) {
        val gb = 1024L * 1024L * 1024L
        return ((bytes + gb - 1) / gb).toInt()
    }
    return 4
}

/**
 * True on Wi-Fi/Ethernet (unmetered). Blocks briefly (<= 1 s) for the first
 * path update; unknown state is treated as *metered* so the UI surfaces the
 * big-download confirmation rather than silently burning data.
 */
@OptIn(ExperimentalForeignApi::class)
actual fun isNetworkUnmetered(): Boolean = runCatching {
    var answered = false
    var unmetered = false
    val monitor = nw_path_monitor_create()
    nw_path_monitor_set_queue(monitor, dispatch_get_global_queue(0L, 0uL))
    nw_path_monitor_set_update_handler(monitor) { path ->
        if (!answered && path != null) {
            answered = true
            var sawUnmetered = false
            nw_path_enumerate_interfaces(path) { iface ->
                if (iface != null) {
                    val type = nw_interface_get_type(iface)
                    if (type == nw_interface_type_wifi || type == nw_interface_type_wired) {
                        sawUnmetered = true
                    }
                }
                true
            }
            unmetered = nw_path_get_status(path) == nw_path_status_satisfied && sawUnmetered
        }
    }
    nw_path_monitor_start(monitor)
    val deadline = currentTimeMillis() + 1000L
    while (!answered && currentTimeMillis() < deadline) {
        usleep(20_000u)
    }
    nw_path_monitor_cancel(monitor)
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

    actual fun digestHex(): String {
        // CC_SHA256_Final wants UByteVarOf<Byte>, not ByteVar
        val out = arena.allocArray<UByteVar>(32)
        CC_SHA256_Final(out, ctx.ptr)
        val hex = buildString {
            for (i in 0 until 32) {
                append(out[i].toInt().toString(16).padStart(2, '0'))
            }
        }
        arena.clear()
        return hex
    }
}

private val pressureHandlers = mutableListOf<() -> Unit>()

/** Called from the Swift entry point on UIApplicationDidReceiveMemoryWarningNotification. */
fun fireMemoryPressure() = pressureHandlers.toList().forEach { it() }

@OptIn(ExperimentalForeignApi::class)
actual fun onMemoryPressure(handler: () -> Unit) {
    pressureHandlers += handler
    NSNotificationCenter.defaultCenter.addObserverForName(
        UIApplicationDidReceiveMemoryWarningNotification,
        null,
        NSOperationQueue.mainQueue,
    ) { _: NSNotification? ->
        fireMemoryPressure()
    }
}

@OptIn(ExperimentalForeignApi::class)
actual fun currentTimeMillis(): Long = memScoped {
    val tv = alloc<timeval>()
    platform.posix.gettimeofday(tv.ptr, null)
    tv.tv_sec.toLong() * 1000L + tv.tv_usec.toLong() / 1000L
}

@OptIn(ExperimentalForeignApi::class)
actual fun localTimezoneOffsetMinutes(epochMs: Long): Int =
    (platform.Foundation.NSTimeZone.localTimeZone.secondsFromGMTForDate(
        platform.Foundation.NSDate.dateWithTimeIntervalSince1970(epochMs / 1000.0),
    ) / 60).toInt()

@OptIn(ExperimentalForeignApi::class)
actual fun batteryInfo(): BatteryInfo {
    val dev = UIDevice.currentDevice
    if (!dev.batteryMonitoringEnabled) dev.batteryMonitoringEnabled = true
    val level = dev.batteryLevel // -1 on simulators
    val state = dev.batteryState
    return BatteryInfo(
        levelPercent = if (level < 0) 100 else (level * 100).toInt(),
        charging = state == UIDeviceBatteryState.UIDeviceBatteryStateCharging ||
            state == UIDeviceBatteryState.UIDeviceBatteryStateFull,
    )
}
