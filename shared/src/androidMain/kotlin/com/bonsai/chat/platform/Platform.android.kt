package com.bonsai.chat.platform

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.StatFs
import java.security.MessageDigest

/**
 * Android side of the three expect primitives plus device facts.
 * [AndroidBootstrap.init] must be called from MainActivity / Application
 * before [AppGraph.init] (plan §Entry points).
 */
object AndroidBootstrap {
    lateinit var appContext: Context
        private set

    private val pressureHandlers = mutableListOf<() -> Unit>()

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        val app = context.applicationContext as? Application ?: context.applicationContext
        appContext = app
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) = Unit
            override fun onLowMemory() = fire()
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) fire()
            }
            private fun fire() = pressureHandlers.toList().forEach { it() }
        })
    }

    fun addPressureHandler(handler: () -> Unit) {
        pressureHandlers += handler
    }

    /** Entry-point hook: Activities can forward onTrimMemory here. */
    fun raisePressure() = pressureHandlers.toList().forEach { it() }
}

/** Public alias usable from :androidApp without touching the bootstrap internals. */
object AndroidPressureSignal {
    fun raise() = AndroidBootstrap.raisePressure()
}

private const val MODELS_DIR_NAME = "models"

actual fun modelRootDir(): String {
    val ctx = AndroidBootstrap.appContext
    // app-private external dir: no runtime permission, survives updates,
    // does not pollute shared storage (plan §Storage decision)
    val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
    return java.io.File(base, MODELS_DIR_NAME).absolutePath
}

actual fun storageInfo(): StorageInfo {
    val stat = StatFs(modelRootDir())
    return StorageInfo(freeBytes = stat.availableBytes, totalBytes = stat.totalBytes)
}

actual fun deviceRamGb(): Int {
    // ActivityManager.memoryInfo.totalMem is the documented device-total read
    // (no permission, works on every API level we support).
    val am = androidAppContext()
        .getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
    val totalBytes = am?.let {
        val info = android.app.ActivityManager.MemoryInfo()
        it.getMemoryInfo(info)
        info.totalMem
    } ?: 0L
    return (totalBytes / (1024L * 1024L * 1024L)).toInt()
}

private fun androidAppContext(): Context = AndroidBootstrap.appContext

actual fun isNetworkUnmetered(): Boolean {
    val cm = androidAppContext()
        .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

actual class Sha256 actual constructor() {
    private val digest = MessageDigest.getInstance("SHA-256")

    actual fun update(bytes: ByteArray, offset: Int, length: Int) {
        digest.update(bytes, offset, length)
    }

    actual fun digestHex(): String =
        digest.digest().joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
}

actual fun onMemoryPressure(handler: () -> Unit) {
    AndroidBootstrap.addPressureHandler(handler)
}

actual fun currentTimeMillis(): Long = System.currentTimeMillis()

actual fun localTimezoneOffsetMinutes(epochMs: Long): Int =
    java.util.TimeZone.getDefault().getOffset(epochMs) / 60_000

actual fun batteryInfo(): BatteryInfo {
    val mgr = androidAppContext()
        .getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    val level = mgr?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
    val charging = mgr?.isCharging ?: false
    return BatteryInfo(levelPercent = level, charging = charging)
}
