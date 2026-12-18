package com.bonsai.chat.agent.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Re-arms every active Schedule after a reboot and after the package is
 * replaced.
 *
 * Both events wipe the alarms the platform was holding, so without this pass a
 * reminder armed before a restart would simply never fire. The pass is bounded
 * and gated: with the assistant off it arms nothing at all, and it never
 * starts an Activity, a foreground service or a periodic work scheduler.
 */
class ScheduleBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> Unit
            else -> return
        }
        val appContext = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                withTimeoutOrNull(WORK_TIMEOUT_MS) {
                    runCatching { ScheduleBackground.service(appContext).rearmAll() }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        /** Well inside the broadcast receiver's own deadline. */
        const val WORK_TIMEOUT_MS = 8_000L
    }
}
